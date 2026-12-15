// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

enum GroupMessageQuoteFormatter {
    private static let prefix = "----\n"
    private static let suffix = "\n----"

    static func quotedBlock(for text: String) -> String {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return ""
        }
        return "\(prefix)\(trimmed)\(suffix)\n"
    }

    static func appendQuote(_ quoteText: String, to existingInput: String) -> String {
        let block = quotedBlock(for: quoteText)
        guard !block.isEmpty else {
            return existingInput
        }

        if existingInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return block
        }
        return existingInput + "\n" + block
    }
}

enum MessageSearchHighlighter {
    /// KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 2): Unicode's White_Space, which a query loses at its ends.
    static let whiteSpace: Set<UInt32> = [
        0x0009, 0x000A, 0x000B, 0x000C, 0x000D, 0x0020, 0x0085, 0x00A0, 0x1680, 0x2000, 0x2001, 0x2002, 0x2003,
        0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000
    ]

    /// Section 2, rule 1: what was typed without the white space at its ends; nil when nothing is left of it.
    static func query(of typed: String) -> String? {
        var scalars = Array(typed.unicodeScalars)
        while let first = scalars.first, whiteSpace.contains(first.value) {
            scalars.removeFirst()
        }
        while let last = scalars.last, whiteSpace.contains(last.value) {
            scalars.removeLast()
        }
        guard !scalars.isEmpty else {
            return nil
        }
        var view = String.UnicodeScalarView()
        view.append(contentsOf: scalars)
        return String(view)
    }

    /// Sections 2 and 5: the places of the query in the words, both folded (ChatSearchFolding), each after the one
    /// before, in UTF-16 code units of the words; nil when the query looks for nothing. Code units alike, no
    /// normalization: an e and its accent apart are not an é.
    static func places(of typed: String, in words: String) -> [NSRange]? {
        guard let query = query(of: typed) else {
            return nil
        }
        let needle = ChatSearchFolding.fold(query)
        let haystack = ChatSearchFolding.fold(words) as NSString
        var found: [NSRange] = []
        var at = 0
        while at < haystack.length {
            let rest = NSRange(location: at, length: haystack.length - at)
            let place = haystack.range(of: needle, options: [.literal], range: rest)
            if place.location == NSNotFound {
                break
            }
            found.append(place)
            at = place.location + place.length
        }
        return found
    }

    static func highlightedText(_ text: String, query: String, textColor: UIColor) -> NSAttributedString {
        let attributed = NSMutableAttributedString(
                string: text,
                attributes: [.foregroundColor: textColor])
        for place in places(of: query, in: text) ?? [] {
            attributed.addAttribute(.backgroundColor, value: UIColor.systemYellow.withAlphaComponent(0.45),
                                    range: place)
        }
        return attributed
    }

    /// KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 2): what a message is searched by: a text by its words, a
    /// file by its name; nil for a line of the service, which is never found, and for anything else.
    static func searchedWords(of message: OCTMessageAbstract) -> String? {
        if message.isInvalidated || message.groupSystemMessage {
            return nil
        }
        if let text = message.messageText?.text {
            return text
        }
        return message.messageFile?.fileName
    }

    static func messageMatches(_ message: OCTMessageAbstract, query: String) -> Bool {
        guard self.query(of: query) != nil else {
            return true
        }
        guard let words = searchedWords(of: message) else {
            return false
        }
        return !(places(of: query, in: words) ?? []).isEmpty
    }
}
