// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (28.11.2026, the tap on a quote): the message of the chat on screen that the quote over a reply names, by the
/// rules of Android's ReplyTargetMatcher (#288), so that every client finds the same message for the same quote. A
/// reply's header (MessageReplyHelper) names it by the replier's row id, the key tail of its author, its time and its
/// words. Only the replier's phone knows that row id, so every other device finds the message by the rest:
/// - its time: when it was sent or when it arrived here, whichever is nearer. A message that came late (offline,
///   history sync) is dated by its arrival on one device and by its sending on another;
/// - its author: in a chat with one person the person for what came in and us for what we sent, in a group the member
///   by their key in that group and us by ours. The tail used to be compared with the friend who wrote a row, so a
///   reply naming our own message, or a member of a group, named no message;
/// - its words, which the quote carries (cut with an ellipsis past 200 characters on every client): the same words
///   still name the message when two devices date it further apart than `sameTimeMs`.
/// The words outrank the author, and the author outranks a message of someone else at the same time; among equals the
/// nearest time wins.
enum ReplyTargetMatcher {
    /// How far apart two devices may date one message (the slack of the marks of deleted messages too).
    static let sameTimeMs = MessageReplyHelper.replyTargetWindowMs
    /// How far from the quoted time a message that says the quoted words may be dated and still be the one quoted.
    static let sameWordsMs: Int64 = 14 * 24 * 60 * 60 * 1000
    /// The clients cut a quote at 199 characters and add an ellipsis (the desktop: fewer when 600 bytes come first,
    /// never under about 150). A shorter quote that ends with one is the message's own ellipsis, not a cut.
    static let shortestCutQuote = 100
    private static let ellipsis: Unicode.Scalar = "\u{2026}"

    /// One message of the chat as a reply's header can name it.
    final class Row {
        let rowId: Int64
        /// When it was sent and when it arrived here, in ms; 0 when unknown.
        let sentMs: Int64
        let receivedMs: Int64
        /// The key tail of who wrote it (MessageReplyHelper.pubkeyTail), in upper case; "" when unknown.
        let authorTail: String
        /// KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): the words it says were edited since it came: a text's
        /// own, a picture's those of its caption (pictureRow).
        let wordsEdited: Bool
        private let storedText: String?
        private let groupText: Bool
        private var readWords: String?
        private var wordsRead = false

        /// A message whose words are known: nil for a message a quote names by a label (a file).
        convenience init(rowId: Int64, sentMs: Int64, receivedMs: Int64, authorTail: String?, words: String?,
                         wordsEdited: Bool = false) {
            self.init(rowId: rowId, sentMs: sentMs, receivedMs: receivedMs, authorTail: authorTail,
                      storedText: nil, groupText: false, wordsEdited: wordsEdited)
            readWords = words
            wordsRead = true
        }

        /// A message whose words are read from its text as stored, only once it is near the quoted time; nil for one
        /// without words.
        init(rowId: Int64, sentMs: Int64, receivedMs: Int64, authorTail: String?, storedText: String?, groupText: Bool,
             wordsEdited: Bool = false) {
            self.rowId = rowId
            self.sentMs = sentMs
            self.receivedMs = receivedMs
            self.authorTail = (authorTail ?? "").uppercased()
            self.wordsEdited = wordsEdited
            self.storedText = storedText
            self.groupText = groupText
        }

        /// The words a quote of it carries, as the clients quote them: without a reply's header, and in a group
        /// without the block of the members it mentions.
        var words: String? {
            if !wordsRead {
                readWords = storedText.map { text in
                    groupText ? GroupMentionHelper.parse(text).bodyText : MessageReplyHelper.parse(text).bodyText
                }
                wordsRead = true
            }
            return readWords
        }

        /// How far this message is dated from `timeMs` here: by its sending or its arrival, the nearer; Int64.max
        /// when it has no time.
        func distance(to timeMs: Int64) -> Int64 {
            var nearest = Int64.max
            if sentMs > 0 {
                nearest = ReplyTargetMatcher.apart(sentMs, timeMs)
            }
            if receivedMs > 0 {
                nearest = min(nearest, ReplyTargetMatcher.apart(receivedMs, timeMs))
            }
            return nearest
        }
    }

    /// Who wrote the messages of a chat, as the header of a reply names them by the tails of their keys.
    enum Authors {
        /// A chat with one person: `ownTail` is ours, `personTail` theirs; nil or "" while a key is not known.
        case direct(ownTail: String?, personTail: String?)
        /// A group: a member by the key the entry kept of them (AirGroupTranscript.authorKey(of:)), we by `ownTail`,
        /// the tail of our own key in that group.
        case group(ownTail: String?)
    }

    /// A message of the chat with one person: the person wrote what came in, we what we sent.
    static func directRow(_ message: OCTMessageAbstract, ownTail: String?, personTail: String?) -> Row {
        return row(of: message, authorTail: message.isOutgoing() ? ownTail : personTail, groupText: false)
    }

    /// A message of a group: the member whose key in the group the entry kept wrote it, we what we sent. A line of the
    /// group itself has no words.
    static func groupRow(_ message: OCTMessageAbstract, ownTail: String?) -> Row {
        let author = message.isOutgoing() ? ownTail : MessageReplyHelper.pubkeyTail(AirGroupTranscript.authorKey(of: message))
        return row(of: message, authorTail: author, groupText: true)
    }

    static func row(_ message: OCTMessageAbstract, authors: Authors) -> Row {
        switch authors {
            case let .direct(ownTail, personTail):
                return directRow(message, ownTail: ownTail, personTail: personTail)
            case let .group(ownTail):
                return groupRow(message, ownTail: ownTail)
        }
    }

    /// KHANDAQ (inbox #109, MSG-20, tools/replies): a message as a quote names it, a picture with the words of the
    /// caption the log shows under it (`captionOf`), as a reply to it quotes them; any other message as `row` makes it.
    /// Two photos with the same caption are then told apart by their time, and a photo dated far from where another
    /// device dates it is named by its caption.
    static func pictureRow(_ message: OCTMessageAbstract, authors: Authors,
                           captionOf: ((OCTMessageAbstract) -> OCTMessageAbstract?)?) -> Row {
        let own = row(message, authors: authors)
        guard message.messageFile != nil, let caption = captionOf?(message), !caption.isInvalidated else {
            return own
        }
        // KHANDAQ (15.12.2026, inbox #171): of the line of a forwarded picture or album, the words under it.
        let words = row(caption, authors: authors).words.map { ForwardHeaders.lineWords($0) }
        return Row(rowId: own.rowId, sentMs: own.sentMs, receivedMs: own.receivedMs, authorTail: own.authorTail,
                   words: words, wordsEdited: caption.edited)
    }

    /// The index in `rows` of the message the quote names, nil when the chat holds none.
    static func find(_ rows: [Row?]?, meta: MessageReplyHelper.ReplyMeta?) -> Int? {
        guard let rows = rows else {
            return nil
        }
        return find(count: rows.count, meta: meta) { rows[$0] }
    }

    /// The position, of `count` rows given by `row` in their order, of the message the quote names; nil when none is.
    /// `prunes` false reads the words of every row near the quoted time; the tests compare the answers both ways.
    static func find(count: Int, meta: MessageReplyHelper.ReplyMeta?, prunes: Bool = true, row rowAt: (Int) -> Row?) -> Int? {
        guard let meta = meta else {
            return nil
        }
        let hasTime = meta.sortTimestampMs > 0
        let tail = trimmedAsJava(meta.senderPubkeyTail).uppercased()
        let quote = Quote(meta.previewText)
        // The quoted words (4) and the quoted author, or no author quoted (1).
        let topRank = 4 + (tail.isEmpty ? 1 : 2)
        var best: Int?
        var bestRank = -1
        var bestDistance = Int64.max
        for position in 0..<max(count, 0) {
            guard let row = rowAt(position) else {
                continue
            }
            let distance = hasTime ? row.distance(to: meta.sortTimestampMs) : Int64.max
            // On the replier's phone the header's row id is the message's own, when the time agrees (KHANDAQ #197:
            // a row id from another device, or from before the database was made anew, names another message).
            if meta.localMessageId > 0, row.rowId == meta.localMessageId, !hasTime || distance <= sameTimeMs {
                return position
            }
            if !hasTime || distance > sameWordsMs {
                continue
            }
            // KHANDAQ (29.11.2026, review of the tap on a quote): nothing outranks the best rank there is, and among
            // equals only a nearer row wins, so the words of a row no nearer are not read. A tap parsed the words of
            // every message within 14 days of the quoted time.
            if prunes, bestRank == topRank, distance >= bestDistance {
                continue
            }
            let sameWords = quote.isSaid(by: row.words)
            if !sameWords && distance > sameTimeMs {
                continue
            }
            let author = tail.isEmpty ? 1 : (sameUnits(tail, row.authorTail) ? 2 : 0)
            let rank = (sameWords ? 4 : 0) + author
            if rank > bestRank || (rank == bestRank && distance < bestDistance) {
                best = position
                bestRank = rank
                bestDistance = distance
            }
        }
        return best
    }

    /// The index in `messages`, a chat's messages in the order of its log (the newest first), of the message the quote
    /// names; nil when the chat holds none. The whole history counts (#100), from the oldest message on, as Android
    /// goes through its list; only the messages dated within `sameWordsMs` of the quoted time are read, and a quote
    /// without a time names a message by its row id alone. KHANDAQ (inbox #109, MSG-20): `captionOf` gives the caption
    /// the log shows under a picture, whose words the picture says (pictureRow).
    static func find(_ meta: MessageReplyHelper.ReplyMeta,
                     in messages: Results<OCTMessageAbstract>,
                     authors: Authors,
                     captionOf: ((OCTMessageAbstract) -> OCTMessageAbstract?)? = nil) -> Int? {
        guard meta.sortTimestampMs > 0 else {
            guard meta.localMessageId > 0 else {
                return nil
            }
            for index in (0..<messages.count).reversed() {
                if let message = messages.object(at: index), !message.isInvalidated,
                   MessageReplyHelper.stableLocalId(message.uniqueIdentifier) == meta.localMessageId {
                    return index
                }
            }
            return nil
        }
        let near = messages.objects(with: datedNear(meta.sortTimestampMs))
        let count = near.count
        let oldestFirst = { (position: Int) -> OCTMessageAbstract? in
            guard let message = near.object(at: count - 1 - position), !message.isInvalidated else {
                return nil
            }
            return message
        }
        guard let position = find(count: count, meta: meta,
                                  row: { oldestFirst($0).map { pictureRow($0, authors: authors, captionOf: captionOf) } }),
              let message = oldestFirst(position) else {
            return nil
        }
        let index = messages.indexOfObject(message)
        return index >= 0 ? index : nil
    }

    /// KHANDAQ (02.12.2026, inbox #115): the messages of `messages` dated within `sameTimeMs` of `timeMs` (by any of
    /// their times), oldest first: those the line over a quote reads (ReplyHeads.Chat.nearby). None for no time.
    static func messagesNear(_ timeMs: Int64, in messages: Results<OCTMessageAbstract>) -> [OCTMessageAbstract] {
        guard timeMs > 0 else {
            return []
        }
        let near = messages.objects(with: datedNear(timeMs, withinMs: sameTimeMs))
        var found: [OCTMessageAbstract] = []
        for index in (0..<near.count).reversed() {
            // The store is asked a second wider (datedNear); the window itself is kept to the millisecond.
            if let message = near.object(at: index), isNear(message, timeMs) {
                found.append(message)
            }
        }
        return found
    }

    /// KHANDAQ (02.12.2026, inbox #115): whether `message` is dated within `sameTimeMs` of `timeMs` by any of its times:
    /// one of the messages the line over a quote of that time reads (messagesNear).
    static func isNear(_ message: OCTMessageAbstract, _ timeMs: Int64) -> Bool {
        return timeMs > 0 && !message.isInvalidated
            && row(of: message, authorTail: nil, groupText: false).distance(to: timeMs) <= sameTimeMs
    }

    /// True when a message with these `words` says what `quoted` quotes.
    static func sameWords(_ quoted: String?, _ words: String?) -> Bool {
        return Quote(quoted).isSaid(by: words)
    }

    /// The words on one line as every client quotes them: the reply markers out, control characters out, each run of
    /// white space one space (a line break is a space in a quote), none at either end.
    static func oneLine(_ text: String?) -> String {
        guard let text = text, !text.isEmpty else {
            return ""
        }
        let cleaned = text.replacingOccurrences(of: MessageReplyHelper.footer, with: "", options: .literal)
            .replacingOccurrences(of: MessageReplyHelper.headerPrefix, with: "", options: .literal)
        var out = String.UnicodeScalarView()
        var space = false
        for scalar in cleaned.unicodeScalars {
            if isWhiteSpace(scalar) {
                space = !out.isEmpty
                continue
            }
            if isControl(scalar) {
                continue
            }
            if space {
                out.append(" ")
                space = false
            }
            out.append(scalar)
        }
        return String(out)
    }

    /// The quoted words of a reply, ready to compare.
    private struct Quote {
        /// The words as the quote has them, its ellipsis kept; "" when the quote has none.
        let whole: String
        /// The words before the ellipsis of a quote cut short, nil when the quote is not cut.
        let start: String?

        init(_ quoted: String?) {
            whole = ReplyTargetMatcher.oneLine(quoted)
            if whole.utf16.count > ReplyTargetMatcher.shortestCutQuote, whole.unicodeScalars.last == ReplyTargetMatcher.ellipsis {
                var words = whole.unicodeScalars
                words.removeLast()
                start = ReplyTargetMatcher.trimmedAsJava(String(words))
            }
            else {
                start = nil
            }
        }

        func isSaid(by words: String?) -> Bool {
            guard let words = words, !whole.isEmpty else {
                return false
            }
            let said = ReplyTargetMatcher.oneLine(words)
            if ReplyTargetMatcher.sameUnits(said, whole) {
                return true
            }
            guard let start = start, !start.isEmpty else {
                return false
            }
            return said.utf16.starts(with: start.utf16)
        }
    }

    /// The times a message is dated by here, in ms: ours by when it was made and by its receipt (tsrcvd), another's
    /// by the time its packet says it was sent (tssent, msgV3) and by when it was stored here. A message from a group's
    /// history was stored with the time it was sent.
    private static func row(of message: OCTMessageAbstract, authorTail: String?, groupText: Bool) -> Row {
        let stored = MessageReplyHelper.replyDateMs(message.dateInterval) ?? 0
        let outgoing = message.isOutgoing()
        let sent = outgoing ? stored : (MessageReplyHelper.replyDateMs(message.tssent) ?? 0)
        let received = outgoing ? (MessageReplyHelper.replyDateMs(message.tsrcvd) ?? 0) : stored
        // A file is quoted by a label in the replier's language, and a call or a line of the group itself not at all.
        let text = message.groupSystemMessage ? nil : message.messageText.map { $0.text ?? "" }
        return Row(rowId: MessageReplyHelper.stableLocalId(message.uniqueIdentifier),
                   sentMs: sent,
                   receivedMs: received,
                   authorTail: authorTail,
                   storedText: text,
                   groupText: groupText,
                   wordsEdited: text != nil && message.edited)
    }

    /// The messages any time of which lies within `withinMs` (`sameWordsMs` unless said) of `timeMs`, a second more on
    /// either side: a row's time in ms is cut from seconds kept as a double (MessageReplyHelper.replyDateMs). NSNumber,
    /// as with %f NSPredicate takes a float, which dates today to 128 s.
    private static func datedNear(_ timeMs: Int64, withinMs: Int64 = sameWordsMs) -> NSPredicate {
        let from = NSNumber(value: (Double(timeMs) - Double(withinMs)) / 1000 - 1)
        let to = NSNumber(value: (Double(timeMs) + Double(withinMs)) / 1000 + 1)
        return NSPredicate(format: "(dateInterval >= %@ AND dateInterval <= %@) OR (tssent >= %@ AND tssent <= %@) "
                               + "OR (tsrcvd >= %@ AND tsrcvd <= %@)",
                           from, to, from, to, from, to)
    }

    /// How far apart two times are; Int64.max when that is past counting.
    private static func apart(_ first: Int64, _ second: Int64) -> Int64 {
        let (difference, overflow) = first.subtractingReportingOverflow(second)
        guard !overflow, difference != Int64.min else {
            return Int64.max
        }
        return abs(difference)
    }

    /// White space as Java's Character.isWhitespace or isSpaceChar takes it: the separators of Unicode (no-break
    /// spaces too), the tab, the line breaks and the separators of files, groups, records and units.
    private static func isWhiteSpace(_ scalar: Unicode.Scalar) -> Bool {
        switch scalar.value {
            case 0x09...0x0D, 0x1C...0x1F:
                return true
            default:
                switch scalar.properties.generalCategory {
                    case .spaceSeparator, .lineSeparator, .paragraphSeparator:
                        return true
                    default:
                        return false
                }
        }
    }

    /// A control character as Java's Character.isISOControl takes it: U+0000 to U+001F and U+007F to U+009F.
    private static func isControl(_ scalar: Unicode.Scalar) -> Bool {
        return scalar.value <= 0x1F || (0x7F...0x9F).contains(scalar.value)
    }

    /// Java's String.trim: what lies at or under U+0020 at either end goes.
    private static func trimmedAsJava(_ text: String) -> String {
        let scalars = text.unicodeScalars
        guard let first = scalars.firstIndex(where: { $0.value > 0x20 }),
              let last = scalars.lastIndex(where: { $0.value > 0x20 }) else {
            return ""
        }
        var trimmed = String.UnicodeScalarView()
        trimmed.append(contentsOf: scalars[first...last])
        return String(trimmed)
    }

    /// Java's String.equals: the same UTF-16 code units. Swift's == takes canonically equivalent strings as equal.
    private static func sameUnits(_ first: String, _ second: String) -> Bool {
        return first.utf16.elementsEqual(second.utf16)
    }
}

/// KHANDAQ (MSG-47, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3 rule 5, version 11): the message a text of a person quotes, as
/// the quote over the reply finds it, for objcTox to tell where a text that would come late stands (OCTPersonTextPlace):
/// a reply to a message that stands after the second the reply says came live, and stands where it came, under that
/// message. By the rows of the chat with one person, as Android's DirectTextPlace.quotedPlaceMs finds it.
final class PersonTextQuoteFinder: NSObject, OCTPersonTextQuoteFinder {
    static let shared = PersonTextQuoteFinder()

    /// Set once as the app starts, before a text of a person is stored.
    static func install() {
        OCTPersonTextPlace.quoteFinder = shared
    }

    func quotedTimeMs(ofText text: String?) -> Int64 {
        return Self.head(of: text)?.sortTimestampMs ?? 0
    }

    func message(quotedByText text: String, ownPublicKey: String?, personPublicKey: String?,
                 among rows: [OCTMessageAbstract]) -> OCTMessageAbstract? {
        guard let head = Self.head(of: text) else {
            return nil
        }
        let ownTail = ownPublicKey.map { MessageReplyHelper.pubkeyTail($0) }
        let personTail = personPublicKey.map { MessageReplyHelper.pubkeyTail($0) }
        let found = ReplyTargetMatcher.find(rows.map { row -> ReplyTargetMatcher.Row? in
            row.isInvalidated ? nil : ReplyTargetMatcher.directRow(row, ownTail: ownTail, personTail: personTail)
        }, meta: head)
        return found.map { rows[$0] }
    }

    /// The head of the reply `text`, when it names a time: a legacy quote and a head without one name no message here.
    private static func head(of text: String?) -> MessageReplyHelper.ReplyMeta? {
        guard let head = MessageReplyHelper.parse(text).reply, !head.legacyQuote, head.sortTimestampMs > 0 else {
            return nil
        }
        return head
    }
}
