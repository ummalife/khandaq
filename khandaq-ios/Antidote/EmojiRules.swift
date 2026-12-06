// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 27, docs/DESIGN-emoji.md): which emoji Khandaq never offers or draws, and which ones Settings > Chats
/// > Hide emoji of living beings takes away. A port of tools/emoji/emoji_reference.py over the tables generated from
/// the rules (EmojiRulesTables.swift); EmojiRulesTests checks it against every vector of tools/emoji/emoji_vectors.json.
enum EmojiRules {
    enum Kind: String {
        case removed
        case living
        case shown
    }

    private static let vs15: UInt32 = 0xFE0E
    private static let vs16: UInt32 = 0xFE0F
    private static let zwj: UInt32 = 0x200D
    private static let keycap: UInt32 = 0x20E3

    /// Unicode White_Space, and the invisible characters that are left when the units around them go.
    private static let blank: Set<UInt32> = Set([0x0009, 0x000A, 0x000B, 0x000C, 0x000D, 0x0020, 0x0085, 0x00A0,
                                                 0x1680, 0x2028, 0x2029, 0x202F, 0x205F, 0x2060, 0x3000, 0xFE0E,
                                                 0xFE0F, 0xFEFF] + Array(0x2000...0x200D))

    private static let removedSequences: [[UInt32]] = EmojiRulesTables.removedSequences
    private static let livingSequences: [[UInt32]] = EmojiRulesTables.livingSequences

    // MARK: - The units of a text

    static func isSkinTone(_ point: UInt32) -> Bool {
        return point >= 0x1F3FB && point <= 0x1F3FF
    }

    private static func isTag(_ point: UInt32) -> Bool {
        return point >= 0xE0020 && point <= 0xE007F
    }

    private static func isRegionalIndicator(_ point: UInt32) -> Bool {
        return point >= 0x1F1E6 && point <= 0x1F1FF
    }

    private static func isExtender(_ point: UInt32) -> Bool {
        return point == vs15 || point == vs16 || point == keycap || isSkinTone(point) || isTag(point)
    }

    /// U+00A9, U+00AE, U+203C to U+3299 without U+20D0 to U+20FF, and U+1F000 to U+1FAFF without the skin tones and
    /// the regional indicators.
    private static func isMember(_ point: UInt32) -> Bool {
        if point == 0x00A9 || point == 0x00AE {
            return true
        }
        if point >= 0x203C && point <= 0x3299 {
            return !(point >= 0x20D0 && point <= 0x20FF)
        }
        if point >= 0x1F000 && point <= 0x1FAFF {
            return !isSkinTone(point) && !isRegionalIndicator(point)
        }
        return false
    }

    private static func isKeycapBase(_ point: UInt32) -> Bool {
        return (point >= 0x30 && point <= 0x39) || point == 0x23 || point == 0x2A
    }

    private static func skipExtenders(_ points: [UInt32], _ start: Int) -> Int {
        var position = start
        while position < points.count && isExtender(points[position]) {
            position += 1
        }
        return position
    }

    /// The emoji units of the code points, as ranges of their indexes, in order and never overlapping.
    static func units(_ points: [UInt32]) -> [Range<Int>] {
        var out: [Range<Int>] = []
        var position = 0
        while position < points.count {
            let point = points[position]
            if isRegionalIndicator(point) {
                var end = position + 1
                if end < points.count && isRegionalIndicator(points[end]) {
                    end += 1
                }
                end = skipExtenders(points, end)
                out.append(position..<end)
                position = end
                continue
            }
            if isKeycapBase(point) {
                var end = position + 1
                if end < points.count && (points[end] == vs15 || points[end] == vs16) {
                    end += 1
                }
                if end < points.count && points[end] == keycap {
                    out.append(position..<(end + 1))
                    position = end + 1
                    continue
                }
                position += 1
                continue
            }
            if isMember(point) || isSkinTone(point) {
                var end = skipExtenders(points, position + 1)
                while end + 1 < points.count && points[end] == zwj && isMember(points[end + 1]) {
                    end = skipExtenders(points, end + 2)
                }
                out.append(position..<end)
                position = end
                continue
            }
            position += 1
        }
        return out
    }

    static func units(of text: String) -> [String] {
        let points = scalars(text)
        return units(points).map { string(points[$0]) }
    }

    // MARK: - Classes

    private static func inRanges(_ point: UInt32, _ ranges: [UInt32]) -> Bool {
        var low = 0
        var high = ranges.count / 2 - 1
        while low <= high {
            let middle = (low + high) / 2
            if point < ranges[2 * middle] {
                high = middle - 1
            } else if point > ranges[2 * middle + 1] {
                low = middle + 1
            } else {
                return true
            }
        }
        return false
    }

    private static func contains(_ haystack: [UInt32], _ needle: [UInt32]) -> Bool {
        guard !needle.isEmpty, needle.count <= haystack.count else {
            return false
        }
        for start in 0...(haystack.count - needle.count) where haystack[start] == needle[0] {
            if Array(haystack[start..<(start + needle.count)]) == needle {
                return true
            }
        }
        return false
    }

    /// The unit without U+FE0E, U+FE0F and the skin tones.
    static func bare<C: Collection>(_ unit: C) -> [UInt32] where C.Element == UInt32 {
        return unit.filter { $0 != vs15 && $0 != vs16 && !isSkinTone($0) }
    }

    static func classify<C: Collection>(_ unit: C) -> Kind where C.Element == UInt32 {
        let plain = bare(unit)
        if plain.contains(where: { inRanges($0, EmojiRulesTables.removedRanges) })
            || removedSequences.contains(where: { contains(plain, $0) }) {
            return .removed
        }
        if plain.contains(where: { inRanges($0, EmojiRulesTables.livingRanges) })
            || livingSequences.contains(where: { contains(plain, $0) }) {
            return .living
        }
        return .shown
    }

    static func classify(_ unit: String) -> Kind {
        return classify(scalars(unit))
    }

    private static func hidden<C: Collection>(_ unit: C, hidingLivingBeings: Bool) -> Bool where C.Element == UInt32 {
        switch classify(unit) {
        case .removed:
            return true
        case .living:
            return hidingLivingBeings
        case .shown:
            return false
        }
    }

    // MARK: - What is offered, drawn and typed

    /// Whether a picker, the quick reactions or a reaction of ours may offer or use the item.
    static func offered(_ item: String, hidingLivingBeings: Bool) -> Bool {
        let points = scalars(item)
        return !units(points).contains { hidden(points[$0], hidingLivingBeings: hidingLivingBeings) }
    }

    private static func leftOut(_ text: String, hidingLivingBeings: Bool, joinSpaces: Bool) -> String {
        // Nothing below U+00A9 is an emoji, nor starts one but a keycap, which is never hidden.
        guard text.unicodeScalars.contains(where: { $0.value >= 0xA9 }) else {
            return text
        }
        let points = scalars(text)
        var out: [UInt32] = []
        var position = 0
        var changed = false
        for unit in units(points) where hidden(points[unit], hidingLivingBeings: hidingLivingBeings) {
            changed = true
            out.append(contentsOf: points[position..<unit.lowerBound])
            position = unit.upperBound
            guard joinSpaces else {
                continue
            }
            if (out.isEmpty || out.last == 0x20 || out.last == 0x0A) && position < points.count
                && points[position] == 0x20 {
                position += 1
            } else if (position == points.count || points[position] == 0x0A) && out.last == 0x20 {
                out.removeLast()
            }
        }
        guard changed else {
            return text
        }
        out.append(contentsOf: points[position...])
        return string(out[...])
    }

    /// The text as it is drawn: the hidden units left out whole, the spaces around them joined.
    static func drawn(_ text: String, hidingLivingBeings: Bool) -> String {
        return leftOut(text, hidingLivingBeings: hidingLivingBeings, joinSpaces: true)
    }

    /// Whether a message shows "Emoji hidden": it had something visible, and nothing visible is left once drawn.
    static func hiddenNote(_ text: String, hidingLivingBeings: Bool) -> Bool {
        return !isBlank(text) && isBlank(drawn(text, hidingLivingBeings: hidingLivingBeings))
    }

    static func isBlank(_ text: String) -> Bool {
        return text.unicodeScalars.allSatisfy { blank.contains($0.value) }
    }

    /// The text as the composer keeps it and as Khandaq sends, copies or forwards it: without its removed units.
    static func typed(_ text: String) -> String {
        return leftOut(text, hidingLivingBeings: false, joinSpaces: false)
    }

    static func quickReactions(hidingLivingBeings: Bool) -> [String] {
        return EmojiRulesTables.quickReactions.map { string($0[...]) }
            .filter { offered($0, hidingLivingBeings: hidingLivingBeings) }
    }

    // MARK: - Code points

    static func scalars(_ text: String) -> [UInt32] {
        return text.unicodeScalars.map { $0.value }
    }

    static func string(_ points: ArraySlice<UInt32>) -> String {
        var view = String.UnicodeScalarView()
        for point in points {
            if let scalar = Unicode.Scalar(point) {
                view.append(scalar)
            }
        }
        return String(view)
    }
}
