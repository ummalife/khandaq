// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (X-6, docs/TEXT-FORMATTING.md, MSG-32): the marks of text formatting, *bold*, /italic/, _underline_, ~strike~,
/// `code` and the ``` block, their doubled forms, and the quote lines, found as the contract finds them: a port of the
/// reference of tools/text-formatting/build_format_vectors.py, run over format_vectors.json by TextFormatVectorsTests.
/// No view here: the bubble puts what it finds on its words (BubbleView).
///
/// The words are read one Unicode scalar at a time, as the reference reads them; what comes out is given per UTF-16
/// unit of the words, as NSAttributedString counts.
enum TextFormat {
    /// The choices of Settings > Chats > Text formatting (section 1), as `user-info/text-formatting` stores them.
    enum Mode: Int {
        case off = 0
        case keep = 1
        case hide = 2
    }

    struct Styles: OptionSet, Equatable {
        let rawValue: UInt8

        static let bold = Styles(rawValue: 1)
        static let italic = Styles(rawValue: 1 << 1)
        static let underline = Styles(rawValue: 1 << 2)
        static let strike = Styles(rawValue: 1 << 3)
        static let code = Styles(rawValue: 1 << 4)
    }

    /// What a code block holds at most, and how long the words may be to be formatted at all (UTF-16 units).
    static let blockMax = 8000
    static let wordsMax = 16000

    /// The marks in the order their spans are found (section 3.4), and the style of each.
    static let marks: [(sign: String, style: Styles)] = [
        ("```", .code), ("`", .code), ("/", .italic), ("*", .bold), ("_", .underline), ("~", .strike),
        ("**", .bold), ("//", .italic), ("__", .underline), ("~~", .strike),
    ]

    /// White space (section 3.1): Unicode's White_Space property.
    static let whiteSpace: [UInt32] = [0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x20, 0x85, 0xA0, 0x1680, 0x2000, 0x2001, 0x2002,
                                        0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A, 0x2028, 0x2029,
                                        0x202F, 0x205F, 0x3000]

    /// The signs of the marks: never the punctuation that bounds a span.
    static let markSigns: Set<UInt32> = [0x2A, 0x2F, 0x5F, 0x7E, 0x60]

    /// What starts a quote line (section 3.8).
    static let quoteSigns: Set<UInt32> = [0x3E, 0xFF1E]

    /// A keycap: one of these, then U+FE0F or not, then U+20E3.
    static let keycapBases = "#*0123456789"

    /// The emoji that may stand right after a closing mark (section 3.1): docs/NAMES.md's tables, as
    /// format_vectors.json lists them.
    static let emojiRanges: [(UInt32, UInt32)] = [
        (0x00A9, 0x00A9), (0x00AE, 0x00AE), (0x203C, 0x203C), (0x2049, 0x2049), (0x2122, 0x2122), (0x2139, 0x2139),
        (0x2194, 0x2199), (0x21A9, 0x21AA), (0x231A, 0x231B), (0x2328, 0x2328), (0x2388, 0x2388), (0x23CF, 0x23CF),
        (0x23E9, 0x23F3), (0x23F8, 0x23FA), (0x24C2, 0x24C2), (0x25AA, 0x25AB), (0x25B6, 0x25B6), (0x25C0, 0x25C0),
        (0x25FB, 0x25FE), (0x2600, 0x2605), (0x2607, 0x2612), (0x2614, 0x2685), (0x2690, 0x2705), (0x2708, 0x2712),
        (0x2714, 0x2714), (0x2716, 0x2716), (0x271D, 0x271D), (0x2721, 0x2721), (0x2728, 0x2728), (0x2733, 0x2734),
        (0x2744, 0x2744), (0x2747, 0x2747), (0x274C, 0x274C), (0x274E, 0x274E), (0x2753, 0x2755), (0x2757, 0x2757),
        (0x2763, 0x2767), (0x2795, 0x2797), (0x27A1, 0x27A1), (0x27B0, 0x27B0), (0x27BF, 0x27BF), (0x2934, 0x2935),
        (0x2B05, 0x2B07), (0x2B1B, 0x2B1C), (0x2B50, 0x2B50), (0x2B55, 0x2B55), (0x3030, 0x3030), (0x303D, 0x303D),
        (0x3297, 0x3297), (0x3299, 0x3299), (0x1F000, 0x1F0FF), (0x1F10D, 0x1F10F), (0x1F12F, 0x1F12F),
        (0x1F16C, 0x1F171), (0x1F17E, 0x1F17F), (0x1F18E, 0x1F18E), (0x1F191, 0x1F19A), (0x1F1AD, 0x1F1FF),
        (0x1F201, 0x1F20F), (0x1F21A, 0x1F21A), (0x1F22F, 0x1F22F), (0x1F232, 0x1F23A), (0x1F23C, 0x1F23F),
        (0x1F249, 0x1F53D), (0x1F546, 0x1F64F), (0x1F680, 0x1F6FF), (0x1F774, 0x1F77F), (0x1F7D5, 0x1F7FF),
        (0x1F80C, 0x1F80F), (0x1F848, 0x1F84F), (0x1F85A, 0x1F85F), (0x1F888, 0x1F88F), (0x1F8AE, 0x1F8FF),
        (0x1F90C, 0x1F93A), (0x1F93C, 0x1F945), (0x1F947, 0x1FAFF), (0x1FC00, 0x1FFFD),
    ]

    /// What a choice draws of words, per UTF-16 unit of them.
    struct Shown: Equatable {
        let text: String
        /// The styles of each unit.
        let styles: [Styles]
        /// A unit not drawn: a mark under Hide the marks, or a line break next to a fence (section 4).
        let hidden: [Bool]
        /// A unit of a quote line (section 3.8).
        let quote: [Bool]

        /// Whether anything is styled, hidden or a quote line.
        var any: Bool {
            return styles.contains { !$0.isEmpty } || hidden.contains(true) || quote.contains(true)
        }

        /// The words as the choice draws them, the hidden units left out.
        var drawn: String {
            let units = Array(text.utf16)
            var kept: [UInt16] = []
            kept.reserveCapacity(units.count)
            for (index, unit) in units.enumerated() where !hidden[index] {
                kept.append(unit)
            }
            return String(decoding: kept, as: UTF16.self)
        }
    }

    /// The inks of a member's name (section 7).
    enum NameInk: String {
        case tone
        case ink
        case meta
    }

    /// The ink of a member's name over a run or over a quote (section 7): somebody nobody here knows in the meta colour;
    /// in a group with Colored names in groups off, the bubble's ink; else the tone of the key ("You" in tone-5).
    static func nameInk(inGroup: Bool, coloredNames: Bool, nobody: Bool) -> NameInk {
        if nobody {
            return .meta
        }
        return inGroup && !coloredNames ? .ink : .tone
    }

    /// What `mode` draws of `text`: its web addresses `links` (docs/LINKS.md section 16) and mentions `mentions` as
    /// UTF-16 ranges; a link or a mention is never a mark. Off draws the quote lines alone, and so do words longer than
    /// `wordsMax`.
    static func shown(_ text: String, links: [NSRange] = [], mentions: [NSRange] = [], mode: Mode) -> Shown {
        var cells = Cells(text, links: links, mentions: mentions)
        if mode != .off && text.utf16.count <= wordsMax {
            cells.format(hide: mode == .hide)
        }
        cells.markQuoteLines()
        let units = text.utf16.count
        var styles = [Styles](repeating: [], count: units)
        var hidden = [Bool](repeating: false, count: units)
        var quote = [Bool](repeating: false, count: units)
        for cell in 0..<cells.count {
            let end = cell + 1 < cells.count ? cells.start[cell + 1] : units
            for unit in cells.start[cell]..<end {
                styles[unit] = cells.styles[cell]
                hidden[unit] = cells.hidden[cell]
                quote[unit] = cells.quote[cell]
            }
        }
        return Shown(text: text, styles: styles, hidden: hidden, quote: quote)
    }

    // MARK: - The reference

    private struct Cells {
        let count: Int
        let scalar: [UInt32]
        /// The UTF-16 offset of each cell.
        let start: [Int]
        var link: [Int]
        var mention: [Int]
        var styles: [Styles]
        /// The span a cell is a mark of, or -1; and whether it opens it.
        var span: [Int]
        var opens: [Bool]
        var literal: [Bool]
        var hidden: [Bool]
        var quote: [Bool]

        init(_ text: String, links: [NSRange], mentions: [NSRange]) {
            var scalars: [UInt32] = []
            var starts: [Int] = []
            var offset = 0
            for unicodeScalar in text.unicodeScalars {
                scalars.append(unicodeScalar.value)
                starts.append(offset)
                offset += unicodeScalar.value > 0xFFFF ? 2 : 1
            }
            count = scalars.count
            scalar = scalars
            start = starts
            link = [Int](repeating: -1, count: count)
            mention = [Int](repeating: -1, count: count)
            styles = [Styles](repeating: [], count: count)
            span = [Int](repeating: -1, count: count)
            opens = [Bool](repeating: false, count: count)
            literal = [Bool](repeating: false, count: count)
            hidden = [Bool](repeating: false, count: count)
            quote = [Bool](repeating: false, count: count)
            var cellOfUnit = [Int](repeating: count, count: offset + 1)
            for (cell, unit) in starts.enumerated() {
                cellOfUnit[unit] = cell
                if scalars[cell] > 0xFFFF {
                    cellOfUnit[unit + 1] = cell
                }
            }
            Cells.mark(links, into: &link, cellOfUnit: cellOfUnit, units: offset)
            Cells.mark(mentions, into: &mention, cellOfUnit: cellOfUnit, units: offset)
        }

        private static func mark(_ ranges: [NSRange], into: inout [Int], cellOfUnit: [Int], units: Int) {
            for (number, range) in ranges.enumerated() {
                guard range.location != NSNotFound, range.length > 0, NSMaxRange(range) <= units else {
                    continue
                }
                for cell in cellOfUnit[range.location]..<cellOfUnit[NSMaxRange(range)] {
                    into[cell] = number
                }
            }
        }

        func isSpace(_ at: Int) -> Bool {
            return span[at] < 0 && TextFormat.isWhiteSpace(scalar[at])
        }

        func isMark(_ at: Int, _ sign: UInt32) -> Bool {
            return scalar[at] == sign && span[at] < 0 && !literal[at] && link[at] < 0 && mention[at] < 0
        }

        func boundedBefore(_ at: Int) -> Bool {
            if at == 0 || isSpace(at - 1) {
                return true
            }
            return span[at - 1] < 0 && TextFormat.opens(scalar[at - 1])
        }

        func startsEmoji(_ at: Int) -> Bool {
            if TextFormat.isEmoji(scalar[at]) {
                return true
            }
            guard let base = Unicode.Scalar(scalar[at]), TextFormat.keycapBases.unicodeScalars.contains(base) else {
                return false
            }
            var after = at + 1
            if after < count && scalar[after] == 0xFE0F {
                after += 1
            }
            return after < count && scalar[after] == 0x20E3
        }

        func boundedAfter(_ end: Int) -> Bool {
            if end == count || isSpace(end) {
                return true
            }
            return span[end] < 0 && (TextFormat.isPunctuation(scalar[end]) || startsEmoji(end))
        }

        /// A span of one mark starting at `at` (section 3.2): its end, or nil.
        func matchSingle(_ at: Int, _ sign: UInt32) -> Int? {
            guard isMark(at, sign), boundedBefore(at) else {
                return nil
            }
            guard at + 1 < count, !isSpace(at + 1) else {
                return nil
            }
            for k in (at + 1)..<count {
                if scalar[k] == 0x0A {
                    return nil
                }
                if isMark(k, sign) {
                    // The first mark after the opening one closes the span, or none does.
                    if k == at + 1 || isSpace(k - 1) || !boundedAfter(k + 1) {
                        return nil
                    }
                    return k + 1
                }
            }
            return nil
        }

        /// A span of a doubled mark starting at `at` (section 3.3): its end, or nil.
        func matchDouble(_ at: Int, _ sign: UInt32) -> Int? {
            guard at + 1 < count, isMark(at, sign), isMark(at + 1, sign) else {
                return nil
            }
            guard boundedBefore(at), at + 2 < count, !isSpace(at + 2) else {
                return nil
            }
            guard at + 3 < count - 1 else {
                return nil
            }
            for k in (at + 3)..<(count - 1) {
                if scalar[k - 1] == 0x0A {
                    return nil
                }
                if isMark(k, sign) && isMark(k + 1, sign) && !isSpace(k - 1) && boundedAfter(k + 2) {
                    return k + 2
                }
            }
            return nil
        }

        /// A code block starting at `at` (section 3.5): its end, or nil.
        func matchBlock(_ at: Int) -> Int? {
            guard at + 3 < count, isMark(at, 0x60), isMark(at + 1, 0x60), isMark(at + 2, 0x60), boundedBefore(at) else {
                return nil
            }
            if scalar[at + 3] == 0x60 {
                return nil
            }
            guard at + 4 < count - 2 else {
                return nil
            }
            var held = 0
            for k in (at + 4)..<(count - 2) {
                held += scalar[k - 1] > 0xFFFF ? 2 : 1
                if held > TextFormat.blockMax {
                    return nil
                }
                if isMark(k, 0x60) && isMark(k + 1, 0x60) && isMark(k + 2, 0x60) && scalar[k - 1] != 0x60
                    && boundedAfter(k + 3) {
                    return k + 3
                }
            }
            return nil
        }

        /// The span would hold one mark of a span found before and not the other (section 3.4).
        func crosses(_ at: Int, _ end: Int, _ size: Int) -> Bool {
            guard at + size < end - size else {
                return false
            }
            var sides: [Int: Int] = [:]
            for k in (at + size)..<(end - size) where span[k] >= 0 {
                sides[span[k], default: 0] |= opens[k] ? 1 : 2
            }
            return sides.values.contains { $0 != 3 }
        }

        /// Finds the spans, mark by mark in the order of `marks`, and styles what they hold.
        mutating func format(hide: Bool) {
            var number = 0
            for (sign, style) in TextFormat.marks {
                let signScalars = Array(sign.unicodeScalars)
                let size = signScalars.count
                let first = signScalars[0].value
                var at = 0
                while at < count {
                    let found: Int?
                    if size == 3 {
                        found = matchBlock(at)
                    } else if size == 2 {
                        found = matchDouble(at, first)
                    } else {
                        found = matchSingle(at, first)
                    }
                    guard let end = found else {
                        at += 1
                        continue
                    }
                    if !crosses(at, end, size) {
                        for j in 0..<size {
                            span[at + j] = number
                            opens[at + j] = true
                            span[end - 1 - j] = number
                            opens[end - 1 - j] = false
                        }
                        for k in at..<end {
                            styles[k].insert(style)
                            if hide && (k < at + size || k >= end - size) {
                                hidden[k] = true
                            }
                        }
                        if style == .code {
                            for k in (at + size)..<(end - size) {
                                literal[k] = true
                            }
                        }
                        if size == 3 && hide {
                            let held = (at + size)..<(end - size)
                            if held.contains(where: { scalar[$0] != 0x0A }) {
                                // Section 4: the line breaks next to the fences go with them.
                                if scalar[at + size] == 0x0A {
                                    hidden[at + size] = true
                                }
                                if scalar[end - size - 1] == 0x0A {
                                    hidden[end - size - 1] = true
                                }
                            }
                        }
                        number += 1
                    }
                    at = end
                }
            }
        }

        /// Section 3.8: a line whose first character is a quote sign outside code is a quote line, whole.
        mutating func markQuoteLines() {
            var lineStart = 0
            for index in 0...count {
                if index < count && scalar[index] != 0x0A {
                    continue
                }
                if lineStart < index && TextFormat.quoteSigns.contains(scalar[lineStart]) && !literal[lineStart] {
                    for k in lineStart..<index {
                        quote[k] = true
                    }
                }
                lineStart = index + 1
            }
        }
    }

    static func isWhiteSpace(_ scalar: UInt32) -> Bool {
        return whiteSpace.contains(scalar)
    }

    /// May stand right before an opening mark: Unicode's Ps and Pi, and the keyboard's two quotation marks.
    static func opens(_ scalar: UInt32) -> Bool {
        if scalar == 0x22 || scalar == 0x27 {
            return true
        }
        guard let value = Unicode.Scalar(scalar) else {
            return false
        }
        switch value.properties.generalCategory {
            case .openPunctuation, .initialPunctuation:
                return true
            default:
                return false
        }
    }

    /// May stand right after a closing mark: punctuation (Unicode's P categories), but the signs of the marks.
    static func isPunctuation(_ scalar: UInt32) -> Bool {
        if markSigns.contains(scalar) {
            return false
        }
        guard let value = Unicode.Scalar(scalar) else {
            return false
        }
        switch value.properties.generalCategory {
            case .connectorPunctuation, .dashPunctuation, .openPunctuation, .closePunctuation, .initialPunctuation,
                 .finalPunctuation, .otherPunctuation:
                return true
            default:
                return false
        }
    }

    static func isEmoji(_ scalar: UInt32) -> Bool {
        return emojiRanges.contains { scalar >= $0.0 && scalar <= $0.1 }
    }
}

/// KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 1, MSG-32): the two choices of Settings > Chats about how the words of
/// a message look: Text formatting (Off, Keep the marks, Hide the marks; Keep the marks by default) and Colored names in
/// groups (on by default). Stored in UserDefaults on this device, never sent. A new choice makes the session again, as
/// new text settings do (ThemeAppearance.textDidChangeNotification), so every message is drawn in it.
enum ChatWordsLook {
    static let textFormattingKey = "user-info/text-formatting"
    static let coloredNamesKey = "user-info/colored-names-in-groups"

    /// Where the choices are kept; a test gives its own.
    static var defaults = UserDefaults.standard

    /// Off, Keep the marks or Hide the marks; a stored value out of 0 to 2 is the default.
    static var textFormatting: TextFormat.Mode {
        guard let stored = defaults.object(forKey: textFormattingKey) as? Int else {
            return .keep
        }
        return TextFormat.Mode(rawValue: stored) ?? .keep
    }

    static var coloredNamesInGroups: Bool {
        return defaults.object(forKey: coloredNamesKey) as? Bool ?? true
    }

    /// Keeps a choice; `changed` runs when it differs from the one kept.
    static func setTextFormatting(_ mode: TextFormat.Mode, changed: () -> Void = {}) {
        let before = textFormatting
        defaults.set(mode.rawValue, forKey: textFormattingKey)
        if before != mode {
            changed()
        }
    }

    static func setColoredNamesInGroups(_ on: Bool, changed: () -> Void = {}) {
        let before = coloredNamesInGroups
        defaults.set(on, forKey: coloredNamesKey)
        if before != on {
            changed()
        }
    }
}
