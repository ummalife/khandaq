// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

// KHANDAQ (owner, 30.11.2026, system rows): a line of a group's log that says what happened ("Usama joined the group"),
// whose names open the members they name, as the name over a member's entries does. objcTox keeps with the row the
// template it was made from and, for each name, the member's key in the group (OCTMessageText.groupSystemPayload). The
// line is made again from the template of the app's language, so a name stands where its placeholder stands: it is never
// looked for among the words, and two members of one name, or a name that is also a word of the line, stay apart, in
// Arabic as in English. A row written before keeps its words and names nobody. Names and words are plain text, never
// read as markup (NAMES.md §6): the line is drawn from NSAttributedString(string:attributes:) alone.

/// The words of a system line of a group and the members they name.
struct AirSystemLine: Equatable {
    /// A name in the line.
    struct Name: Equatable {
        /// Where the name stands in `text`, the isolate around it included (UTF-16).
        let range: NSRange
        /// The name, whole, as it is shown (shownName): what VoiceOver and the member's toast say.
        let name: String
        /// The member's public key in the group, upper case; empty when the row kept none: then the name opens nobody.
        let key: String
    }

    /// A member a template names, in the order of its arguments.
    struct Member: Equatable {
        let name: String
        let key: String
    }

    /// The words of the line, each name inside an isolate of its own (insertedName).
    let text: String
    /// The names in the line, in the order they stand in `text`.
    let names: [Name]
    /// Whether the line reads from right to left, as its template does, whatever script the names are in; nil for the
    /// words of an older row, which go by their first letter, as they did.
    let rightToLeft: Bool?
    /// What the line was made of, to make it again with shorter names (shortened(toCharacters:)); nil for the words of an
    /// older row.
    private let template: String?
    private let members: [Member]

    /// The prefix of the templates a line may be made from: the system lines of a group, nothing else of the app.
    static let templatePrefix = "group_system_"
    /// The version of OCTMessageText.groupSystemPayload this build reads; any other is drawn from the row's words.
    static let payloadVersion = 1

    /// The words of an older row, or of one that names nobody: nothing in them opens anybody. They hold the name as it
    /// came, line breaks and direction marks included (NAMES.md, I-2), so they are drawn display-safe, on one line.
    static func plain(_ text: String) -> AirSystemLine {
        return AirSystemLine(text: displaySafe(text), names: [], rightToLeft: nil, template: nil, members: [])
    }

    /// The line of a system row of a group.
    static func of(_ message: OCTMessageAbstract, bundle: Bundle = .main) -> AirSystemLine {
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 5.1 rule 8, 5.2 rule 3): a line of a timer, in the app's words now.
        if let line = AutoDeleteWords.systemLine(of: message) {
            return line
        }
        return make(text: message.messageText?.text ?? "", payload: message.messageText?.groupSystemPayload, bundle: bundle)
    }

    /// The line a row keeps: made from its template and its names when it has them and the app's language has that
    /// template with a placeholder for each name; else its words as they are.
    static func make(text: String, payload: String?, bundle: Bundle = .main) -> AirSystemLine {
        guard let payload = payload, let decoded = decode(payload, language: language(of: bundle)),
              let found = AirSystemLine.template(forKey: decoded.format, in: bundle),
              let line = make(template: found, members: decoded.members) else {
            return plain(text)
        }
        return line
    }

    /// `template` with the names of `members` where its placeholders stand: %@, or %1$@, %2$@ in any order, as a
    /// translation may move them; %% is a percent sign. nil for a template with any other conversion, a placeholder
    /// without a member or a member without a placeholder.
    static func make(template: String, members: [Member]) -> AirSystemLine? {
        return make(template: template, members: members, shownNames: members.map { $0.name })
    }

    /// The one place a member's name goes into a system line: the name as it is shown (shownName, or a cut of it),
    /// plain words never read as markup, inside a first-strong isolate (U+2068 ... U+2069), so a name in another script
    /// neither turns the line around nor carries the words after it along (NAMES.md §6.2). The name is cleaned once, by
    /// shownName; here it is only kept display-safe, so the ellipsis of a cut name stays.
    static func insertedName(_ name: String) -> String {
        return "\u{2068}" + displaySafe(name) + "\u{2069}"
    }

    /// A member's name as a system line shows it, from the name the row kept as it came (NAMES.md §5.4: store raw, show
    /// clean): sanitize_incoming_name, and display_name's label of the key ("Member #A1B2C3") when nothing is left of it
    /// or it is objcTox's stand-in "Peer N", as every screen names a member (NameDisplay). Without a key, "" for none:
    /// the row is then drawn from its words. Not isolated: insertedName does that.
    static func shownName(_ raw: String, key: String, language: String = NameDisplay.language) -> String {
        // display_name(sanitize_incoming_name(raw), key), the cleaning cached as the lists' (NameDisplay.clean).
        let clean = NameDisplay.memberCleanName(raw)
        guard clean.isEmpty, key.utf8.count == 64 else {
            return clean
        }
        return KhandaqNames.shownFallbackLabel(publicKey: key, role: .member, language: language)
    }

    /// Text made safe to show on one line: sanitize_display_text (NAMES.md §8). Every run of white space, line breaks
    /// included, is one space and none is left at either end; direction controls, control and invisible characters are
    /// dropped (the joiners of an emoji stay).
    static func displaySafe(_ text: String) -> String {
        return KhandaqNames.sanitizeDisplayText(text)
    }

    /// The line with every name longer than `limit` characters cut to that many and an ellipsis inside its isolate, for a
    /// line that would not fit its width whole (AirSystemLineLayout). The words of an older row stay as they are.
    func shortened(toCharacters limit: Int) -> AirSystemLine {
        guard let template = template, limit > 0 else {
            return self
        }
        let shown = members.map { $0.name.count > limit ? String($0.name.prefix(limit)) + "\u{2026}" : $0.name }
        return AirSystemLine.make(template: template, members: members, shownNames: shown) ?? self
    }

    /// How many characters the longest name has: what shortened(toCharacters:) may take from.
    var longestName: Int {
        return members.map { $0.name.count }.max() ?? 0
    }

    /// What VoiceOver says for the line: its words without the isolates, whole names included.
    var spokenText: String {
        guard let template = template else {
            return text
        }
        var spoken = String.UnicodeScalarView()
        let full = AirSystemLine.make(template: template, members: members)?.text ?? text
        for scalar in full.unicodeScalars where !(0x2066...0x2069).contains(scalar.value) {
            spoken.append(scalar)
        }
        return String(spoken)
    }

    // MARK: Private

    private struct Payload: Decodable {
        struct Entry: Decodable {
            let name: String
            let key: String?
        }

        let v: Int
        let format: String
        let names: [Entry]
    }

    private static func decode(_ payload: String, language: String) -> (format: String, members: [Member])? {
        guard let data = payload.data(using: .utf8),
              let decoded = try? JSONDecoder().decode(Payload.self, from: data),
              decoded.v == payloadVersion,
              !decoded.names.isEmpty else {
            return nil
        }
        // A name of nobody's key that is nothing once cleaned is drawn from the row's words.
        let members = decoded.names.map { entry -> Member in
            let key = publicKey(entry.key)
            return Member(name: shownName(entry.name, key: key, language: language), key: key)
        }
        guard !members.contains(where: { $0.name.isEmpty }) else {
            return nil
        }
        return (decoded.format, members)
    }

    /// A member's public key as the line keeps it: 64 hex digits in upper case, or empty.
    private static func publicKey(_ raw: String?) -> String {
        let key = (raw ?? "").uppercased()
        guard key.utf8.count == 64, key.utf8.allSatisfy({ (0x30...0x39).contains($0) || (0x41...0x46).contains($0) }) else {
            return ""
        }
        return key
    }

    /// The language of the label of a key in a line made from `bundle`: the line's own, for a bundle of one language
    /// (an .lproj), else the app's.
    private static func language(of bundle: Bundle) -> String {
        let folder = bundle.bundleURL.lastPathComponent
        return folder.hasSuffix(".lproj") ? String(folder.dropLast(".lproj".count)) : NameDisplay.language
    }

    /// The template of a system line in `bundle`'s language; nil for a key that is no system line or that it lacks.
    static func template(forKey key: String, in bundle: Bundle) -> String? {
        guard key.hasPrefix(templatePrefix) else {
            return nil
        }
        let missing = "\u{1}"
        let value = bundle.localizedString(forKey: key, value: missing, table: nil)
        return value == missing || value.isEmpty ? nil : value
    }

    private static func make(template: String, members: [Member], shownNames: [String]) -> AirSystemLine? {
        guard let rendered = render(template: template, names: shownNames) else {
            return nil
        }
        let names = rendered.placed.map { Name(range: $0.range, name: members[$0.slot].name, key: members[$0.slot].key) }
        return AirSystemLine(text: rendered.text,
                             names: names,
                             rightToLeft: readsRightToLeft(rendered.literal),
                             template: template,
                             members: members)
    }

    private static let percent: unichar = 0x25
    private static let dollar: unichar = 0x24
    private static let at: unichar = 0x40

    /// The template with each name where its placeholder stands (insertedName), the words of the template alone, and
    /// where each name went.
    private static func render(template: String, names: [String]) -> (text: String, literal: String, placed: [(slot: Int, range: NSRange)])? {
        let source = template as NSString
        let output = NSMutableString()
        let literal = NSMutableString()
        var placed: [(slot: Int, range: NSRange)] = []
        var sequential = 0
        var index = 0
        var start = 0

        func keepWords(upTo end: Int) {
            let words = source.substring(with: NSRange(location: start, length: end - start))
            output.append(words)
            literal.append(words)
        }

        while index < source.length {
            guard source.character(at: index) == percent else {
                index += 1
                continue
            }
            keepWords(upTo: index)
            var cursor = index + 1
            guard cursor < source.length else {
                return nil
            }
            if source.character(at: cursor) == percent {
                output.append("%")
                literal.append("%")
                index = cursor + 1
                start = index
                continue
            }
            var position = 0
            var digits = 0
            while cursor < source.length {
                let unit = source.character(at: cursor)
                guard unit >= 0x30, unit <= 0x39 else {
                    break
                }
                digits += 1
                guard digits <= 3 else {
                    return nil
                }
                position = position * 10 + Int(unit - 0x30)
                cursor += 1
            }
            let slot: Int
            if digits > 0 {
                guard cursor < source.length, source.character(at: cursor) == dollar, position >= 1 else {
                    return nil
                }
                slot = position - 1
                cursor += 1
            }
            else {
                slot = sequential
                sequential += 1
            }
            guard cursor < source.length, source.character(at: cursor) == at, slot < names.count else {
                return nil
            }
            let name = insertedName(names[slot])
            placed.append((slot, NSRange(location: output.length, length: (name as NSString).length)))
            output.append(name)
            index = cursor + 1
            start = index
        }
        keepWords(upTo: source.length)

        guard Set(placed.map { $0.slot }) == Set(names.indices) else {
            return nil
        }
        return (output as String, literal as String, placed)
    }

    /// Whether the first letter of the template's own words is of a script written from right to left.
    private static func readsRightToLeft(_ words: String) -> Bool {
        for scalar in words.unicodeScalars where scalar.properties.isAlphabetic {
            switch scalar.value {
                case 0x0590...0x08FF, 0xFB1D...0xFDFF, 0xFE70...0xFEFF, 0x10800...0x10FFF, 0x1E800...0x1EFFF:
                    return true
                default:
                    return false
            }
        }
        return false
    }
}
