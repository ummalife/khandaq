// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/**
 KHANDAQ (names, contract v1, docs/NAMES.md): one rule for every name, ported from the reference
 tools/names/name_vectors_check.py and checked against tools/names/name_vectors.json (NameRulesTests).

 - `validateOwnName` — the name a person types for themselves (profile name, name in a group, a contact's alias).
 - `sanitizeIncomingName` — a name from anybody else; never fails, may give "" (then `fallbackLabel`).
 - `sanitizeDisplayText` — a group name, topic or file name: no letters-only rule, but no control, invisible or
   bidi characters, one line.
 - `isolate` — FSI ... PDI around a name put into a sentence.

 Code points are classified by the table name_char_classes.json in the bundle (the app's and the push extension's),
 never by the OS's Unicode data, so every client classifies alike whatever its OS (contract §2). Only NFC and the NFKC
 of one styled letter come from Foundation. Everything works on arrays of scalars: Swift's String equality is
 canonical equivalence, and the reference compares code points.

 The file is built into the app and into the push extension, so it keeps to Foundation and its own texts.
 */
enum KhandaqNames {
    static let contractVersion = 1
    static let maxCodePoints = 64
    static let maxUTF8Bytes = 128
    static let maxMarksPerLetter = 4
    static let fallbackKeyHexCharacters = 6

    static let fsi: Unicode.Scalar = "\u{2068}"
    static let pdi: Unicode.Scalar = "\u{2069}"

    /// The class of a code point (contract §2).
    enum CharClass: UInt8 {
        case space, whitespace, invisible, unsupported, digit, punctuation, symbol, emoji, compat, letter, mark

        init?(code: String) {
            switch code {
                case "_": self = .space
                case "W": self = .whitespace
                case "I": self = .invisible
                case "U": self = .unsupported
                case "D": self = .digit
                case "P": self = .punctuation
                case "S": self = .symbol
                case "E": self = .emoji
                case "C": self = .compat
                case "L": self = .letter
                case "M": self = .mark
                default: return nil
            }
        }
    }

    enum Kind {
        case display
        case username
    }

    enum Role {
        case member
        case contact
    }

    enum Param: Equatable {
        case text(String)
        case number(Int)
    }

    /// What `validateOwnName` says: valid with the name to send, or the first rule broken.
    struct Verdict: Equatable {
        let code: String?
        let params: [String: Param]
        let normalized: String?

        var isValid: Bool {
            return code == nil
        }

        static func valid(_ normalized: String) -> Verdict {
            return Verdict(code: nil, params: [:], normalized: normalized)
        }

        static func invalid(_ code: String, _ params: [String: Param] = [:]) -> Verdict {
            return Verdict(code: code, params: params, normalized: nil)
        }

        /// The words shown under the field; nil for a valid name. Inserted values are bidi-isolated.
        func message(language: String) -> String? {
            guard let code = code else {
                return nil
            }
            return KhandaqNames.message(code: code, params: params, language: language)
        }
    }

    // MARK: - The table

    final class CharTable {
        private let starts: [UInt32]
        private let ends: [UInt32]
        private let classes: [CharClass]
        private let scripts: [UInt16]
        private let scriptNames: [String]
        private let neutralScripts: Set<UInt16>
        let isLoaded: Bool

        init(json: Data?) {
            var starts: [UInt32] = []
            var ends: [UInt32] = []
            var classes: [CharClass] = []
            var scripts: [UInt16] = []
            var scriptNames: [String] = [""]
            var scriptIds: [String: UInt16] = ["": 0]
            var ok = false
            if let json = json,
               let object = try? JSONSerialization.jsonObject(with: json, options: []),
               let document = object as? [String: Any],
               (document["contract_version"] as? NSNumber)?.intValue == KhandaqNames.contractVersion,
               let ranges = document["ranges"] as? [[Any]] {
                ok = !ranges.isEmpty
                starts.reserveCapacity(ranges.count)
                for range in ranges {
                    guard range.count == 4,
                          let start = (range[0] as? NSNumber)?.uint32Value,
                          let end = (range[1] as? NSNumber)?.uint32Value,
                          let code = range[2] as? String,
                          let cls = CharClass(code: code),
                          let script = range[3] as? String,
                          start <= end,
                          starts.last.map({ $0 < start }) ?? true else {
                        ok = false
                        break
                    }
                    let id: UInt16
                    if let known = scriptIds[script] {
                        id = known
                    }
                    else {
                        id = UInt16(scriptNames.count)
                        scriptIds[script] = id
                        scriptNames.append(script)
                    }
                    starts.append(start)
                    ends.append(end)
                    classes.append(cls)
                    scripts.append(id)
                }
            }
            if !ok {
                starts = []
                ends = []
                classes = []
                scripts = []
            }
            self.starts = starts
            self.ends = ends
            self.classes = classes
            self.scripts = scripts
            self.scriptNames = scriptNames
            self.neutralScripts = Set(["", "Common", "Inherited"].compactMap { scriptIds[$0] })
            self.isLoaded = ok
        }

        /// The range holding `cp`, by binary search over the starts; nil outside the table.
        private func index(of cp: UInt32) -> Int? {
            var low = 0
            var high = starts.count - 1
            var found = -1
            while low <= high {
                let middle = (low + high) / 2
                if starts[middle] <= cp {
                    found = middle
                    low = middle + 1
                }
                else {
                    high = middle - 1
                }
            }
            guard found >= 0, cp <= ends[found] else {
                return nil
            }
            return found
        }

        /// A code point the table does not hold is unsupported: a name then loses it, never keeps it.
        func charClass(_ scalar: Unicode.Scalar) -> CharClass {
            return index(of: scalar.value).map { classes[$0] } ?? .unsupported
        }

        /// The script id of a letter or mark; 0 ("") for the rest.
        func script(_ scalar: Unicode.Scalar) -> UInt16 {
            return index(of: scalar.value).map { scripts[$0] } ?? 0
        }

        func scriptName(_ id: UInt16) -> String {
            return Int(id) < scriptNames.count ? scriptNames[Int(id)] : ""
        }

        func isNeutral(_ id: UInt16) -> Bool {
            return neutralScripts.contains(id)
        }

        func scriptId(_ name: String) -> UInt16? {
            return scriptNames.firstIndex(of: name).map { UInt16($0) }
        }
    }

    private final class BundleToken {}

    static let tableResourceName = "name_char_classes"

    /// The table in the bundle of whoever runs this code: the app, the push extension, the tests' host.
    static let table: CharTable = {
        let url = Bundle(for: BundleToken.self).url(forResource: tableResourceName, withExtension: "json")
        let table = CharTable(json: url.flatMap { try? Data(contentsOf: $0) })
        if !table.isLoaded {
            // Every name then cleans to nothing and shows its key's label: safe, and the vector tests fail.
            NSLog("Khandaq names: %@.json is missing or unreadable", tableResourceName)
        }
        return table
    }()

    static func classify(_ scalar: Unicode.Scalar) -> CharClass {
        return table.charClass(scalar)
    }

    // MARK: - Scripts

    /// Scripts one word may combine (UTS #39 "highly restrictive", without Latin), in the reference's order.
    private static let scriptCombos: [Set<UInt16>] = {
        let sets: [[String]] = [
            ["Han", "Hiragana", "Katakana"],
            ["Han", "Bopomofo"],
            ["Han", "Hangul"],
        ]
        return sets.map { Set($0.compactMap { table.scriptId($0) }) }
    }()

    private static func scriptsFit(_ scripts: Set<UInt16>) -> Bool {
        return scripts.count <= 1 || scriptCombos.contains { scripts.isSubset(of: $0) }
    }

    private static func realScripts(_ scalars: [Unicode.Scalar]) -> Set<UInt16> {
        var out = Set<UInt16>()
        for scalar in scalars {
            let id = table.script(scalar)
            if !table.isNeutral(id) {
                out.insert(id)
            }
        }
        return out
    }

    // MARK: - Scalars

    static func scalars(_ text: String) -> [Unicode.Scalar] {
        return Array(text.unicodeScalars)
    }

    static func string(_ scalars: [Unicode.Scalar]) -> String {
        var view = String.UnicodeScalarView()
        view.append(contentsOf: scalars)
        return String(view)
    }

    private static let nfcTransform = StringTransform(rawValue: "NFC")
    private static let nfkcTransform = StringTransform(rawValue: "NFKC")

    /// NFC by ICU's transform. Foundation's precomposedStringWithCanonicalMapping is not used: it leaves a Hangul LV
    /// syllable and a trailing consonant apart (U+AC00 U+11B5 stays, NFC is U+AC0E), composes U+1111 U+1176, and takes
    /// a supplementary letter for its low 16 bits (U+10048 U+0323 became U+1E24 "Ḥ"), so it disagreed with the
    /// reference and the other clients.
    static func nfc(_ scalars: [Unicode.Scalar]) -> [Unicode.Scalar] {
        // Below U+0300 nothing composes and nothing decomposes.
        if scalars.allSatisfy({ $0.value < 0x300 }) {
            return scalars
        }
        let text = string(scalars)
        let normalized = text.applyingTransform(nfcTransform, reverse: false)
            ?? (text as NSString).precomposedStringWithCanonicalMapping
        return Array(normalized.unicodeScalars)
    }

    private static func nfkc(_ scalar: Unicode.Scalar) -> [Unicode.Scalar] {
        let text = String(Character(scalar))
        let normalized = text.applyingTransform(nfkcTransform, reverse: false)
            ?? (text as NSString).precomposedStringWithCompatibilityMapping
        return Array(normalized.unicodeScalars)
    }

    private static func utf8Length(_ scalars: [Unicode.Scalar]) -> Int {
        return scalars.reduce(0) { $0 + UTF8.width($1) }
    }

    /// Tox name bytes as text: every invalid or cut sequence becomes U+FFFD, which the cleaning drops; a NUL stays.
    static func decodeWire(_ bytes: Data) -> String {
        return String(decoding: bytes, as: UTF8.self)
    }

    // MARK: - 1. Own name

    private static func trim(_ scalars: [Unicode.Scalar]) -> [Unicode.Scalar] {
        var start = 0
        var end = scalars.count
        while start < end, isSpaceLike(scalars[start]) {
            start += 1
        }
        while end > start, isSpaceLike(scalars[end - 1]) {
            end -= 1
        }
        return Array(scalars[start..<end])
    }

    private static func isSpaceLike(_ scalar: Unicode.Scalar) -> Bool {
        let cls = classify(scalar)
        return cls == .space || cls == .whitespace
    }

    /// `[<>]`, `&name;`, `&#123;`, `&#x1F;`, or `javascript:` / `vbscript:` with any case and white space before the
    /// colon — exactly what the reference's MARKUP_RE finds with Python's re (its \s and its case folding).
    static func containsMarkup(_ scalars: [Unicode.Scalar]) -> Bool {
        for (i, scalar) in scalars.enumerated() {
            switch scalar {
                case "<", ">":
                    return true
                case "&":
                    if entityEnd(scalars, from: i + 1) != nil {
                        return true
                    }
                default:
                    if schemeMatches(scalars, at: i, word: "javascript") || schemeMatches(scalars, at: i, word: "vbscript") {
                        return true
                    }
            }
        }
        return false
    }

    private static func isASCIILetter(_ s: Unicode.Scalar) -> Bool {
        return (s >= "A" && s <= "Z") || (s >= "a" && s <= "z")
    }

    private static func isASCIIDigit(_ s: Unicode.Scalar) -> Bool {
        return s >= "0" && s <= "9"
    }

    private static func isASCIIHex(_ s: Unicode.Scalar) -> Bool {
        return isASCIIDigit(s) || (s >= "A" && s <= "F") || (s >= "a" && s <= "f")
    }

    /// The index after the `;` of an entity that starts after `&` at `from`; nil when there is none.
    private static func entityEnd(_ s: [Unicode.Scalar], from: Int) -> Int? {
        var i = from
        guard i < s.count else {
            return nil
        }
        if isASCIILetter(s[i]) {
            i += 1
            while i < s.count, isASCIILetter(s[i]) || isASCIIDigit(s[i]) {
                i += 1
            }
        }
        else if s[i] == "#" {
            i += 1
            if i < s.count, s[i] == "x" || s[i] == "X", i + 1 < s.count, isASCIIHex(s[i + 1]) {
                i += 1
                while i < s.count, isASCIIHex(s[i]) {
                    i += 1
                }
            }
            else {
                let digitsStart = i
                while i < s.count, isASCIIDigit(s[i]) {
                    i += 1
                }
                if i == digitsStart {
                    return nil
                }
            }
        }
        else {
            return nil
        }
        return i < s.count && s[i] == ";" ? i + 1 : nil
    }

    /// What Python's `(?i)` lets stand for each letter of the two schemes (ſ for s, İ and ı for i).
    private static func foldedEqual(_ s: Unicode.Scalar, _ letter: Unicode.Scalar) -> Bool {
        if s == letter || s.value == letter.value - 0x20 {
            return true
        }
        switch letter {
            case "s": return s == "\u{017F}"
            case "i": return s == "\u{0130}" || s == "\u{0131}"
            default: return false
        }
    }

    /// Python's \s in a str pattern.
    private static let regexWhitespace: Set<UInt32> = [
        0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x1C, 0x1D, 0x1E, 0x1F, 0x20, 0x85, 0xA0, 0x1680,
        0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A,
        0x2028, 0x2029, 0x202F, 0x205F, 0x3000,
    ]

    private static func schemeMatches(_ s: [Unicode.Scalar], at start: Int, word: String) -> Bool {
        var i = start
        for letter in word.unicodeScalars {
            guard i < s.count, foldedEqual(s[i], letter) else {
                return false
            }
            i += 1
        }
        while i < s.count, regexWhitespace.contains(s[i].value) {
            i += 1
        }
        return i < s.count && s[i] == ":"
    }

    private static func codepointParam(_ scalar: Unicode.Scalar) -> [String: Param] {
        return ["codepoint": .text(String(format: "U+%04X", scalar.value))]
    }

    /// Checks a name the person typed for themselves (contract §3.1). The first rule broken decides; on success
    /// `normalized` is exactly what goes to Tox and into storage.
    static func validateOwnName(_ text: String, kind: Kind = .display) -> Verdict {
        let s = trim(nfc(scalars(text)))
        if s.isEmpty {
            return .invalid("empty")
        }
        if containsMarkup(s) {
            return .invalid("markup")
        }

        var previous: CharClass?
        var marks = 0
        var lastMark: Unicode.Scalar?
        for scalar in s {
            switch classify(scalar) {
                case .space:
                    if kind == .username {
                        return .invalid("username_space")
                    }
                    if previous == .space {
                        return .invalid("double_space")
                    }
                    previous = .space
                case .whitespace:
                    return .invalid("space")
                case .invisible:
                    return .invalid("invisible", codepointParam(scalar))
                case .unsupported:
                    return .invalid("unsupported", codepointParam(scalar))
                case .digit:
                    return .invalid("digit", ["char": .text(String(Character(scalar)))])
                case .emoji:
                    return .invalid("emoji")
                case .punctuation:
                    return .invalid("punctuation", ["char": .text(String(Character(scalar)))])
                case .symbol:
                    return .invalid("symbol", ["char": .text(String(Character(scalar)))])
                case .compat:
                    return .invalid("compat_char", ["char": .text(String(Character(scalar)))])
                case .letter:
                    previous = .letter
                    marks = 0
                    lastMark = nil
                case .mark:
                    guard previous == .letter || previous == .mark else {
                        return .invalid("mark_without_letter", codepointParam(scalar))
                    }
                    if marks >= maxMarksPerLetter || scalar == lastMark {
                        return .invalid("too_many_marks", ["max": .number(maxMarksPerLetter)])
                    }
                    previous = .mark
                    marks += 1
                    lastMark = scalar
            }
        }

        for word in s.split(separator: " ", omittingEmptySubsequences: false) {
            let word = Array(word)
            let real = realScripts(word)
            if real.isEmpty {
                return .invalid("symbol", ["char": .text(word.first.map { String(Character($0)) } ?? "")])
            }
            if !scriptsFit(real) {
                return .invalid("mixed_script", ["word": .text(string(word))])
            }
        }

        let remove = overLimit(s)
        if remove > 0 {
            return .invalid("too_long", ["remove": .number(remove)])
        }
        return .valid(string(s))
    }

    /// How many code points must go from the end so that `s` fits both limits (0 when it fits).
    private static func overLimit(_ s: [Unicode.Scalar]) -> Int {
        var count = s.count
        var size = utf8Length(s)
        var remove = 0
        while count > maxCodePoints || size > maxUTF8Bytes {
            size -= UTF8.width(s[count - 1])
            count -= 1
            remove += 1
        }
        return remove
    }

    // MARK: - 2. A name from somebody else

    private static func fold(_ s: [Unicode.Scalar]) -> [Unicode.Scalar] {
        guard s.contains(where: { classify($0) == .compat }) else {
            return s
        }
        var out: [Unicode.Scalar] = []
        for scalar in s {
            if classify(scalar) == .compat {
                out.append(contentsOf: nfkc(scalar))
            }
            else {
                out.append(scalar)
            }
        }
        return nfc(out)
    }

    /// A word as [letter + its marks, ...].
    private static func clusters(_ word: [Unicode.Scalar]) -> [[Unicode.Scalar]] {
        var out: [[Unicode.Scalar]] = []
        for scalar in word {
            if !out.isEmpty, classify(scalar) == .mark {
                out[out.count - 1].append(scalar)
            }
            else {
                out.append([scalar])
            }
        }
        return out
    }

    /// Keeps the letters of the word's dominant script (set); drops the others with their marks.
    private static func filterWord(_ word: [Unicode.Scalar]) -> [Unicode.Scalar] {
        let parts = clusters(word)
        let scripts = parts.map { table.script($0[0]) }
        let real = scripts.filter { !table.isNeutral($0) }
        guard let first = real.first else {
            return []
        }
        if scriptsFit(realScripts(word)) {
            return word
        }
        var candidates: [Set<UInt16>] = []
        var seen = Set<UInt16>()
        for script in real where !seen.contains(script) {
            seen.insert(script)
            candidates.append([script])
        }
        let realSet = Set(real)
        for combo in scriptCombos where !combo.isDisjoint(with: realSet) {
            candidates.append(combo)
        }
        // The highest score wins; of equal scores the first, as Python's max() keeps it.
        var best = candidates[0]
        var bestScore = (real.filter { best.contains($0) }.count, best.contains(first))
        for group in candidates.dropFirst() {
            let score = (real.filter { group.contains($0) }.count, group.contains(first))
            if score.0 > bestScore.0 || (score.0 == bestScore.0 && score.1 && !bestScore.1) {
                best = group
                bestScore = score
            }
        }
        var kept: [Unicode.Scalar] = []
        for (cluster, script) in zip(parts, scripts) where table.isNeutral(script) || best.contains(script) {
            kept.append(cluster[0])
            for mark in cluster.dropFirst() {
                let markScript = table.script(mark)
                if table.isNeutral(markScript) || best.contains(markScript) {
                    kept.append(mark)
                }
            }
        }
        return realScripts(kept).isEmpty ? [] : kept
    }

    /// Marks only after a letter, at most `maxMarksPerLetter`, never the same twice in a row.
    private static func markRules(_ word: [Unicode.Scalar]) -> [Unicode.Scalar] {
        var out: [Unicode.Scalar] = []
        var hasBase = false
        var marks = 0
        var lastMark: Unicode.Scalar?
        for scalar in word {
            if classify(scalar) == .mark {
                if hasBase, marks < maxMarksPerLetter, scalar != lastMark {
                    out.append(scalar)
                    marks += 1
                    lastMark = scalar
                }
            }
            else {
                out.append(scalar)
                hasBase = true
                marks = 0
                lastMark = nil
            }
        }
        return out
    }

    /// Cuts before a letter (with its marks) so both limits hold; a cut last word left without a letter of a real
    /// script goes as well.
    private static func truncate(_ s: [Unicode.Scalar]) -> [Unicode.Scalar] {
        var out: [Unicode.Scalar] = []
        var count = 0
        var size = 0
        var cut = false
        for cluster in clusters(s) {
            let clusterSize = utf8Length(cluster)
            if count + cluster.count > maxCodePoints || size + clusterSize > maxUTF8Bytes {
                cut = true
                break
            }
            out.append(contentsOf: cluster)
            count += cluster.count
            size += clusterSize
        }
        while out.last == " " {
            out.removeLast()
        }
        if cut, !out.isEmpty {
            let lastSpace = out.lastIndex(of: " ")
            let last = lastSpace.map { Array(out[($0 + 1)...]) } ?? out
            if realScripts(last).isEmpty {
                out = lastSpace.map { Array(out[..<$0]) } ?? []
            }
        }
        return out
    }

    /// What a client shows for a name it did not type itself (contract §5.1). Never fails; "" means the fallback
    /// label. The result passes `validateOwnName` unchanged unless it is empty, and cleaning it again changes nothing.
    static func sanitizeIncomingName(_ raw: String) -> String {
        let s = fold(nfc(scalars(raw)))
        var words: [[Unicode.Scalar]] = []
        var current: [Unicode.Scalar] = []
        for scalar in s {
            switch classify(scalar) {
                case .invisible, .unsupported, .compat:
                    continue
                case .letter, .mark:
                    current.append(scalar)
                default:
                    if !current.isEmpty {
                        words.append(current)
                        current = []
                    }
            }
        }
        if !current.isEmpty {
            words.append(current)
        }
        var kept: [[Unicode.Scalar]] = []
        for word in words {
            var word = filterWord(markRules(word))
            while true {
                // NFC may reorder or compose marks the filter left; settle both rules.
                let settled = markRules(nfc(word))
                if settled == word {
                    break
                }
                word = settled
            }
            if !word.isEmpty {
                kept.append(word)
            }
        }
        return string(truncate(Array(kept.joined(separator: [" "]))))
    }

    static func sanitizeIncomingName(bytes: Data) -> String {
        return sanitizeIncomingName(decodeWire(bytes))
    }

    // MARK: - Labels

    private static func words(_ language: String) -> [String: String] {
        return texts[language] ?? texts["en"]!
    }

    /// "Member #A1B2C3" / "Contact #A1B2C3" (contract §5.2): the last 6 hex digits of the key, upper case. Shown only,
    /// never stored or sent; "#" never occurs in a valid name.
    static func fallbackLabel(publicKey: String, role: Role, language: String) -> String {
        let label = words(language)[role == .member ? "fallback_member" : "fallback_contact"] ?? ""
        return label + " #" + keySuffix(publicKey)
    }

    /// The last 6 hex digits of a key, upper case.
    static func keySuffix(_ publicKey: String) -> String {
        return String(publicKey.suffix(fallbackKeyHexCharacters)).uppercased()
    }

    static func displayName(raw: String?, publicKey: String, role: Role, language: String) -> String {
        let cleaned = sanitizeIncomingName(raw ?? "")
        return cleaned.isEmpty ? fallbackLabel(publicKey: publicKey, role: role, language: language) : cleaned
    }

    // MARK: - Mentions (§4)

    /// The @handle of a member, from a CLEANED name: its words joined with "_"; empty → "u" + the first 8 hex of the key.
    static func mentionHandle(cleanName: String, publicKey: String) -> String {
        if cleanName.isEmpty {
            return "u" + String(publicKey.prefix(8)).uppercased()
        }
        return cleanName.replacingOccurrences(of: " ", with: "_")
    }

    /// A handle from a received mention block, NFC; nil when it is not 1–64 letters, marks, digits or "_".
    static func incomingHandle(_ handle: String) -> String? {
        let h = nfc(scalars(handle))
        guard (1...maxCodePoints).contains(h.count) else {
            return nil
        }
        for scalar in h where scalar != "_" {
            switch classify(scalar) {
                case .letter, .mark, .digit:
                    continue
                default:
                    return nil
            }
        }
        return string(h)
    }

    // MARK: - 3. Group names, topics, file names (§8)

    private static let bidiControls: Set<UInt32> = Set([0x061C, 0x200E, 0x200F] + Array(0x202A...0x202E) + Array(0x2066...0x2069))

    private static func keptInDisplay(_ value: UInt32) -> Bool {
        switch value {
            case 0x200C, 0x200D, 0xFE00...0xFE0F, 0xE0100...0xE01EF, 0xE0020...0xE007F, 0x180B, 0x180C, 0x180D, 0x180F:
                return true
            default:
                return false
        }
    }

    /// Text that keeps its own rules (a group name, a topic, a file name) but is shown only as plain text: no bidi
    /// controls, no control or invisible characters (the joiners of emoji and scripts stay), white space as one space.
    static func sanitizeDisplayText(_ raw: String) -> String {
        var out: [Unicode.Scalar] = []
        for scalar in nfc(scalars(raw)) {
            if bidiControls.contains(scalar.value) {
                continue
            }
            let cls = classify(scalar)
            if cls == .space || cls == .whitespace {
                if let last = out.last, last != " " {
                    out.append(" ")
                }
            }
            else if keptInDisplay(scalar.value) {
                out.append(scalar)
            }
            else if cls == .invisible || cls == .unsupported {
                continue
            }
            else {
                out.append(scalar)
            }
        }
        while out.last == " " {
            out.removeLast()
        }
        return string(out)
    }

    static func sanitizeDisplayText(bytes: Data) -> String {
        return sanitizeDisplayText(decodeWire(bytes))
    }

    /// FSI + text + PDI: a name, group name or file name put into a sentence keeps the sentence's order.
    static func isolate(_ text: String) -> String {
        return String(Character(fsi)) + text + String(Character(pdi))
    }

    // MARK: - Messages (§3.2)

    static let languages = ["en", "ru", "ar", "zh"]

    /// The words of `code` in `language` (English for a language not shipped), values bidi-isolated.
    static func message(code: String, params: [String: Param], language: String) -> String {
        let template = words(language)[code] ?? code
        // One pass over the template: a value put in is never read again as a placeholder.
        var out = ""
        var rest = Substring(template)
        while let open = rest.firstIndex(of: "{"), let close = rest[open...].firstIndex(of: "}") {
            out += rest[..<open]
            let name = String(rest[rest.index(after: open)..<close])
            switch params[name] {
                case .text(let value)?:
                    out += isolate(value)
                case .number(let number)?:
                    out += String(number)
                case nil:
                    out += rest[open...close]
            }
            rest = rest[rest.index(after: close)...]
        }
        return out + rest
    }

    private static let texts: [String: [String: String]] = [
        "en": [
            "empty": "Enter a name.",
            "too_long": "The name is too long. Shorten it by {remove} character(s).",
            "markup": "HTML and code are not allowed in a name. Use letters only.",
            "digit": "Digits are not allowed in a name: “{char}”. Use letters only.",
            "punctuation": "Punctuation is not allowed in a name: “{char}”. Use letters and spaces only.",
            "symbol": "Symbols are not allowed in a name: “{char}”. Use letters only.",
            "emoji": "Emoji are not allowed in a name. Remove them.",
            "space": "Separate words with a regular space only — no tabs or line breaks.",
            "double_space": "Use a single space between words.",
            "invisible": "The name contains invisible characters. Delete them or type the name again.",
            "unsupported": "The name contains an unsupported character. Type the name again.",
            "mark_without_letter": "An accent or vowel mark must follow a letter.",
            "too_many_marks": "Too many marks on one letter: keep at most {max} different ones.",
            "compat_char": "Use regular letters instead of styled ones: “{char}”.",
            "mixed_script": "The word “{word}” mixes alphabets. Type each word in one alphabet.",
            "username_space": "A username cannot contain spaces.",
            "fallback_member": "Member",
            "fallback_contact": "Contact",
        ],
        "ru": [
            "empty": "Введите имя.",
            "too_long": "Имя слишком длинное. Сократите его на {remove} зн.",
            "markup": "HTML и код в имени запрещены. Оставьте только буквы.",
            "digit": "Цифры в имени запрещены: «{char}». Оставьте только буквы.",
            "punctuation": "Знаки препинания в имени запрещены: «{char}». Оставьте только буквы и пробелы.",
            "symbol": "Символы в имени запрещены: «{char}». Оставьте только буквы.",
            "emoji": "Эмодзи в имени запрещены. Уберите их.",
            "space": "Между словами можно ставить только обычный пробел — без табуляции и переносов строки.",
            "double_space": "Между словами — только один пробел.",
            "invisible": "В имени есть невидимые символы. Удалите их или наберите имя заново.",
            "unsupported": "В имени есть неподдерживаемый символ. Наберите имя заново.",
            "mark_without_letter": "Знак ударения или огласовки должен стоять после буквы.",
            "too_many_marks": "Над одной буквой слишком много знаков: оставьте не больше {max} разных.",
            "compat_char": "Используйте обычные буквы вместо стилизованных: «{char}».",
            "mixed_script": "В слове «{word}» смешаны алфавиты. Наберите каждое слово одним алфавитом.",
            "username_space": "В имени пользователя не должно быть пробелов.",
            "fallback_member": "Участник",
            "fallback_contact": "Контакт",
        ],
        "ar": [
            "empty": "أدخل اسمًا.",
            "too_long": "الاسم طويل جدًا. اختصره بمقدار {remove} حرف.",
            "markup": "لا يُسمح بـ HTML أو الشيفرة في الاسم. استخدم الحروف فقط.",
            "digit": "لا يُسمح بالأرقام في الاسم: «{char}». استخدم الحروف فقط.",
            "punctuation": "لا يُسمح بعلامات الترقيم في الاسم: «{char}». استخدم الحروف والمسافات فقط.",
            "symbol": "لا يُسمح بالرموز في الاسم: «{char}». استخدم الحروف فقط.",
            "emoji": "لا يُسمح بالرموز التعبيرية في الاسم. احذفها.",
            "space": "افصل بين الكلمات بمسافة عادية فقط، دون علامات جدولة أو أسطر جديدة.",
            "double_space": "استخدم مسافة واحدة فقط بين الكلمات.",
            "invisible": "يحتوي الاسم على أحرف غير مرئية. احذفها أو اكتب الاسم من جديد.",
            "unsupported": "يحتوي الاسم على حرف غير مدعوم. اكتب الاسم من جديد.",
            "mark_without_letter": "يجب أن تأتي علامة النبر أو التشكيل بعد حرف.",
            "too_many_marks": "علامات كثيرة جدًا على حرف واحد: أبقِ {max} علامات مختلفة على الأكثر.",
            "compat_char": "استخدم الحروف العادية بدلًا من الحروف المزخرفة: «{char}».",
            "mixed_script": "الكلمة «{word}» تمزج بين أبجديات مختلفة. اكتب كل كلمة بأبجدية واحدة.",
            "username_space": "لا يمكن أن يحتوي اسم المستخدم على مسافات.",
            "fallback_member": "عضو",
            "fallback_contact": "جهة اتصال",
        ],
        "zh": [
            "empty": "请输入名字。",
            "too_long": "名字太长。请删去 {remove} 个字符。",
            "markup": "名字中不允许使用 HTML 和代码。请只使用文字。",
            "digit": "名字中不允许使用数字：“{char}”。请只使用文字。",
            "punctuation": "名字中不允许使用标点符号：“{char}”。请只使用文字和空格。",
            "symbol": "名字中不允许使用符号：“{char}”。请只使用文字。",
            "emoji": "名字中不允许使用表情符号。请删除它们。",
            "space": "词与词之间只能使用普通空格，不能使用制表符或换行。",
            "double_space": "词与词之间只能有一个空格。",
            "invisible": "名字中含有不可见字符。请删除它们或重新输入名字。",
            "unsupported": "名字中含有不支持的字符。请重新输入名字。",
            "mark_without_letter": "重音或元音符号必须紧跟在字母之后。",
            "too_many_marks": "一个字母上的符号太多：最多保留 {max} 个不同的符号。",
            "compat_char": "请使用普通字母代替花式字母：“{char}”。",
            "mixed_script": "“{word}”一词混用了不同的文字。请每个词只用一种文字输入。",
            "username_space": "用户名不能包含空格。",
            "fallback_member": "成员",
            "fallback_contact": "联系人",
        ],
    ]
}
