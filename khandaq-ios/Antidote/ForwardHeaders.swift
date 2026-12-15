// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (02.12.2026, inbox #113): the line a forward writes over the words of a text, and how a chat shows a text
/// that has such lines, Saved Messages above all (design/DESIGN.md "Replies, forwards, reactions" and "Sides and
/// width"). The cases the clients share: tools/forwards/forward_vectors.json.
///
/// A text travels, and is kept, with its header lines in front: the mark and a name, as Android writes it ("Amina", or
/// "Amina", the dot and the group), or the mark and "Forwarded from Amina" in the language of the writer, as iOS and the
/// desktop write it. A line is a header when it starts with the mark (after spaces or tabs), ends with a line break, is
/// no longer than `headerMaxChars` and says something once trimmed; at most `maxHeaders` lines are read so, and a text is
/// a forward only when words follow them.
enum ForwardHeaders {
    static let mark = MessageReplyHelper.forwardMark
    /// What joins a name and its group in a header (Android's " · ").
    static let dot = " \u{00B7} "
    static let headerMaxChars = 512
    static let maxHeaders = 3

    /// "Forwarded from " as the clients write it before a name: en, ru, and the two Arabic forms (iOS, the desktop),
    /// zh. The rows of every one are kept for good.
    private static let fromWords = [
        "Forwarded from ",
        "\u{041F}\u{0435}\u{0440}\u{0435}\u{0441}\u{043B}\u{0430}\u{043D}\u{043E} \u{043E}\u{0442} ",
        "\u{0645}\u{0639}\u{0627}\u{062F} \u{062A}\u{0648}\u{062C}\u{064A}\u{0647}\u{0647}\u{0627} \u{0645}\u{0646} ",
        "\u{0623}\u{064F}\u{0639}\u{064A}\u{062F} \u{062A}\u{0648}\u{062C}\u{064A}\u{0647}\u{0647}\u{0627} \u{0645}\u{0646} ",
        "\u{8F6C}\u{53D1}\u{81EA}",
    ]

    /// A line that names nobody, in the same languages.
    private static let nobodyWords = [
        "Forwarded",
        "\u{041F}\u{0435}\u{0440}\u{0435}\u{0441}\u{043B}\u{0430}\u{043D}\u{043E}",
        "\u{0645}\u{0639}\u{0627}\u{062F} \u{062A}\u{0648}\u{062C}\u{064A}\u{0647}\u{0647}\u{0627}",
        "\u{0623}\u{064F}\u{0639}\u{064A}\u{062F} \u{062A}\u{0648}\u{062C}\u{064A}\u{0647}\u{0647}\u{0627}",
        "\u{5DF2}\u{8F6C}\u{53D1}",
    ]

    /// Whom a header line names: the person ("" for nobody) and the group, nil for none.
    struct Named: Equatable {
        let name: String
        let group: String?
    }

    /// A forward: the names of its header lines, the outer first, and the words after them.
    struct Forward: Equatable {
        let names: [Named]
        let words: String
    }

    // MARK: - Reading a text

    /// The forward `text` is; nil for any other text, and for header lines that no words follow.
    static func parse(_ text: String) -> Forward? {
        let scalars = Array(text.unicodeScalars)
        var names: [Named] = []
        var at = 0
        while names.count < maxHeaders {
            guard let start = afterMark(scalars, at),
                  let end = scalars[start...].firstIndex(of: "\n"),
                  end - start <= headerMaxChars else {
                break
            }
            let label = trimmedAsJava(scalars[start..<end])
            if label.isEmpty {
                break
            }
            names.append(nameIn(label))
            at = end + 1
        }
        let words = String(String.UnicodeScalarView(scalars[at...]))
        guard !names.isEmpty, !isBlank(words) else {
            return nil
        }
        return Forward(names: names, words: words)
    }

    /// Whom the words of a header line after its mark name.
    static func nameIn(_ label: String) -> Named {
        var said = String(String.UnicodeScalarView(label.unicodeScalars.filter { $0 != KhandaqNames.fsi && $0 != KhandaqNames.pdi }))
        let scalars = Array(said.unicodeScalars)
        for words in fromWords {
            let from = Array(words.unicodeScalars)
            if (scalars + [" "]).starts(with: from) {
                // KHANDAQ (02.12.2026, inbox #113): trimmed as the line is, of what lies at or under U+0020 alone; spaces
                // of another kind go as the name is cleaned.
                said = scalars.count > from.count ? trimmedAsJava(scalars[from.count...]) : ""
                break
            }
        }
        if isNobody(said) {
            return Named(name: "", group: nil)
        }
        let dot = said.range(of: ForwardHeaders.dot)
        let rawPerson = dot.map { String(said[..<$0.lowerBound]) } ?? said
        // Nobody, with the group: what a client writes for a member whose authorship nobody confirmed
        // ("Forwarded · Lessons").
        var person = isNobody(rawPerson) ? ""
            : isLabel(rawPerson) ? KhandaqNames.sanitizeDisplayText(rawPerson) : KhandaqNames.sanitizeIncomingName(rawPerson)
        let group = dot.map { KhandaqNames.sanitizeDisplayText(String(said[$0.upperBound...])) } ?? ""
        // A word for nobody names nobody, before the group too ("Unknown · Lessons"), and so does one that spaces of
        // another kind, or controls, kept from being one before the name was cleaned.
        if isNobody(person) || ReplyHeads.isUnknownWord(person) {
            person = ""
        }
        return Named(name: person, group: group.isEmpty ? nil : group)
    }

    /// Whether the words of a line, or those before its dot, name nobody: none, the words of a line that names nobody in
    /// any of the languages, "(null)" and "null" in any case.
    private static func isNobody(_ said: String) -> Bool {
        return said.isEmpty || nobodyWords.contains(said) || said == "(null)" || said.lowercased() == "null"
    }

    /// Whether a name is the label of a key ("Member #A1B2C3", in any language): it is kept as it is.
    static func isLabel(_ name: String) -> Bool {
        let scalars = Array(name.unicodeScalars)
        guard scalars.count >= 9, !scalars.contains("\n") else {
            return false
        }
        let hex = scalars.suffix(6)
        return scalars[scalars.count - 8] == " " && scalars[scalars.count - 7] == "#"
            && hex.allSatisfy { ("0"..."9").contains($0) || ("A"..."F").contains($0) }
    }

    /// Whether a name a header says is the word an older client wrote for whoever wrote the message.
    static func isSelf(_ name: String) -> Bool {
        return !name.isEmpty && !isLabel(name) && ReplyHeads.isSelfWord(name)
    }

    /// The name an author gave themselves, as a header writes it: cleaned, "" for none, for a word for nobody and for a
    /// word for us.
    static func ownName(_ name: String?) -> String {
        let clean = NameDisplay.clean(name)
        return clean.isEmpty || ReplyHeads.isUnknownWord(clean) || ReplyHeads.isSelfWord(clean) ? "" : clean
    }

    // MARK: - How a chat shows a text

    /// The line over the words of a forward.
    enum Line: Equatable {
        /// What the header said: a name, "" for nobody, and the group when it has one.
        case said(name: String, group: String?)
        /// The author of the message, by the name they gave themselves (ownName) when they are confirmed, else by the
        /// label of their key: an older client wrote its word for whoever uses it over a message of its own.
        case author
        /// Ours, so forwarded by an older version of ours: our word for us, which is shown and never written.
        case you
    }

    /// The side of a row: ours at the end edge on bubble-own, theirs at the start edge on bubble-other.
    enum Side: Equatable {
        case own
        case other
    }

    /// A row as a chat shows it: its side, the line over its words, and the words.
    struct RowSide: Equatable {
        let side: Side
        let line: Line?
        let words: String
        /// The name and the tile of an author over it: never in Saved Messages, whose rows of somebody else stand at the
        /// start edge with their forwarded line alone.
        let showsAuthor: Bool
    }

    /// How a chat shows the stored `text` of a message; `outgoing` when we sent it. Every row of Saved Messages is ours,
    /// but one with a header is of whom it names, at the start edge on bubble-other, with no name and no tile; one that
    /// names us (an older version wrote "You" over a message of its own) is ours, with no line. The side of a row of a
    /// conversation is decided here alone (ChatPrivateController.rowSide(of:)).
    static func rowSide(text: String, inSavedMessages: Bool, outgoing: Bool) -> RowSide {
        return rowSide(text: text, forward: parse(text), inSavedMessages: inSavedMessages, outgoing: outgoing)
    }

    /// KHANDAQ (15.12.2026, inbox #171): as `rowSide`, for the line of a forwarded file, which may have no words: the
    /// side of the file, the line over it and the words of its caption.
    static func lineSide(text: String, inSavedMessages: Bool, outgoing: Bool) -> RowSide {
        return rowSide(text: text, forward: parseLine(text), inSavedMessages: inSavedMessages, outgoing: outgoing)
    }

    private static func rowSide(text: String, forward: Forward?, inSavedMessages: Bool, outgoing: Bool) -> RowSide {
        let ours = inSavedMessages || outgoing
        guard let forward = forward else {
            return RowSide(side: ours ? .own : .other, line: nil, words: text, showsAuthor: !inSavedMessages)
        }
        let outer = forward.names[0]
        if inSavedMessages {
            if isSelf(outer.name) {
                return RowSide(side: .own, line: nil, words: forward.words, showsAuthor: false)
            }
            return RowSide(side: .other, line: .said(name: outer.name, group: outer.group), words: forward.words,
                           showsAuthor: false)
        }
        let line: Line
        if isSelf(outer.name) {
            line = ours ? .you : .author
        }
        else {
            line = .said(name: outer.name, group: outer.group)
        }
        return RowSide(side: ours ? .own : .other, line: line, words: forward.words, showsAuthor: true)
    }

    /// The text a chat shows for a stored `text`: its line over the words, in the words of this device, and the words.
    /// `authorName` is the name the author of the message gave themselves, `authorLabel` the label of their key;
    /// `withholdsAuthor`: nobody confirmed the author (AirGroupTranscript.withholdsAuthor), and a line that names the
    /// author of the message names them by the label of their key. A line that names somebody in words says what it says,
    /// whoever's message it is: nothing confirms it (tools/forwards, "confirmed" in the reads).
    static func shown(_ text: String,
                      inSavedMessages: Bool,
                      outgoing: Bool,
                      authorName: String?,
                      authorLabel: String,
                      withholdsAuthor: Bool = false) -> String {
        let row = rowSide(text: text, inSavedMessages: inSavedMessages, outgoing: outgoing)
        guard let line = row.line else {
            return row.words
        }
        return said(line, authorName: authorName, authorLabel: authorLabel, withholdsAuthor: withholdsAuthor) + "\n"
            + row.words
    }

    /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): how a chat shows the line `text` of a
    /// forwarded file: the line over the file in the words of this device, without the mark that opens it on the wire
    /// (nil for none, as over a file of ours in Saved Messages), its side, and the words of its caption.
    static func shownLine(_ text: String,
                          inSavedMessages: Bool,
                          outgoing: Bool,
                          authorName: String?,
                          authorLabel: String,
                          withholdsAuthor: Bool = false) -> (line: String?, side: Side, words: String) {
        let row = lineSide(text: text, inSavedMessages: inSavedMessages, outgoing: outgoing)
        let line = row.line.map {
            String(said($0, authorName: authorName, authorLabel: authorLabel, withholdsAuthor: withholdsAuthor)
                .dropFirst(mark.count))
        }
        return (line, row.side, row.words)
    }

    /// The line of `line` as this device shows it, with the mark that opens it.
    private static func said(_ line: Line, authorName: String?, authorLabel: String, withholdsAuthor: Bool) -> String {
        switch line {
            case .said(let name, let group):
                return lineText(name: name, group: group)
            case .author:
                let own = ownName(authorName)
                return lineText(name: withholdsAuthor || own.isEmpty ? authorLabel : own, group: nil)
            case .you:
                return lineText(name: String(localized: "chat_reply_self_name"), group: nil)
        }
    }

    /// The forwarded line as this device shows it: "Forwarded from" and the name, isolated, with its group; "Forwarded"
    /// alone for nobody.
    private static func lineText(name: String, group: String?) -> String {
        let said = name.isEmpty
            ? String(localized: "chat_forwarded_noname")
            : String(localized: "chat_forwarded_from_format", NameDisplay.isolate(name) as NSString)
        return mark + said + (group.map { dot + NameDisplay.isolate($0) } ?? "")
    }

    // MARK: - Writing a forward

    /// The header a forward writes.
    enum Header: Equatable {
        /// The name, "" for nobody, with the group of a member's row into Saved Messages.
        case named(name: String, group: String?)
        /// The label of the key of an author whose own name is none, a word for nobody or a word for us.
        case label(group: String?)
    }

    /// What a forward sends: the header (nil for none) and the words.
    struct Goes: Equatable {
        let header: Header?
        let words: String
    }

    /// What a forward of a row with the stored `text` sends; nil when it has no words. `ours`: we sent the row (every
    /// row of Saved Messages is ours); `authorName`: the name its author gave themselves, ours for ours; `group`: the
    /// title of the group a member's row is in, nil for a row of a person or of Saved Messages.
    static func goes(text: String, ours: Bool, authorName: String?, confirmed: Bool, group: String?, toSaved: Bool) -> Goes? {
        let forward = parse(text)
        let words = forward?.words ?? text
        guard !isBlank(words) else {
            return nil
        }
        if ours {
            if let outer = forward?.names.first, !isSelf(outer.name) {
                // A forward of ours: this device wrote its line by the key of the author, and it goes on as it is.
                return Goes(header: .named(name: outer.name, group: toSaved ? outer.group : nil), words: words)
            }
            if toSaved {
                return Goes(header: nil, words: words)
            }
            return Goes(header: .named(name: ownName(authorName), group: nil), words: words)
        }
        let savedGroup = toSaved ? group : nil
        if !confirmed {
            return Goes(header: .named(name: "", group: savedGroup), words: words)
        }
        let own = ownName(authorName)
        return Goes(header: own.isEmpty ? .label(group: savedGroup) : .named(name: own, group: savedGroup), words: words)
    }

    /// The header line of a forward in the words of this device: the mark and "Forwarded from" and the name (`label`, the
    /// label of the author's key, for .label), and the group after a dot; the mark and "Forwarded" for nobody, before the
    /// dot of a group too ("Forwarded · Lessons"), which every client reads as nobody with the group. KHANDAQ (task 25,
    /// docs/APP-LANGUAGES.md decision 5): the line travels, so a device in a language other than those every client
    /// reads (AppStrings.wireLanguages) writes it in English; its own screen shows it in its own words (`shown`).
    static func headerLine(_ header: Header, label: String, language: String = AppLanguage.current) -> String {
        let words = AppStrings.wireLanguage(language)
        let name: String
        let group: String?
        switch header {
            case .named(let named, let inGroup):
                name = named
                group = inGroup
            case .label(let inGroup):
                name = label
                group = inGroup
        }
        let said = name.isEmpty
            ? AppStrings.string("chat_forwarded_noname", language: words)
            : String(format: AppStrings.string("chat_forwarded_from_format", language: words), oneLine(name))
        return mark + said + (group.map { dot + oneLine($0) } ?? "")
    }

    // MARK: - The line of a forwarded file (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171)

    /// The line of a forwarded file `text` is: its header lines and the words after them, which may be none, the last
    /// header line ending where the text does; nil for a text that opens with no header line (ForwardLine).
    static func parseLine(_ text: String) -> Forward? {
        if let forward = parse(text) {
            return forward
        }
        let scalars = Array(text.unicodeScalars)
        var names: [Named] = []
        var at = 0
        while names.count < maxHeaders {
            guard let start = afterMark(scalars, at) else {
                break
            }
            let end = scalars[start...].firstIndex(of: "\n") ?? scalars.count
            guard end - start <= headerMaxChars else {
                break
            }
            let label = trimmedAsJava(scalars[start..<end])
            if label.isEmpty {
                break
            }
            names.append(nameIn(label))
            at = min(end + 1, scalars.count)
        }
        guard !names.isEmpty, isBlank(String(String.UnicodeScalarView(scalars[at...]))) else {
            return nil
        }
        return Forward(names: names, words: "")
    }

    /// The words a caption shows: those after the header lines of the line of a forwarded file (parseLine), all of
    /// them for a caption that is no line.
    static func lineWords(_ text: String) -> String {
        return parseLine(text)?.words ?? text
    }

    /// What the line of a forward of a file sends (tools/forwards "lines"): the header a forward of a text of its row
    /// writes (`goes`), from `line`, the line the file has here (nil for none), and `words`, the caption of a picture or an
    /// album ("" for none). Nil when nothing goes: a file of ours into Saved Messages with no words; a Goes without a
    /// header is the words of a caption alone, no line.
    static func lineGoes(line: String?, words: String, ours: Bool, authorName: String?, confirmed: Bool, group: String?,
                         toSaved: Bool) -> Goes? {
        var head = ""
        if let line = line, let forward = parseLine(line) {
            let scalars = Array(line.unicodeScalars)
            head = String(String.UnicodeScalarView(scalars[0..<(scalars.count - forward.words.unicodeScalars.count)]))
            if !head.hasSuffix("\n") {
                head += "\n"
            }
        }
        // The header of the line it has here takes the place of the text of the row, its words a character that is no
        // space, which goes keeps after the header it writes.
        guard let goes = goes(text: head + "\u{2063}", ours: ours, authorName: authorName, confirmed: confirmed,
                              group: group, toSaved: toSaved) else {
            return nil
        }
        if goes.header == nil && isBlank(words) {
            return nil
        }
        return Goes(header: goes.header, words: isBlank(words) ? "" : words)
    }

    /// The text of a line as it goes, in the words of this device (`headerLine`): the header, then the words on the
    /// lines after it, or the header alone.
    static func lineText(_ goes: Goes, label: String, language: String = AppLanguage.current) -> String? {
        guard let header = goes.header else {
            return nil
        }
        let said = headerLine(header, label: label, language: language)
        return isBlank(goes.words) ? said : said + "\n" + goes.words
    }

    // MARK: - Helpers

    /// A name or a group on the one line of a header.
    private static func oneLine(_ text: String) -> String {
        return text.replacingOccurrences(of: "\r", with: " ").replacingOccurrences(of: "\n", with: " ")
    }

    /// The position after the mark of a header line that starts at `at`, after spaces and tabs; nil for another line.
    private static func afterMark(_ scalars: [Unicode.Scalar], _ at: Int) -> Int? {
        var index = at
        while index < scalars.count, scalars[index] == " " || scalars[index] == "\t" {
            index += 1
        }
        let markScalars = Array(mark.unicodeScalars)
        guard index + markScalars.count <= scalars.count,
              Array(scalars[index..<(index + markScalars.count)]) == markScalars else {
            return nil
        }
        return index + markScalars.count
    }

    /// Java's String.trim: what lies at or under U+0020 at either end goes.
    private static func trimmedAsJava(_ scalars: ArraySlice<Unicode.Scalar>) -> String {
        guard let first = scalars.firstIndex(where: { $0.value > 0x20 }),
              let last = scalars.lastIndex(where: { $0.value > 0x20 }) else {
            return ""
        }
        return String(String.UnicodeScalarView(scalars[first...last]))
    }

    /// Whether `text` holds nothing but spaces and control characters.
    private static func isBlank(_ text: String) -> Bool {
        return text.unicodeScalars.allSatisfy { $0.value <= 0x20 }
    }
}
