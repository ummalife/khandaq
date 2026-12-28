// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import UniformTypeIdentifiers

/// Telegram-style reply metadata embedded in plain message text (cross-platform with Android).
enum MessageReplyHelper {
    static let headerPrefix = "[KQ|"
    static let headerSuffix = "]"
    static let footer = "[KQ/end]"
    private static let legacyPrefix = "----\n"
    private static let legacySuffix = "\n----"

    struct ReplyMeta: Codable {
        var localMessageId: Int64 = 0
        var senderPubkeyTail: String = ""
        var sortTimestampMs: Int64 = 0
        var senderName: String = ""
        var previewText: String = ""
        var legacyQuote = false
        /// KHANDAQ (0.2.56): how the bar above the field names the author when the header names them
        /// otherwise: "You" over a reply to your own message, whose header names you as the others know
        /// you. It never goes on the wire. KHANDAQ (wave 1, 30.11.2026, inbox #89): a reply shown in the feed has it
        /// too when it quotes a message of yours, one that arrived as well (namingYou).
        var localSenderName: String?
        /// KHANDAQ (inbox #10, 27.11): the message this reply quotes was deleted on this device, so the quote says
        /// so instead of its words. It goes neither on the wire nor into a kept draft (CodingKeys); set where the
        /// reply is shown (ChatDeletedReplyTargets).
        var targetDeleted = false
        /// KHANDAQ (owner, 01.12.2026, bubbles): the key of the quoted author as this device knows them, for the tone of
        /// their name over the quote; nil when the tail of the header names nobody here. Not on the wire either
        /// (namedLocally).
        var knownAuthorKey: String?
        /// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): the file of the circle the reply quotes, here on this
        /// device, for its first picture in the quote; nil for any other quote. Not on the wire (VideoMessageQuote).
        var circlePath: String?
        /// KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): what the quote says in place of `previewText`: the
        /// words now of the message it quotes, edited since, or the label of a picture whose caption was saved empty;
        /// nil for the words it carries. Not on the wire either; set where the reply is shown (namedHere).
        var wordsNow: String?
        /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): the topic of the message of a group the reply
        /// answers, 16 small hex digits; nil for one of General, of no group, or a quote of words alone. A text with
        /// the reply goes into that topic, from the feed too (ForumTopicPlace.sendsInto). Never on the wire; kept with
        /// a reply begun, so that its draft keeps the topic too, and a reply kept before this version names none.
        var quotedTopic: String?

        /// The words the quote shows: those of the message now, or those it carries.
        var shownWords: String {
            return wordsNow ?? previewText
        }

        private enum CodingKeys: String, CodingKey {
            case localMessageId, senderPubkeyTail, sortTimestampMs, senderName, previewText, legacyQuote, localSenderName
            case quotedTopic
        }
    }

    /// KHANDAQ (inbox #10, 27.11): a message deleted on this device as a reply names it: by the local id a reply
    /// written here carries (stableLocalId of its uniqueIdentifier) and by its date in milliseconds.
    struct ReplyTargetMark: Equatable {
        let localId: Int64
        let dateMs: Int64
    }

    /// How far apart two devices may date one message: the slack scrollToReplyTarget allows.
    static let replyTargetWindowMs: Int64 = 5000

    struct ParsedMessage {
        var reply: ReplyMeta?
        var bodyText: String = ""
    }

    /// KHANDAQ (28.11.2026): a message of yours as its editor takes it (groups-2811 SPEC, item 1): the Khandaq markup
    /// in front of its words, which an edit keeps byte for byte, and the words, as `parse` reads them. The text an edit
    /// saves is `markup` followed by the new words.
    struct EditableParts: Equatable {
        var markup: String
        var body: String
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 4 and 5): a text of a topic is read as the text after
    /// its block: a block with nothing after it says so, as markup this build cannot read does (readableBody).
    static func parse(_ rawText: String?) -> ParsedMessage {
        if let rawText = rawText, let topic = topicBlock(of: rawText) {
            guard !topic.rest.isEmpty else {
                return ParsedMessage(reply: nil, bodyText: String(localized: "air_message_unknown_format"))
            }
            return parseAfterBlock(topic.rest)
        }
        return parseAfterBlock(rawText)
    }

    /// KHANDAQ (GRP-16, rule 4): the block of a topic that opens `rawText`, with the one line feed after it, and the
    /// text after them, as OCTForumTopicRules reads them; nil for a text that opens with no block that reads.
    private static func topicBlock(of rawText: String) -> (block: String, rest: String)? {
        guard rawText.hasPrefix(kOCTForumTopicBlockPrefix) else {
            return nil
        }
        let read = OCTForumTopicRules.readBlock(rawText)
        guard read.topic != nil else {
            return nil
        }
        let rest = read.rest
        let block = rawText.unicodeScalars.dropLast(rest.unicodeScalars.count)
        return (String(String.UnicodeScalarView(block)), rest)
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.11): a text as `parse` reads it once the block of its topic is
    /// gone: the head of a reply, a legacy quote, else its readable body. A whole text is read here as every build before
    /// topics reads it (tools/topics/topic_vectors.json, oldView).
    static func parseAfterBlock(_ rawText: String?) -> ParsedMessage {
        var parsed = ParsedMessage()
        guard let rawText = rawText, !rawText.isEmpty else {
            return parsed
        }

        if rawText.hasPrefix(headerPrefix),
           let headerEnd = rawText.range(of: headerSuffix) {
            let headerBody = String(rawText[rawText.index(rawText.startIndex, offsetBy: headerPrefix.count)..<headerEnd.lowerBound])
            if var meta = parseHeader(headerBody) {
                let previewStart = headerEnd.upperBound

                if let footerRange = rawText.range(of: footer), headerEnd.upperBound <= footerRange.lowerBound {
                    // Normal form: preview lives between the header and the [KQ/end] footer; body follows it.
                    if previewStart < footerRange.lowerBound {
                        meta.previewText = String(rawText[previewStart..<footerRange.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
                    }
                    parsed.reply = meta
                    let bodyStart = footerRange.upperBound
                    parsed.bodyText = bodyStart < rawText.endIndex
                        ? trimLeading(String(rawText[bodyStart...]))
                        : ""
                }
                else {
                    // KHANDAQ (#146): the [KQ/end] footer is missing (a peer build that omits it, or a
                    // truncated/split message). parseHeader already validated the int64 localId + timestamp,
                    // so this IS a reply — don't leak the raw "[KQ|…]" marker as the message body. Take the
                    // first line after the header as the quoted preview and the rest as the actual body.
                    let after = String(rawText[previewStart...]).drop(while: { $0 == "\n" || $0 == "\r" })
                    if let nl = after.firstIndex(where: { $0 == "\n" || $0 == "\r" }) {
                        meta.previewText = String(after[..<nl]).trimmingCharacters(in: .whitespacesAndNewlines)
                        parsed.bodyText = trimLeading(String(after[after.index(after: nl)...]))
                    }
                    else {
                        meta.previewText = String(after).trimmingCharacters(in: .whitespacesAndNewlines)
                        parsed.bodyText = ""
                    }
                    parsed.reply = meta
                }
                return parsed
            }
        }

        if rawText.hasPrefix(legacyPrefix),
           let endRange = rawText.range(of: legacySuffix) {
            var meta = ReplyMeta()
            meta.legacyQuote = true
            meta.previewText = String(rawText[legacyPrefix.endIndex..<endRange.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
            parsed.reply = meta
            var bodyStart = endRange.upperBound
            while bodyStart < rawText.endIndex, rawText[bodyStart].isWhitespace {
                bodyStart = rawText.index(after: bodyStart)
            }
            parsed.bodyText = bodyStart < rawText.endIndex ? String(rawText[bodyStart...]) : ""
            return parsed
        }

        parsed.bodyText = readableBody(rawText)
        return parsed
    }

    /// KHANDAQ (28.11.2026): `rawText` split for its editor, by the forms `parse` reads: a reply's header with its quote,
    /// the footer and the white space after it (or, without the footer, the header and the line of its quote), the
    /// frame of a legacy quote, or markup this build cannot read (readableBody) are markup; a text without any is all
    /// body. A mention block after them is the group's to take (GroupMentionHelper.editableParts).
    static func editableParts(_ rawText: String) -> EditableParts {
        // KHANDAQ (GRP-16, rule 2): every edit carries the block of its topic again, as markup before the rest.
        if let topic = topicBlock(of: rawText) {
            let rest = editableParts(topic.rest)
            return EditableParts(markup: topic.block + rest.markup, body: rest.body)
        }
        let parts = rawEditableParts(rawText)
        return parts.markup.isEmpty ? parts : EditableParts(markup: parts.markup, body: editableWords(parts.body))
    }

    /// KHANDAQ (review of PR #283): `rawText` split as editableParts splits it, the words left as they stand in it: a
    /// group takes the block of the members a message mentions off these, byte for byte (GroupMentionHelper).
    static func rawEditableParts(_ rawText: String) -> EditableParts {
        if let topic = topicBlock(of: rawText) {
            let rest = rawEditableParts(topic.rest)
            return EditableParts(markup: topic.block + rest.markup, body: rest.body)
        }
        if rawText.hasPrefix(headerPrefix),
           let headerEnd = rawText.range(of: headerSuffix),
           parseHeader(String(rawText[rawText.index(rawText.startIndex, offsetBy: headerPrefix.count)..<headerEnd.lowerBound])) != nil {
            if let footerRange = rawText.range(of: footer), headerEnd.upperBound <= footerRange.lowerBound {
                return editableParts(rawText, bodyFrom: footerRange.upperBound)
            }
            // #146: without the footer the first line after the header is the quote.
            let after = rawText[headerEnd.upperBound...]
            let previewStart = after.firstIndex { $0 != "\n" && $0 != "\r" } ?? rawText.endIndex
            if let lineEnd = rawText[previewStart...].firstIndex(where: { $0 == "\n" || $0 == "\r" }) {
                return editableParts(rawText, bodyFrom: rawText.index(after: lineEnd))
            }
            // Nothing after the quote: new words go on a line of their own under it.
            return EditableParts(markup: rawText + "\n", body: "")
        }

        if rawText.hasPrefix(legacyPrefix), let endRange = rawText.range(of: legacySuffix) {
            return editableParts(rawText, bodyFrom: endRange.upperBound)
        }

        if rawText.hasPrefix(headerPrefix),
           !rawText.hasPrefix(GroupMentionHelper.mentionBlockPrefix),
           !rawText.hasPrefix("[KQ|m]") {
            if let footerRange = rawText.range(of: footer) {
                return editableParts(rawText, bodyFrom: footerRange.upperBound)
            }
            if let headerEnd = rawText.range(of: headerSuffix) {
                return editableParts(rawText, bodyFrom: headerEnd.upperBound)
            }
            return EditableParts(markup: rawText, body: "")
        }

        return EditableParts(markup: "", body: rawText)
    }

    /// The markup runs to `index` and on over the white space and control characters that `parse` leaves out of the
    /// body there (trimLeading); the body is the rest of the text, as it stands.
    private static func editableParts(_ rawText: String, bodyFrom index: String.Index) -> EditableParts {
        let rest = rawText[index...]
        let wordsStart = rest.firstIndex { character in
            !character.unicodeScalars.allSatisfy { isControl($0) || CharacterSet.whitespacesAndNewlines.contains($0) }
        } ?? rawText.endIndex
        return EditableParts(markup: String(rawText[..<wordsStart]), body: String(rawText[wordsStart...]))
    }

    /// KHANDAQ (review of PR #283): the words after a message's markup as its editor shows them, as `parse` reads a body:
    /// the control characters out and the white space around them trimmed (trimLeading). The words come from the text
    /// as it stands, so the ones the edit does not touch go back as they were sent.
    static func editableWords(_ rawWords: String) -> String {
        return trimLeading(rawWords)
    }

    /// Khandaq markup this build cannot read (a newer reply form, a block another client added) is not
    /// shown as a service string (redesign stage 3, item 10). A message shaped like a reply keeps its
    /// body; one that is nothing but such markup says so in words. Mention blocks pass untouched: the
    /// group parser reads them after this.
    static func readableBody(_ rawText: String) -> String {
        guard let body = textAfterUnknownMarkup(rawText) else {
            return rawText
        }
        return body.isEmpty ? String(localized: "air_message_unknown_format") : body
    }

    /// KHANDAQ (GRP-16, docs/CHAT-SEARCH.md section 2 rule 2): the words after markup this build cannot read, as
    /// readableBody takes them: after the [KQ/end] footer when there is one, else after the first "]"; "" when nothing
    /// follows the markup; nil for a text that opens with no such markup. Android's
    /// MessageReplyHelper.textAfterUnknownMarkup.
    static func textAfterUnknownMarkup(_ rawText: String) -> String? {
        guard rawText.hasPrefix(headerPrefix),
              !rawText.hasPrefix(GroupMentionHelper.mentionBlockPrefix),
              !rawText.hasPrefix("[KQ|m]") else {
            return nil
        }
        let rest: String
        if let footerRange = rawText.range(of: footer) {
            rest = String(rawText[footerRange.upperBound...])
        }
        else if let headerEnd = rawText.range(of: headerSuffix) {
            rest = String(rawText[headerEnd.upperBound...])
        }
        else {
            rest = ""
        }
        return trimLeading(rest)
    }

    static func encode(_ meta: ReplyMeta?, bodyText: String?) -> String {
        guard let meta = meta else {
            return bodyText ?? ""
        }

        // KHANDAQ (task 27): the quoted words travel without the removed emoji.
        let preview = truncatePreview(EmojiRules.typed(meta.previewText))
        let safeName = sanitizeField(meta.senderName)
        let tail = meta.senderPubkeyTail.uppercased()
        let header = "\(headerPrefix)\(meta.localMessageId)|\(tail)|\(meta.sortTimestampMs)|\(safeName)\(headerSuffix)\n\(preview)\n\(footer)\n"
        return header + (bodyText ?? "")
    }

    /// KHANDAQ (#161): drop control characters (most importantly U+0000). Messages received by
    /// older builds carry a trailing NUL; if it leaks into reply markup, the peer's receive path
    /// truncates the whole message at that NUL and the reply body arrives empty. `keepNewlines`
    /// preserves line breaks (and tabs) for message bodies.
    /// KHANDAQ (review of PR #283): the control characters of Unicode category Cc only, as Android's
    /// Character.isISOControl. CharacterSet.controlCharacters also holds Cf, the joiners of an emoji (ZWJ), the ZWNJ
    /// of a Persian word, the marks of direction and the tags of a flag: a reply showed a family emoji as its people
    /// one by one and Persian words run together, and an edit of one letter sent them so to every client. #161 needed
    /// only the NUL out.
    static func stripControlChars(_ text: String, keepNewlines: Bool = false) -> String {
        String(text.unicodeScalars.filter {
            !isControl($0) || (keepNewlines && ($0 == "\n" || $0 == "\r" || $0 == "\t"))
        }.map(Character.init))
    }

    /// A control character of Unicode category Cc: U+0000 to U+001F and U+007F to U+009F.
    private static func isControl(_ scalar: Unicode.Scalar) -> Bool {
        return scalar.properties.generalCategory == .control
    }

    /// One line: a line break becomes a space, as on Android. The control characters went first and took the
    /// breaks with them, so the words on each side of a break ran together ("on\nfor" read "onfor"), in the
    /// quote on screen and in the preview `encode` sends (QA live 0.2.61).
    static func previewForDisplay(_ text: String?, maxLen: Int) -> String {
        let single = stripControlChars(text ?? "", keepNewlines: true)
            .replacingOccurrences(of: "\n", with: " ")
            .replacingOccurrences(of: "\r", with: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard single.count > maxLen, maxLen > 1 else {
            return single
        }
        return String(single.prefix(maxLen - 1)).trimmingCharacters(in: .whitespacesAndNewlines) + "…"
    }

    /// KHANDAQ (owner, 28.11): the quoted words as the screen shows them (the quote over a reply, the bar over the
    /// field, VoiceOver): a quoted place is named with its coordinates (LocationMessage.caption), not its wire text
    /// "khandaq-location:…". Only the screen: the header that travels keeps the wire text (encode), so each reader
    /// names the place in its own language.
    /// KHANDAQ (wave 1, 30.11.2026, spec C): the name of a voice message is shown as one (isQuotedVoiceFileName).
    /// KHANDAQ (task 27): the words as drawn, without the emoji the rules hide.
    static func quoteForDisplay(_ text: String?, maxLen: Int) -> String {
        if let text = text, isQuotedVoiceFileName(text) {
            return String(localized: "voice_message_label")
        }
        let shown = previewForDisplay(text.map(EmojiShown.line), maxLen: maxLen)
        guard let place = LocationMessage.parse(shown) else {
            return shown
        }
        return LocationMessage.caption(latitude: place.latitude, longitude: place.longitude)
    }

    /// What VoiceOver says of the quote over a reply: "In reply to Amina, the quoted words", as the quote
    /// shows them (ChatReplyQuoteView). Nil when the entry shows no quote. The entry is read as one element,
    /// so without this a reply was read as a message of its own (QA live 0.2.61).
    static func spokenQuote(_ meta: ReplyMeta?, join: SpokenJoin = .current) -> String? {
        guard let meta = meta else {
            return nil
        }
        // KHANDAQ (B1): the words of the message now, as the quote shows them.
        let preview = quoteForDisplay(meta.shownWords, maxLen: 160)
        guard !preview.isEmpty else {
            return nil
        }
        // KHANDAQ (UX-1, CNT-09): a name isolated in our words, as the bar above the field has it; our own word for an
        // author not known is ours and stands as it is.
        let name = meta.senderName.isEmpty
            ? String(localized: "chat_reply_unknown_sender")
            : NameDisplay.isolate(meta.senderName)
        // KHANDAQ (inbox #10, 27.11): as the quote shows it, of a message deleted here.
        let quoted = meta.targetDeleted ? String(localized: "chat_reply_deleted") : preview
        // KHANDAQ (wave 1, 30.11.2026, inbox #89): a quote of a message of yours is said as the bar above the field
        // says it, "In reply to yourself" ("In reply to" + "You" puts "You" in the wrong case in Russian, 0.2.59).
        if meta.localSenderName != nil {
            return String(localized: "chat_reply_header_self") + join.parts + quoted
        }
        return String(localized: "chat_reply_header", name) + join.parts + quoted
    }

    /// KHANDAQ (wave 1, 30.11.2026, inbox #89): a reply that quotes a message of ours names us "You" where it is shown,
    /// as Telegram does; the quote named us by the name its header carries, the name the others know us by
    /// (ChatReplyController.replyMeta), and a reply to our own voice message showed our profile name. Ours is a quote
    /// whose header has the tail of our key in the chat (`ownTail`: our key with a person, our key in a group), whether
    /// we answered or someone answered us. The header itself is not changed.
    /// KHANDAQ (01.12.2026, review of #467): and of a message that is ours for certain (`quotesOurs`; the screens ask
    /// ReplyHeads.quotedAuthor, namedHere). The tail alone is not: a reply to a relayed row nobody
    /// confirmed carries the tail of the author the row claims, who read "You" over words they never wrote.
    static func namingYou(_ meta: ReplyMeta?, ownTail: String, quotesOurs: (ReplyMeta) -> Bool) -> ReplyMeta? {
        guard var meta = meta, isOwnTail(meta.senderPubkeyTail, ownTail), quotesOurs(meta) else {
            return meta
        }
        meta.localSenderName = String(localized: "chat_reply_self_name")
        return meta
    }

    /// KHANDAQ (01.12.2026, review of #467): the author over a quote as this device shows them. KHANDAQ (02.12.2026,
    /// inbox #115): by the rule of every client (ReplyHeads.quotedAuthor): "You" over a message of ours for certain; the
    /// person whose key the head carries as this device names them, by the label of the key when they have no name or
    /// one that looks like the word for us; "Author not confirmed" for a head that names nobody and quotes no confirmed
    /// author here; else the name that came, and "Unknown" without one or with a word an older version wrote for nobody.
    /// `ourReply`: the reply is ours. The head that goes on the wire is not changed. KHANDAQ (B1): the words it shows
    /// now as well (wordsNow).
    static func namedHere(_ meta: ReplyMeta?, in chat: ReplyHeads.Chat, ourReply: Bool) -> ReplyMeta? {
        guard var meta = meta else {
            return nil
        }
        meta.localSenderName = nil
        meta.knownAuthorKey = nil
        switch ReplyHeads.quotedAuthor(meta, in: chat, ourReply: ourReply) {
            case .you:
                meta.localSenderName = String(localized: "chat_reply_self_name")
            case let .person(key, name):
                meta.senderName = name ?? chat.label(key)
                // KHANDAQ (owner, 01.12.2026, bubbles): their name over the quote is in their tone
                // (ChatReplyQuoteView.tone).
                meta.knownAuthorKey = key
            case .header(let name):
                meta.senderName = name
            case .unconfirmed:
                meta.senderName = String(localized: "air_group_author_unconfirmed")
            case .unknown:
                // The quote and VoiceOver say "Unknown" (ChatReplyQuoteView, spokenQuote).
                meta.senderName = ""
        }
        // KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): and what it says now: the words of the message it
        // quotes, edited since, or the label of a picture whose caption was saved empty. One of a message deleted here
        // says so (marked before this).
        meta.wordsNow = nil
        if !meta.targetDeleted {
            switch ReplyHeads.words(of: meta, in: chat) {
                case .carried:
                    break
                case let .now(words), let .pictureName(words):
                    meta.wordsNow = words
            }
        }
        return meta
    }

    private static func isOwnTail(_ tail: String, _ ownTail: String) -> Bool {
        return !ownTail.isEmpty && tail.caseInsensitiveCompare(ownTail) == .orderedSame
    }

    /// KHANDAQ (inbox #10, 27.11): a message's date in milliseconds as a reply carries it (Int64(dateInterval * 1000)),
    /// nil for one that is no time at all.
    static func replyDateMs(_ dateInterval: TimeInterval) -> Int64? {
        let ms = dateInterval * 1000
        guard ms.isFinite, ms >= 1, ms < 9.0e18 else {
            return nil
        }
        return Int64(ms)
    }

    /// KHANDAQ (inbox #10, 27.11): the marks objcTox keeps of a chat's deleted messages
    /// (OCTSubmanagerChats.deletedReplyTargets), "<date in ms> <uniqueIdentifier>" lines; one it cannot read is left out.
    static func replyTargetMarks(fromLines lines: [String]) -> [ReplyTargetMark] {
        return lines.compactMap { line in
            let field = line.split(separator: " ", maxSplits: 1)
            guard field.count == 2, let dateMs = Int64(field[0]), dateMs > 0 else {
                return nil
            }
            let uniqueIdentifier = field[1].trimmingCharacters(in: .whitespaces)
            guard !uniqueIdentifier.isEmpty else {
                return nil
            }
            return ReplyTargetMark(localId: stableLocalId(uniqueIdentifier), dateMs: dateMs)
        }
    }

    /// KHANDAQ (inbox #10, 27.11): whether the message a reply quotes was deleted on this device. The header names it
    /// by a local id, ours only when the reply was written here, and by its date, which the devices of a chat set a
    /// little apart. So the quote is of a deleted message when a deletion here bears the reply's id, or lies nearer the
    /// date than every message still here; a message still here that bears the id is the one quoted. The reply's own
    /// row is no candidate, nor a row a deletion is taking away right now. With the live messages unknown (nil), only
    /// the id tells. The same rule as Android's ReplyTargetTombstones.isDeleted.
    static func isTargetDeleted(_ meta: ReplyMeta,
                                deleted: [ReplyTargetMark],
                                replyLocalId: Int64,
                                live: (Int64) -> [ReplyTargetMark]?) -> Bool {
        guard !meta.legacyQuote, meta.sortTimestampMs > 0, !deleted.isEmpty else {
            return false
        }
        let date = meta.sortTimestampMs
        let ours = meta.localMessageId > 0
        var deletedIds = Set<Int64>()
        var byId = false
        var nearestDeleted = Int64.max
        for mark in deleted where mark.dateMs > 0 {
            deletedIds.insert(mark.localId)
            let apart = abs(mark.dateMs - date)
            guard apart <= replyTargetWindowMs else {
                continue
            }
            byId = byId || (ours && mark.localId == meta.localMessageId)
            nearestDeleted = min(nearestDeleted, apart)
        }
        guard nearestDeleted != Int64.max else {
            return false
        }
        guard let rows = live(date) else {
            return byId
        }
        var nearestLive = Int64.max
        for row in rows where row.dateMs > 0 && row.localId != replyLocalId && !deletedIds.contains(row.localId) {
            let apart = abs(row.dateMs - date)
            guard apart <= replyTargetWindowMs else {
                continue
            }
            if ours && row.localId == meta.localMessageId {
                return false
            }
            nearestLive = min(nearestLive, apart)
        }
        return byId || nearestDeleted < nearestLive
    }

    static func pubkeyTail(_ pubkey: String?) -> String {
        guard let pubkey = pubkey, pubkey.count >= 8 else {
            return pubkey?.uppercased() ?? ""
        }
        return String(pubkey.suffix(8)).uppercased()
    }

    /// KHANDAQ (PWR-01 step 4, inbox #87): whether a text is a reply to a message written with `pubkey` (our key in a
    /// group): its head names the author by the last 8 characters of the key. A legacy quote names nobody, nor a head
    /// whose name is a word an older version wrote for nobody (Android MessageReplyHelper.repliesTo).
    static func repliesTo(_ rawText: String?, pubkey: String?) -> Bool {
        guard let pubkey = pubkey, let reply = parse(rawText).reply, !reply.legacyQuote,
              !ReplyHeads.isUnknownWord(reply.senderName) else {
            return false
        }
        let tail = reply.senderPubkeyTail.trimmingCharacters(in: .whitespaces)
        let ours = pubkeyTail(pubkey.trimmingCharacters(in: .whitespaces))
        return !tail.isEmpty && tail.caseInsensitiveCompare(ours) == .orderedSame
    }

    static func stableLocalId(_ uniqueIdentifier: String) -> Int64 {
        var hash: UInt64 = 5381
        for byte in uniqueIdentifier.utf8 {
            hash = ((hash << 5) &+ hash) &+ UInt64(byte)
        }
        return Int64(bitPattern: hash & 0x7FFFFFFFFFFFFFFF)
    }

    static func previewText(for message: OCTMessageAbstract) -> String? {
        if let text = message.messageText?.text, !text.isEmpty {
            let body = GroupMentionHelper.parse(text).bodyText.trimmingCharacters(in: .whitespacesAndNewlines)
            return body.isEmpty ? text.trimmingCharacters(in: .whitespacesAndNewlines) : body
        }
        // KHANDAQ (wave 1, 30.11.2026): a file is quoted by its kind, as Android quotes it (owner: a reply to a voice
        // message said "voice_E4954286.file.m4a", Telegram says "Voice message").
        if let file = message.messageFile {
            // KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a circle is quoted as one, in the words that travel
            // (docs/APP-LANGUAGES.md decision 5, as replyPreviewLabel).
            if VideoMessage.circleMs(of: message) != nil {
                return AppStrings.string("video_message_label", language: AppStrings.wireLanguage(AppLanguage.current))
            }
            return replyPreviewLabel(fileName: file.fileName, filePath: file.filePath(),
                                     uti: ChatFileMediaLoader.inferredUTI(for: file))
        }
        return nil
    }

    /// KHANDAQ (wave 1, 30.11.2026, spec C): what the quote of a reply to a file says, put in the reply's header by the
    /// one who answers, the words of Android (ChatMediaHelper.messageMediaDisplayLabel): a voice message, a photo, a
    /// video or an audio file by its kind, another file by its name. The header travels, so the quote reads the same on
    /// every client, in the language of the one who answered. KHANDAQ (task 25, docs/APP-LANGUAGES.md decision 5): in
    /// English from a device in a language other than those every client reads (AppStrings.wireLanguages); each reader
    /// shows the kind in its own words. KHANDAQ (10.12.2026, PARITY MSG-02): a file without a name is "File", as Android
    /// (HelperFiletransfer.outgoingFileDisplayLabel) and `labelsOnTheWire` of tools/replies quote it; it had no quote,
    /// so no reply was offered to it.
    static func replyPreviewLabel(fileName: String?, filePath: String?, uti: String?,
                                  language: String = AppLanguage.current) -> String {
        let words = AppStrings.wireLanguage(language)
        if VoiceMessageHelper.isVoiceMessage(fileName: fileName, filePath: filePath) {
            return AppStrings.string("voice_message_label", language: words)
        }
        let type = uti.flatMap { UTType($0) }
            ?? fileName.flatMap { name -> UTType? in
                let ext = (name as NSString).pathExtension
                return ext.isEmpty ? nil : UTType(filenameExtension: ext)
            }
        if let type = type {
            // KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): a photo as the log draws one, so never an SVG, a file.
            if ChatFileMediaLoader.isDrawnImage(uti: type.identifier, fileName: fileName) {
                return AppStrings.string("media_label_photo", language: words)
            }
            if type.conforms(to: .movie) || type.conforms(to: .video) {
                return AppStrings.string("media_label_video", language: words)
            }
            if type.conforms(to: .audio) {
                return AppStrings.string("media_label_audio", language: words)
            }
        }
        guard let fileName = fileName?.trimmingCharacters(in: .whitespacesAndNewlines), !fileName.isEmpty else {
            return AppStrings.string("media_label_file", language: words)
        }
        return fileName
    }

    /// KHANDAQ (wave 1, 30.11.2026, spec C): a quote that is the name of a voice message alone, as the clients before
    /// this one put it in the header ("voice_E4954286.file.m4a": one word that is a voice note's name by the one rule
    /// of every client, OCTPushPreview.isVoiceNoteName), is shown as a voice message.
    static func isQuotedVoiceFileName(_ text: String) -> Bool {
        let word = text.trimmingCharacters(in: .whitespacesAndNewlines)
        return word.rangeOfCharacter(from: .whitespacesAndNewlines) == nil && OCTPushPreview.isVoiceNoteName(word)
    }

    /// KHANDAQ (#38): the user-visible body of a message for copy/forward — reply-quote markup
    /// (`[KQ|…]…[KQ/end]`) AND mention markup (`[KQ|m|…][KQ/m]`) stripped. Mirrors what the bubble
    /// renders, so copying never leaks the raw wire markup. Falls back to the file name for media.
    static func plainBody(for message: OCTMessageAbstract) -> String? {
        if let text = message.messageText?.text, !text.isEmpty {
            return plainBody(ofText: text)
        }
        if let fileName = message.messageFile?.fileName, !fileName.isEmpty {
            return fileName
        }
        return nil
    }

    /// KHANDAQ (task 50, MSG-44): plainBody of the words of a text, as a message of them gives it: those of a whole
    /// of a group at its first part (GroupWholeShown.plainBody).
    static func plainBody(ofText text: String) -> String {
        let afterReply = parse(text).bodyText
        let body = GroupMentionHelper.parse(afterReply).bodyText.trimmingCharacters(in: .whitespacesAndNewlines)
        return body.isEmpty ? afterReply.trimmingCharacters(in: .whitespacesAndNewlines) : body
    }

    /// The mark that opens a forward header inside the message text. It travels on the wire and the
    /// other clients look for it, so it stays exactly this; only the words after it come from the
    /// strings, which carry no arrow (redesign stage 3).
    static let forwardMark = "\u{21AA} "

    /// KHANDAQ (#iOS forward): one forwarded line over the words of a forwarded text, at display time. KHANDAQ
    /// (02.12.2026, inbox #113): read by the rule of every client (ForwardHeaders): at most three header lines, in any of
    /// the languages and as Android writes them, the outer one names whom it said; a header no words follow is words.
    /// For a chat that does not know the author of the text; a conversation names them (ForwardHeaders.shown). A line
    /// that names somebody in words says what it says, whoever's text it is (tools/forwards): it no longer names nobody
    /// over a text of an author nobody confirmed (inbox #65).
    static func normalizeForwardedHeader(_ text: String) -> String {
        guard ForwardHeaders.parse(text) != nil else {
            return text
        }
        return ForwardHeaders.shown(text, inSavedMessages: false, outgoing: false, authorName: nil, authorLabel: "")
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): the line of a forwarded message and its words apart, of a text as
    /// normalizeForwardedHeader gives it: the line stands in a row of its own in the bubble, without the mark that opens
    /// it on the wire. `line` is nil for a message that was not forwarded.
    static func forwardedParts(_ text: String) -> (line: String?, body: String) {
        guard text.hasPrefix(forwardMark) else {
            return (nil, text)
        }
        let end = text.firstIndex(of: "\n") ?? text.endIndex
        let line = text[..<end].dropFirst(forwardMark.count).trimmingCharacters(in: .whitespaces)
        let body = end == text.endIndex ? "" : String(text[text.index(after: end)...])
        guard !line.isEmpty, !body.isEmpty else {
            return (nil, text)
        }
        return (line, body)
    }

    private static func parseHeader(_ headerBody: String) -> ReplyMeta? {
        let parts = headerBody.split(separator: "|", maxSplits: 3, omittingEmptySubsequences: false)
        guard parts.count >= 4,
              let localId = Int64(parts[0].trimmingCharacters(in: .whitespaces)),
              let sortTs = Int64(parts[2].trimmingCharacters(in: .whitespaces)) else {
            return nil
        }
        var meta = ReplyMeta()
        meta.localMessageId = localId
        meta.senderPubkeyTail = String(parts[1]).trimmingCharacters(in: .whitespaces)
        meta.sortTimestampMs = sortTs
        // KHANDAQ (names, docs/NAMES.md §9): the replier wrote this name; it is shown only for an author this device
        // has no name of (namedLocally), and cleaned (§5).
        meta.senderName = NameDisplay.clean(String(parts[3]).trimmingCharacters(in: .whitespaces))
        return meta
    }

    /// KHANDAQ (names, docs/NAMES.md §9): the author over a quote as this device names them: the local name of the key
    /// tail the header carries (`names`), else the header's own name, cleaned when it was parsed.
    static func namedLocally(_ meta: ReplyMeta?, by names: ReplyAuthorNames) -> ReplyMeta? {
        guard var meta = meta, let name = names.name(ofTail: meta.senderPubkeyTail) else {
            return meta
        }
        meta.senderName = name
        meta.knownAuthorKey = names.key(ofTail: meta.senderPubkeyTail)
        return meta
    }

    private static func truncatePreview(_ text: String) -> String {
        previewForDisplay(text, maxLen: 200)
    }

    /// KHANDAQ (0.2.56): a "]" ends the header on every reader, so a name with one is cut there and the rest
    /// spills into the quote; Android takes it out of the name too.
    private static func sanitizeField(_ value: String) -> String {
        stripControlChars(value)
            .replacingOccurrences(of: "]", with: " ")
            .replacingOccurrences(of: "|", with: " ")
            .replacingOccurrences(of: "\n", with: " ")
            .replacingOccurrences(of: "\r", with: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func trimLeading(_ value: String) -> String {
        stripControlChars(value, keepNewlines: true).trimmingCharacters(in: .whitespacesAndNewlines)
    }
}
