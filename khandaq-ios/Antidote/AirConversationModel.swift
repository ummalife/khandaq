// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

// The conversation with one person (design/redesign/02-plan.md, screens 5, 6, 7, 10 and 16) as plain
// values. Nothing here touches Realm or a view, so the rules (which state a message is in, where a run
// of one author starts, what the header, the hint under the field and the day strip say) can be tested
// on their own. ChatPrivateController and the Air conversation views read their words from here.

/// The state of one of our own messages, as the transcript and the tray draw it.
enum AirEntryStatus: Equatable {
    /// Incoming messages and notes to yourself: no mark at all.
    case none
    /// Waits on this device until the person is online (an amber clock, in the tray).
    case transit
    /// The person is online and the message is leaving right now (a faint clock).
    case sending
    /// Left this device, no receipt yet (one check).
    case sent
    /// The person's device confirmed it (two checks).
    case delivered
    /// KHANDAQ (0.2.57): the person had the conversation open with it (two checks in brand teal): their
    /// read receipt reached past it.
    case seen
    /// The network refused it; "Retry" sends the same text again (red).
    case failed

    /// An outgoing text as objcTox stores it: `messageId` is -1 until toxcore has taken the message,
    /// `isDelivered` turns true with the receipt. Undelivered while the person is away means it waits
    /// for them: objcTox sends every undelivered text again when they come online.
    static func ofOutgoingText(isSaved: Bool, isDelivered: Bool, messageId: Int32, personOnline: Bool) -> AirEntryStatus {
        if isSaved {
            return .none
        }
        if isDelivered {
            return .delivered
        }
        if !personOnline {
            return .transit
        }
        return messageId == -1 ? .sending : .sent
    }

    /// KHANDAQ (0.2.57): the mark once the person has seen the message: only one that has left this
    /// device, sent or delivered, turns seen. One that waits, is leaving or failed keeps its mark, and so
    /// does every mark while `seen` is false (an old client sends no read receipts).
    func applyingSeen(_ seen: Bool) -> AirEntryStatus {
        guard seen else {
            return self
        }
        switch self {
            case .sent, .delivered:
                return .seen
            default:
                return self
        }
    }

    /// The icon from the design-system sprite, nil for no mark.
    var iconName: String? {
        switch self {
            case .none:
                return nil
            case .transit, .sending:
                // Redesign v2: the kit's clock-3 (ICONS.md), as on Android; which mark shows when is unchanged.
                return "clock-3"
            case .sent:
                return "check"
            case .delivered, .seen:
                return "check-double"
            case .failed:
                return "alert"
        }
    }

    /// The word a screen reader says for the mark.
    var spokenText: String? {
        switch self {
            case .none:
                return nil
            case .transit:
                return String(localized: "air_delivery_transit")
            case .sending:
                return String(localized: "air_delivery_sending")
            case .sent:
                return String(localized: "air_delivery_sent")
            case .delivered:
                return String(localized: "air_delivery_delivered")
            case .seen:
                return String(localized: "air_delivery_seen")
            case .failed:
                return String(localized: "air_delivery_failed")
        }
    }
}

/// KHANDAQ (0.2.57): when a read receipt may leave for the person of a conversation: while it is on
/// screen, with the app and its scene active and the app's own PIN lock not over it. Active is the
/// foreground with the device unlocked: iOS resigns the app before the lock screen comes up. Never for
/// the Saved chat. A list preview, a notification or the background never ask; a group has a controller
/// of its own that never asks. KHANDAQ (ideas 1): never while Settings > Privacy > Send read receipts is
/// off (`receiptsOn`).
enum AirSeenGate {
    static func allowsReport(onScreen: Bool, appActive: Bool, sceneActive: Bool, lockScreenShown: Bool, isSaved: Bool,
                             receiptsOn: Bool) -> Bool {
        return receiptsOn && onScreen && appActive && sceneActive && !lockScreenShown && !isSaved
    }
}

/// KHANDAQ (ideas 1): whether the field may tell the person of a conversation that something is being
/// typed. Never while Settings > Privacy > Show that I'm typing is off, and never from the Saved chat:
/// it has no friend, and objcTox took friend number 0 for it, so typing a note showed "typing" to the
/// first contact of the profile. Groups never announce it (NGC has no typing notification).
enum AirTypingGate {
    static func mayAnnounce(typingOn: Bool, isSaved: Bool) -> Bool {
        return typingOn && !isSaved
    }
}

/// What the log needs to know about a neighbouring entry to decide where a run starts. A service line, which ends a run,
/// has none.
struct AirRunKey: Equatable {
    /// The author: an empty string for ourselves, the friend's id otherwise.
    let author: String
    let date: Date
    /// KHANDAQ (owner, 01.12.2026, bubbles): an entry that stands as a run of one: a private message in the feed of a
    /// group, one whose author nobody confirmed, a large emoji. Every other entry, a file and a call too, shares runs.
    let standsAlone: Bool
}

enum AirTranscript {
    /// Two messages of one author this far apart, or further, are of two runs.
    static let runGap: TimeInterval = 300

    /// An entry opens a new run unless the entry right before it in reading order is by the same author on the same day,
    /// written less than five minutes earlier. `previous` is nil at the start of the log and after a service line.
    static func startsRun(_ entry: AirRunKey, after previous: AirRunKey?, calendar: Calendar = Calendar.current) -> Bool {
        guard let previous = previous else {
            return true
        }
        if entry.standsAlone || previous.standsAlone || previous.author != entry.author {
            return true
        }
        if !calendar.isDate(previous.date, inSameDayAs: entry.date) {
            return true
        }
        return entry.date.timeIntervalSince(previous.date) >= runGap
    }

    /// KHANDAQ (tester 21.11, 8255): an entry closes its run, and shows the tile of its author, unless the entry
    /// after it in reading order goes on with the run: the last entry, one followed by the unread band
    /// (`nextUnderBand`), and one after which a run starts close their runs.
    static func endsRun(_ entry: AirRunKey, before next: AirRunKey?, nextUnderBand: Bool = false,
                        calendar: Calendar = Calendar.current) -> Bool {
        guard let next = next else {
            return true
        }
        return nextUnderBand || startsRun(next, after: entry, calendar: calendar)
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): where the bubble of an entry stands in its run, for its corners, its gaps, the
    /// name (the first bubble of a run) and the tile (the last). `marked` when a day or the unread mark stands over the
    /// entry, `nextMarked` when one stands over the next.
    static func place(of entry: AirRunKey, after previous: AirRunKey?, before next: AirRunKey?,
                      marked: Bool = false, nextMarked: Bool = false,
                      calendar: Calendar = Calendar.current) -> AirBubbleRunPlace {
        return AirBubbleRunPlace(joinsAbove: !marked && !startsRun(entry, after: previous, calendar: calendar),
                                 joinsBelow: !endsRun(entry, before: next, nextUnderBand: nextMarked, calendar: calendar))
    }

    /// The first word of a name: the author label and most hints say "Amina", not "Amina Safina". The line under
    /// the message field names the person whole, as the header does (inbox #80).
    static func shortName(_ name: String) -> String {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let first = trimmed.components(separatedBy: .whitespacesAndNewlines).first(where: { !$0.isEmpty }) ?? ""
        return first.isEmpty ? trimmed : first
    }
}

/// KHANDAQ (ideas 1): the "Unread messages" band and the jump to it when a conversation opens, for the
/// conversation with one person and for a group (Figma; first in ChatPrivateController, which alone had
/// it). Taken when the screen loads, before its appearance marks everything read.
struct AirUnreadBand {
    /// The read date is taken this much earlier: a new chat stamps its read date as it is made,
    /// microseconds after the message that made it, and a strict compare took that message for read.
    static let creationLead: TimeInterval = 2.0
    /// KHANDAQ (task 48 F): the messages the band is looked for among one by one, newest first, at most, where the
    /// log can say which of its messages is the first that came by the read date (index(boundary:)).
    static let messagesWalked = 64

    /// The message the band sits on.
    let messageId: String?
    /// Its storage index (newest first) until the conversation has jumped there or given the jump up.
    private(set) var jumpIndex: Int?

    /// No band and no jump.
    static let none = AirUnreadBand(messageId: nil, jumpIndex: nil)

    private init(messageId: String?, jumpIndex: Int?) {
        self.messageId = messageId
        self.jumpIndex = jumpIndex
    }

    /// KHANDAQ (02.12.2026, inbox #104): the band over the message with `messageId`, put there by an absence
    /// (AirAbsenceMark), with the jump to the storage index `jumpIndex` when the view goes there.
    init(placedOver messageId: String, jumpIndex: Int?) {
        self.init(messageId: messageId, jumpIndex: jumpIndex)
    }

    /// Over `count` messages, newest first: `arrival(i)` is when message i came to this device,
    /// `countsAsUnread(i)` whether it is one the unread count counts, `id(i)` its id; `boundary` and `oldestCounting`
    /// as index takes them.
    init(count: Int,
         lastRead: TimeInterval,
         arrival: (Int) -> TimeInterval,
         countsAsUnread: (Int) -> Bool,
         id: (Int) -> String?,
         boundary: ((TimeInterval) -> Int?)? = nil,
         oldestCounting: ((TimeInterval, Range<Int>) -> Int?)? = nil) {
        let index = AirUnreadBand.index(count: count, lastRead: lastRead, arrival: arrival,
                                        countsAsUnread: countsAsUnread, boundary: boundary,
                                        oldestCounting: oldestCounting)
        self.init(messageId: index.flatMap(id), jumpIndex: index)
    }

    /// The band goes on the oldest message that counts as unread among those that came after `lastRead`,
    /// looking no further back than the first message that came before it: everything under the band is
    /// new. Nil when nothing new counts.
    /// KHANDAQ (task 48 F): `boundary`, given the date read until, says which message is the first that came by then
    /// (its index, newest first; `count` for none; nil when it cannot say). With it the messages are walked one by one
    /// no further than messagesWalked: past them the band is the newest message that counts above that first one,
    /// looked for from it up, and a long run of new messages is no longer read whole. The band is where the walk of all
    /// of them put it.
    /// KHANDAQ (task 48 H): `oldestCounting`, given the date read until and the messages past the walked ones above
    /// that first one, says which of them is the oldest that counts (its index; the end of those messages for none; nil
    /// when it cannot say). With it they are not read one by one either: a long run of new messages none of which
    /// counts was read whole on the way up.
    static func index(count: Int,
                      lastRead: TimeInterval,
                      arrival: (Int) -> TimeInterval,
                      countsAsUnread: (Int) -> Bool,
                      boundary: ((TimeInterval) -> Int?)? = nil,
                      oldestCounting: ((TimeInterval, Range<Int>) -> Int?)? = nil) -> Int? {
        let readUntil = lastRead - creationLead
        let count = max(count, 0)
        let walked = boundary == nil ? count : min(count, messagesWalked)
        var found: Int?
        for index in 0..<walked {
            if arrival(index) <= readUntil {
                return found
            }
            if countsAsUnread(index) {
                found = index
            }
        }
        guard walked < count else {
            return found
        }
        // Every message above the first that came by the read date came after it.
        if let first = boundary?(readUntil), (walked...count).contains(first) {
            let above = walked..<first
            // KHANDAQ (task 48 H): the log says which of them is the oldest that counts; at the end of them, none does.
            if !above.isEmpty, let oldest = oldestCounting?(readUntil, above), (walked...first).contains(oldest) {
                return oldest < first ? oldest : found
            }
            for index in above.reversed() where countsAsUnread(index) {
                return index
            }
            return found
        }
        // The log could not say: the walk goes on, as before.
        for index in walked..<count {
            if arrival(index) <= readUntil {
                return found
            }
            if countsAsUnread(index) {
                found = index
            }
        }
        return found
    }

    /// KHANDAQ (task 48 H): which of the messages in `range` (newest first, every one of them come after the read date)
    /// is the oldest that counts, out of `candidates` messages a query of the same list found in its order
    /// (oldestCounting(among:cameAfter:in:) asks the log): `listIndex(p)` is where in the list the candidate at `p`
    /// stands, -1 when the list does not hold it, and `counts(p)` whether it counts after all, for what the query
    /// leaves out. The candidates of `range` come first, before any that came late and sort under it, and where they
    /// end is found by halves; from the oldest of them up, each is asked whether it counts until one does.
    /// `range.upperBound` for none. Nil when the candidates go against the order of the list: one the list does not
    /// hold, or on the way up one not above the one before it.
    static func oldestCounting(among range: Range<Int>,
                               candidates: Int,
                               listIndex: (Int) -> Int,
                               counts: (Int) -> Bool) -> Int? {
        var inRange = 0
        var past = max(candidates, 0)
        while inRange < past {
            let middle = inRange + (past - inRange) / 2
            let index = listIndex(middle)
            guard index >= 0 else {
                return nil
            }
            if index < range.upperBound {
                inRange = middle + 1
            }
            else {
                past = middle
            }
        }
        // Up from the oldest of them, each above the one before it in the list.
        var under = range.upperBound
        for position in (0..<inRange).reversed() {
            let index = listIndex(position)
            guard index >= 0, index < under else {
                return nil
            }
            under = index
            if index < range.lowerBound {
                return range.upperBound
            }
            if counts(position) {
                return index
            }
        }
        return range.upperBound
    }

    /// Whether the band sits on the message with `id`.
    func marks(_ id: String?) -> Bool {
        return messageId != nil && id == messageId
    }

    /// The storage index to jump to, once: nil after the first call. A jump of its own (to a search hit)
    /// takes it to give it up.
    @discardableResult
    mutating func takeJump() -> Int? {
        defer {
            jumpIndex = nil
        }
        return jumpIndex
    }
}

/// The day mark above the first entry of a day: "Today", "Yesterday", or the date.
enum AirDayMark {
    static func text(for date: Date, now: Date = Date(), locale: Locale, calendar: Calendar = Calendar.current) -> String {
        if calendar.isDate(date, inSameDayAs: now) {
            return String(localized: "air_day_today")
        }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: now), calendar.isDate(date, inSameDayAs: yesterday) {
            return String(localized: "air_day_yesterday")
        }
        let formatter = DateFormatter()
        formatter.locale = locale
        formatter.calendar = calendar
        formatter.timeZone = calendar.timeZone
        let sameYear = calendar.component(.year, from: date) == calendar.component(.year, from: now)
        formatter.setLocalizedDateFormatFromTemplate(sameYear ? "dMMMM" : "dMMMMy")
        return formatter.string(from: date)
    }
}

/// How the link to the person looks right now, for the path picture in the dossier and the link mark of a call.
enum AirLinkState: Equatable {
    case direct
    case relay
    case none

    init(reach: AirReach) {
        switch reach {
            case .direct:
                self = .direct
            case .relay:
                self = .relay
            default:
                self = .none
        }
    }
}

enum AirPresenceLine {
    /// The line under the name in the title: "online", "typing", "offline for 25 minutes". Task 19A: online is one word,
    /// with no time the person came online and no words of the link ("online since 9:40, direct link" before): how the
    /// link goes is the dossier's.
    static func text(reach: AirReach, isTyping: Bool) -> String {
        if isTyping && reach.isLive {
            return String(localized: "air_presence_typing")
        }
        switch reach {
            case .direct, .relay:
                return String(localized: "air_reach_live")
            case .pending:
                return String(localized: "air_presence_pending")
            case .connecting:
                return String(localized: "air_reach_connecting")
            case .away(let seconds):
                return awayText(seconds: seconds)
            case .ownNode(let state):
                // KHANDAQ (UX-1, NET-01): the state of our own node, in the words of the Network screen.
                return AirNetworkReport(state: state).title
            case .approximate:
                // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.7): the approximate words, in place of "online",
                // "connecting" and since when away; typing has a switch of its own and says itself above.
                return reach.approximateWords?.text ?? ""
            case .group, .local:
                return ""
        }
    }

    /// KHANDAQ (inbox #81): the person's own link is down, and they are online in a group of yours as the member you
    /// exchanged IDs with there (AirContactInGroup): "online in «Book club»".
    static func inGroupText(groupName: String) -> String {
        return String(localized: "air_presence_in_group_format", NameDisplay.isolate(groupName))
    }

    static func awayText(seconds: TimeInterval) -> String {
        if seconds < 60 {
            return String(localized: "air_presence_away_just_now")
        }
        if seconds < 3600 {
            return String(localized: "air_presence_away_minutes", max(1, Int(seconds / 60)))
        }
        if seconds < 86400 {
            return String(localized: "air_presence_away_hours", max(1, Int(seconds / 3600)))
        }
        if seconds < 86400 * 7 {
            return String(localized: "air_presence_away_days", max(1, Int(seconds / 86400)))
        }
        return String(localized: "air_presence_away_long")
    }
}

/// The line under the message field: what our own node does to a message sent now, a group's waiting kinds, the note of
/// "For yourself". Task 19A: nothing of a person's presence, which the line under the name says.
struct AirComposeHint: Equatable {
    enum Dot: Equatable {
        case live
        case transit
        case none
    }

    let text: String
    let dot: Dot

    /// Nothing to say about a message to a person while our own node is online (ownNode); the note of "For yourself".
    /// Before task 19A it said "Goes right away: Amina is online" and "Waits in transit: Yusuf is offline".
    static func make(isSaved: Bool) -> AirComposeHint {
        if isSaved {
            return AirComposeHint(text: String(localized: "air_compose_hint_saved"), dot: .none)
        }
        return none
    }

    /// The hint with nothing to say: the line under the field keeps only the byte counter.
    static let none = AirComposeHint(text: "", dot: .none)

    /// While our own node is not connected the hint says so rather than blaming the other side
    /// (E4): nothing is refused, the message waits on its way. Nil when the node is online.
    static func ownNode(_ state: AirNetworkState) -> AirComposeHint? {
        switch state {
            case .direct, .relay:
                return nil
            case .connecting, .restricted:
                return AirComposeHint(text: String(localized: "air_compose_hint_self_connecting"), dot: .transit)
            case .offline:
                return AirComposeHint(text: String(localized: "air_compose_hint_self_offline"), dot: .transit)
        }
    }
}

/// The length of a text message. Tox carries at most 1372 bytes in one message and toxcore keeps 38 of
/// them for the message id and time of msgV3, so one message holds 1334 bytes of text. A longer text
/// goes as several messages, in order (`parts(of:)`): the counter under the field shows the room left
/// once only a tenth of it remains, then how many messages the text will go as.
enum AirComposeLimit {
    static let bytes = 1334

    /// nil while there is plenty of room; otherwise the bytes left, negative once over the limit.
    static func remaining(forBytes count: Int) -> Int? {
        let left = bytes - count
        return Double(left) < Double(bytes) * 0.1 ? left : nil
    }

    static func counterText(remaining: Int) -> String {
        if remaining >= 0 {
            return String(localized: "air_compose_bytes_left", remaining)
        }
        return String(localized: "air_compose_bytes_over", -remaining)
    }

    /// What the counter under the field says about `text` with `head` (the header of a reply) in front
    /// of it: nil while there is plenty of room, the room left once only a tenth of a message remains,
    /// and how many messages the text will go as once it no longer fits one.
    static func counterText(for text: String, head: String = "", maxBytes: Int = bytes) -> String? {
        // KHANDAQ (review 0.2.56): counted, and split, as native UTF-8 (see `parts(of:)`).
        var text = text
        text.makeContiguousUTF8()
        let count = head.utf8.count + text.utf8.count
        guard count > maxBytes else {
            let left = maxBytes - count
            return Double(left) < Double(maxBytes) * 0.1 ? counterText(remaining: left) : nil
        }
        return String(localized: "air_compose_parts_format", parts(of: text, head: head, maxBytes: maxBytes).count)
    }

    /// KHANDAQ (28.11.2026): what the counter says while a message of yours is edited in the field: an edit goes whole,
    /// in one packet of at most `maxBytes` with `head` (the markup it keeps in front of the body), never in parts. nil
    /// while there is plenty of room, the room left once only a tenth remains, then by how much it is over.
    /// KHANDAQ (task 50): an edit in a group; one to a person counts characters (AirTextLimit.counter, edit).
    static func editCounterText(for body: String, head: String, maxBytes: Int = Int(kOCTMaxEditTextBytes)) -> String? {
        let left = maxBytes - head.utf8.count - body.utf8.count
        return Double(left) < Double(maxBytes) * 0.1 ? counterText(remaining: left) : nil
    }

    /// A text that does not fit one message, in parts that do, in order. A part ends at a line break or
    /// a space when one lies in its second half, otherwise after the last whole character that fits;
    /// only a single character longer than a message (a letter under hundreds of marks) is cut, between
    /// two of its Unicode scalars, so no part is ever longer than `maxBytes`. `head` (the header of a
    /// reply) rides whole on the first part; when not even the first character fits beside it, it goes
    /// alone. A head as long as a message is split with the text, as text.
    static func parts(of text: String, head: String = "", maxBytes: Int = bytes) -> [String] {
        // KHANDAQ (review 0.2.56): split as native UTF-8. The text of the field is an NSString, whose
        // length in UTF-8 is counted anew from its start each time: the split counted what was left of
        // the text once a part, and the counter took half a second at every key for a megabyte.
        var text = text
        text.makeContiguousUTF8()
        // A scalar takes up to four bytes: a part has room for one at least.
        let maxBytes = max(maxBytes, 4)
        let headBytes = head.utf8.count
        guard headBytes > 0, headBytes < maxBytes else {
            return split(Substring(head + text), firstRoom: maxBytes, room: maxBytes).filter { !$0.isEmpty }
        }
        var parts = split(Substring(text), firstRoom: maxBytes - headBytes, room: maxBytes)
        parts[0] = head + parts[0]
        return parts.filter { !$0.isEmpty }
    }

    /// `parts(of:head:maxBytes:)` of a text the composer has put together: `composed` is `body` with the
    /// header of a reply in front of it, or `body` itself.
    static func parts(ofComposed composed: String, body: String, maxBytes: Int = bytes) -> [String] {
        let head = String(composed.dropLast(body.count))
        guard !body.isEmpty, head + body == composed else {
            return parts(of: composed, maxBytes: maxBytes)
        }
        return parts(of: body, head: head, maxBytes: maxBytes)
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): the parts of one Tox message each that a message of up to 4096
    /// characters goes as to a friend who does not put chunks together (OCTSubmanagerChats.partsOfLongText), the text
    /// that waited too. The header of a reply, else the header lines of a forward, ride whole on the first part, as the
    /// composer cut a reply before and as Android cuts both (MessageSplitter.rowRanges): a long quote never leaves the
    /// header to go alone and the words without it.
    static func parts(ofMessage text: String) -> [String] {
        let reply = MessageReplyHelper.parse(text)
        if reply.reply != nil {
            return parts(ofComposed: text, body: reply.bodyText)
        }
        if let forward = ForwardHeaders.parse(text) {
            return parts(ofComposed: text, body: forward.words)
        }
        return parts(of: text)
    }

    /// `text` in parts of at most `room` bytes, the first of at most `firstRoom`, each trimmed. The first
    /// is empty when not even one character fits in `firstRoom`; empty parts are the caller's to drop.
    private static func split(_ text: Substring, firstRoom: Int, room: Int) -> [String] {
        var parts = [String]()
        var rest = text
        var limit = firstRoom
        while rest.utf8.count > limit {
            let piece: Substring
            if let end = endOfWholeCharacters(in: rest, fitting: limit) {
                let fitting = rest[..<end]
                let secondHalf = fitting[fitting.index(fitting.startIndex, offsetBy: fitting.count / 2)...]
                let cut = secondHalf.lastIndex(where: { $0.isNewline })
                    ?? secondHalf.lastIndex(where: { $0.isWhitespace })
                    ?? end
                piece = rest[..<cut]
                rest = rest[cut...].drop { $0.isWhitespace }
            }
            else if limit < room {
                // Not one character fits beside the head: the head goes alone, the text after it.
                piece = ""
            }
            else {
                // One character longer than a message: it is cut between two of its scalars. A String
                // index inside a character would round down to its start, so the cut is made on the
                // scalars themselves.
                let scalars = rest.unicodeScalars
                var end = scalars.startIndex
                var used = 0
                for index in scalars.indices {
                    used += UTF8.width(scalars[index])
                    if used > limit {
                        break
                    }
                    end = scalars.index(after: index)
                }
                piece = Substring(scalars[..<end])
                rest = Substring(scalars[end...])
            }
            parts.append(piece.trimmingCharacters(in: .whitespacesAndNewlines))
            limit = room
        }
        parts.append(rest.trimmingCharacters(in: .whitespacesAndNewlines))
        return parts
    }

    /// The end of the longest run of whole characters at the start of `text` that fits in `limit` bytes;
    /// nil when not even the first one does.
    private static func endOfWholeCharacters(in text: Substring, fitting limit: Int) -> Substring.Index? {
        var end: Substring.Index?
        var used = 0
        for index in text.indices {
            used += text[index].utf8.count
            if used > limit {
                break
            }
            end = text.index(after: index)
        }
        return end
    }
}

/// KHANDAQ (task 50, docs/LONG-TEXTS.md sections 2 and 3): one message holds at most `units` UTF-16 code units of words,
/// as NSString counts them, on every client. The head of a text (a reply's header, a forward's header lines) is not
/// counted and stays in the first message. A longer text goes on by itself as further messages, each cut at its last
/// paragraph, else right after its last sentence, else at its last space in the second half of its room, else between
/// its last two whole characters. tools/long-texts/build_long_text_vectors.py is the same rule; LongTextVectorsTests
/// holds the two together. To a person objcTox sends a message longer than one Tox message whole in chunks, or in the
/// parts of AirComposeLimit.parts(ofMessage:). The field of a group sends each message in the parts of section 7.2
/// (groupMessages); the group's other texts keep AirComposeLimit for now.
enum AirTextLimit {
    static let units = 4096

    /// What the counter under the field shows (docs/LONG-TEXTS.md section 3).
    enum Counter: Equatable {
        /// "N characters left".
        case left(Int)
        /// A new text past the limit: "Goes as N messages".
        case messages(Int)
        /// An edit past the limit: by how much it is over.
        case over(Int)

        /// Past the limit of an edit: said in the colour of a fault, and Save saves nothing.
        var isOver: Bool {
            if case .over = self {
                return true
            }
            return false
        }
    }

    /// The messages `text` goes as, in order: none for an empty text. The first `headUnits` units, the head, stay in
    /// the first message and are not counted; nil reads the head from the text (headUnits(of:)).
    static func messages(of text: String, headUnits: Int? = nil, limit: Int = units) -> [String] {
        let whole = text as NSString
        return ranges(of: text, headUnits: headUnits ?? self.headUnits(of: text), limit: limit).map {
            whole.substring(with: NSRange(location: $0.lowerBound, length: $0.count))
        }
    }

    /// The messages of a text the composer has put together: `composed` is `body` with the header of a reply in front
    /// of it, or `body` itself (AirComposeLimit.parts(ofComposed:body:)).
    static func messages(ofComposed composed: String, body: String) -> [String] {
        let head = String(composed.dropLast(body.count))
        guard !body.isEmpty, head + body == composed else {
            return messages(of: composed)
        }
        return messages(of: composed, headUnits: head.utf16.count)
    }

    /// How many units open `text` before the words the person wrote (2.1, rule 1): the header of a reply, else the
    /// header lines of a forward; 0 for none (MessageSplitter.headChars on Android).
    static func headUnits(of text: String) -> Int {
        let length = text.utf16.count
        let body = MessageReplyHelper.parse(text).bodyText
        if body.utf16.count < length, text.utf16.reversed().starts(with: body.utf16.reversed()) {
            return length - body.utf16.count
        }
        if let words = ForwardHeaders.parse(text)?.words, words.utf16.count < length {
            return length - words.utf16.count
        }
        return 0
    }

    /// Where each message of `text` lies, in UTF-16 code units: none for an empty text, one while its words hold at most
    /// `limit` units, else each one cut by the rule of 2.1. The first `headUnits` units stay in the first message and
    /// are not counted. White space at a cut goes, and no message opens with a code point that belongs to the one before
    /// it (MessageSplitter.textRanges on Android).
    static func ranges(of text: String, headUnits: Int, limit: Int = units) -> [Range<Int>] {
        let codeUnits = Array(text.utf16)
        let length = codeUnits.count
        guard length > 0 else {
            return []
        }
        // A surrogate pair takes two units: a message of fewer could not hold one.
        let limit = max(limit, 2)
        let clusters = Clusters(text)
        return codeUnits.withUnsafeBufferPointer { u -> [Range<Int>] in
            var ranges: [Range<Int>] = []
            var start = 0
            var counted = max(0, min(headUnits, length))
            while length - counted > limit {
                let cut = bestCut(u, from: counted, limit: limit, clusters: clusters)
                ranges.append(start ..< cut.end)
                if cut.next >= length {
                    return ranges
                }
                start = cut.next
                counted = cut.next
            }
            ranges.append(start ..< length)
            return ranges
        }
    }

    /// What the counter under the field says of `text`, whose first `headUnits` units are its head and are not counted:
    /// nothing while more than a tenth of a message is left, then the units left, and past the limit the messages a new
    /// text goes as, or by how much an edit is over.
    static func counter(of text: String, headUnits: Int = 0, edit: Bool) -> Counter? {
        let length = text.utf16.count
        let left = units - (length - max(0, min(headUnits, length)))
        guard Double(left) < Double(units) * 0.1 else {
            return nil
        }
        if left >= 0 {
            return .left(left)
        }
        return edit ? .over(-left) : .messages(ranges(of: text, headUnits: headUnits).count)
    }

    /// The words of the counter under the field of a new text: "N characters left", then "Goes as N messages"; nil says
    /// nothing.
    static func counterText(of text: String, headUnits: Int = 0) -> String? {
        return counter(of: text, headUnits: headUnits, edit: false).map { words(of: $0) }
    }

    /// What the counter says: "N characters left", "Goes as N messages", or of an edit past the limit "N characters
    /// over the limit: too long to save".
    static func words(of counter: Counter) -> String {
        switch counter {
            case .left(let n):
                return String(localized: "air_compose_chars_left", n)
            case .messages(let n):
                return String(localized: "air_compose_parts_format", n)
            case .over(let n):
                return String(localized: "air_compose_chars_over_edit", n)
        }
    }

    // MARK: - A text to a group (docs/LONG-TEXTS.md 7.1 and 7.2)

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.2): a part of a message of a group that starts at the byte a ends past
    /// a + groupPartFloor: it is never cut shorter than 1030 bytes for a better place.
    static let groupPartFloor = 1029

    /// One message of a text to a group and its parts, in UTF-16 code units of the text: one part when the message fits
    /// one message of the group.
    struct GroupCut: Equatable {
        let range: Range<Int>
        let parts: [Range<Int>]
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): the messages a text to a group goes as, by section 2 (`ranges`: 4096
    /// units each, the first `headUnits` units, its head, in the first and counted in none), each in parts of at most
    /// `room` bytes (groupPartRanges), the head in the first part of the first. `room` is what one message of the group
    /// holds: 1372 bytes, and 1348 in a topic, whose block opens every part. The field passes 1372 while iOS sends in
    /// no topic, and must pass 1348 in a topic once it does (GRP-16). tools/long-texts/build_long_text_vectors.py
    /// (group_messages) is the same rule; LongTextVectorsTests holds the two together.
    static func groupMessages(of text: String, headUnits: Int, room: Int) -> [GroupCut] {
        let whole = text as NSString
        return ranges(of: text, headUnits: headUnits).enumerated().map { index, range in
            let message = whole.substring(with: NSRange(location: range.lowerBound, length: range.count))
            let parts = groupPartRanges(of: message, headUnits: index == 0 ? headUnits : 0, room: room)
            return GroupCut(range: range,
                            parts: parts.map { range.lowerBound + $0.lowerBound ..< range.lowerBound + $0.upperBound })
        }
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): where the parts of a text the field of a group put together lie in
    /// `composed`, in UTF-16 code units, in the order they go, each one message of the group of at most `room` bytes.
    /// `composed` is `body` with what opens it before the words, the header of a reply and the block of the members it
    /// mentions, in front of it, or `body` itself; that head is in the first part and counted in none. A `composed`
    /// that does not end with `body` has its head read from it (headUnits(of:)), as messages(ofComposed:body:) does.
    static func groupRows(ofComposed composed: String, body: String, room: Int) -> [Range<Int>] {
        return groupMessages(ofComposed: composed, body: body, room: room).flatMap { $0.parts }
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): the messages and parts of a text the field of a group put together,
    /// as groupRows reads its head: the text the field hands the group whole (GroupWholeSend).
    static func groupMessages(ofComposed composed: String, body: String, room: Int) -> [GroupCut] {
        let length = composed.utf16.count
        let bodyLength = body.utf16.count
        let endsWithBody = bodyLength > 0 && bodyLength <= length
            && composed.utf16.suffix(bodyLength).elementsEqual(body.utf16)
        let head = endsWithBody ? length - bodyLength : headUnits(of: composed)
        return groupMessages(of: composed, headUnits: head, room: room)
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): how many units open a text of ours to a group before its words, its
    /// head: the header of a reply and the block of the members it mentions, as they stand in the text
    /// (GroupMentionHelper.editableParts), else the header lines of a forward; 0 for none (GroupWholeSend.headOf on
    /// Android). A text sent from the field knows its words, and its head is what stands before them (groupRows).
    static func groupHead(of text: String) -> Int {
        let length = text.utf16.count
        let markup = GroupMentionHelper.editableParts(text).markup.utf16
        if !markup.isEmpty, markup.count <= length, text.utf16.starts(with: markup) {
            return markup.count
        }
        if let words = ForwardHeaders.parse(text)?.words, words.utf16.count < length {
            return length - words.utf16.count
        }
        return 0
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): the parts a text of ours that waited for the group whole goes as when
    /// it goes: one message, cut as 7.2 cuts it (groupPartRanges), its head (groupHead) whole in the first part while
    /// it holds fewer than 1372 bytes; none for an empty text. objcTox asks it as it sends the queue
    /// (OCTSubmanagerGroups.partsOfGroupText); GroupWholeSend.partsOf on Android. KHANDAQ (GRP-16,
    /// docs/DESIGN-group-topics.md 12.2 rules 2 to 4): a text of a topic is cut without its block, in the 1348 bytes a
    /// part has after it, and every part opens with the block as the text holds it; a block alone goes as it is.
    static func groupParts(ofWaiting text: String) -> [String] {
        let opening = ForumTopicWriting.block(openedBy: text)
        let words = (text as NSString).substring(from: (opening as NSString).length)
        guard !words.isEmpty else {
            return text.isEmpty ? [] : [text]
        }
        let whole = words as NSString
        let room = AirGroupComposeLimit.bytes - opening.utf8.count
        return groupPartRanges(of: words, headUnits: groupHead(of: words), room: room).map {
            opening + whole.substring(with: NSRange(location: $0.lowerBound, length: $0.count))
        }
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.2): where each part of one message of a group lies in it, in UTF-16 code
    /// units. The message is one part while it holds at most `room` bytes. Else a part that starts at the byte a ends
    /// at the last place q between two code points with a + groupPartFloor < q <= a + room, past the head in the first
    /// part, of the first kind that has one: the end of a run of white space with a line break in it, the end of a run
    /// of white space, a place between two whole characters, any place; with none, the first part is the head alone.
    /// The white space of a cut ends the part before it, so the parts put together are the message. The first
    /// `headUnits` units, the head, stay whole in the first part when they hold fewer than `room` bytes; a longer head
    /// is cut as the words are. The bytes are those toxcore gets: objcTox hands it the UTF-8 of the text (OCTTox
    /// groupSendMessage); a lone surrogate, which no text of the field holds, counts three.
    static func groupPartRanges(of message: String, headUnits: Int, room: Int) -> [Range<Int>] {
        precondition(room > groupPartFloor + 4, "a room of \(room) bytes leaves a part no place to end")
        let codeUnits = Array(message.utf16)
        let length = codeUnits.count
        guard length > 0 else {
            return []
        }
        // The byte where each code point starts, at its first unit; -1 at the second unit of a surrogate pair.
        var byteAt = [Int](repeating: 0, count: length + 1)
        var bytes = 0
        var i = 0
        while i < length {
            byteAt[i] = bytes
            let unit = codeUnits[i]
            if UTF16.isLeadSurrogate(unit), i + 1 < length, UTF16.isTrailSurrogate(codeUnits[i + 1]) {
                byteAt[i + 1] = -1
                bytes += 4
                i += 2
            }
            else {
                bytes += unit < 0x80 ? 1 : (unit < 0x800 ? 2 : 3)
                i += 1
            }
        }
        byteAt[length] = bytes
        guard bytes > room else {
            return [0 ..< length]
        }
        var head = max(0, min(headUnits, length))
        while head > 0 && byteAt[head] < 0 {
            head -= 1
        }
        if byteAt[head] >= room {
            // A head that leaves the first part no room is cut as the words are (7.1).
            head = 0
        }
        let clusters = Clusters(message)
        return codeUnits.withUnsafeBufferPointer { u -> [Range<Int>] in
            var parts: [Range<Int>] = []
            var start = 0
            while bytes - byteAt[start] > room {
                let end = groupPartEnd(u, byteAt, from: start, head: start == 0 ? head : 0, room: room,
                                       clusters: clusters)
                parts.append(start ..< end)
                start = end
            }
            parts.append(start ..< length)
            return parts
        }
    }

    /// Where the part of a group's message that starts at the unit `a` ends (docs/LONG-TEXTS.md 7.2): `head` is the
    /// units of the head the part holds whole, 0 for none, and `byteAt` the byte of each place (groupPartRanges).
    private static func groupPartEnd(_ u: UnsafeBufferPointer<UInt16>, _ byteAt: [Int], from a: Int, head: Int,
                                     room: Int, clusters: Clusters) -> Int {
        let low = max(byteAt[a] + groupPartFloor, byteAt[head])
        let high = byteAt[a] + room
        // The last place of the window, low < byte <= high: the message goes on past it.
        var top = a
        var next = a
        while next < u.count {
            next += byteAt[next + 1] < 0 ? 2 : 1
            if byteAt[next] > high {
                break
            }
            top = next
        }
        for paragraph in [true, false] {
            var q = top
            while q > a && byteAt[q] > low {
                if endsWhiteRun(u, from: a, at: q, paragraph: paragraph) {
                    return q
                }
                q = placeBefore(q, byteAt)
            }
        }
        var q = top
        while q > a && byteAt[q] > low {
            if !holdsTogether(u, at: q) && clusters.isBoundary(q) {
                return q
            }
            q = placeBefore(q, byteAt)
        }
        if top > a && byteAt[top] > low {
            return top
        }
        if a == 0 && head > 0 {
            // No place between the head and the end of its room: the head goes alone.
            return head
        }
        // Never: the window of any other part is at least five bytes wide, and no code point is longer than four.
        return a + (byteAt[a + 1] < 0 ? 2 : 1)
    }

    /// The place between two code points before `q`: `byteAt` holds -1 at the second unit of a surrogate pair.
    private static func placeBefore(_ q: Int, _ byteAt: [Int]) -> Int {
        return q >= 2 && byteAt[q - 1] < 0 ? q - 2 : q - 1
    }

    /// Whether a run of white space of the part that starts at the unit `start` ends at the unit `q`
    /// (docs/LONG-TEXTS.md 7.2): the unit before `q` is white space (2.1), the code point at `q` is neither white space
    /// nor one that belongs to the one before it, and, for a paragraph, a line break is in the run, within the part.
    private static func endsWhiteRun(_ u: UnsafeBufferPointer<UInt16>, from start: Int, at q: Int,
                                     paragraph: Bool) -> Bool {
        guard q > start, q < u.count, isWhiteSpace(u[q - 1]), !isWhiteSpace(u[q]), startsWell(u, at: q) else {
            return false
        }
        guard paragraph else {
            return true
        }
        var j = q - 1
        while j >= start && isWhiteSpace(u[j]) {
            if isLineBreak(u[j]) {
                return true
            }
            j -= 1
        }
        return false
    }

    // MARK: - The cut of 2.1

    /// A paragraph's end: LF, CR, U+2028, U+2029.
    static func isLineBreak(_ unit: UInt16) -> Bool {
        switch unit {
            case 0x000A, 0x000D, 0x2028, 0x2029:
                return true
            default:
                return false
        }
    }

    /// A space a cut may take: U+0020, a tab, U+3000; a no-break space is none.
    static func isSpace(_ unit: UInt16) -> Bool {
        switch unit {
            case 0x0020, 0x0009, 0x3000:
                return true
            default:
                return false
        }
    }

    /// A stop, which ends a sentence before white space.
    static func isStop(_ unit: UInt16) -> Bool {
        switch unit {
            case 0x0021, 0x002E, 0x003F, 0x061F, 0x06D4, 0x0964, 0x0965, 0x2026:
                return true
            default:
                return false
        }
    }

    /// A full stop, which ends a sentence whatever follows it.
    static func isFullStop(_ unit: UInt16) -> Bool {
        switch unit {
            case 0x3002, 0xFF01, 0xFF1F, 0xFF61:
                return true
            default:
                return false
        }
    }

    /// A closer, which may follow a stop at the end of a sentence.
    static func isCloser(_ unit: UInt16) -> Bool {
        switch unit {
            case 0x0022, 0x0027, 0x0029, 0x005D, 0x007D, 0x00BB, 0x2019, 0x201D, 0x3009, 0x300B, 0x300D, 0x300F, 0x3011,
                 0xFF09, 0xFF3D, 0xFF5D:
                return true
            default:
                return false
        }
    }

    private static let zeroWidthJoiner: UInt32 = 0x200D

    /// The end of the message whose counted part starts at `a`, and where the next one starts: the last line break, then
    /// the last end of a sentence, then the last space in (a + limit / 2, a + limit], else the last place between two
    /// whole characters in (a, a + limit], else between two code points.
    private static func bestCut(_ u: UnsafeBufferPointer<UInt16>, from a: Int, limit: Int,
                                clusters: Clusters) -> (end: Int, next: Int) {
        let end = a + limit
        let floor = a + limit / 2
        var i = end
        while i > floor {
            if isLineBreak(u[i]), let cut = atWhiteSpace(u, from: a, at: i) {
                return cut
            }
            i -= 1
        }
        i = end
        while i > floor {
            if let cut = afterSentence(u, from: a, at: i) {
                return cut
            }
            i -= 1
        }
        i = end
        while i > floor {
            if isSpace(u[i]), let cut = atWhiteSpace(u, from: a, at: i) {
                return cut
            }
            i -= 1
        }
        i = end
        while i > a {
            if !holdsTogether(u, at: i) && clusters.isBoundary(i) {
                return (i, i)
            }
            i -= 1
        }
        // One cluster longer than a message: between two code points.
        i = end
        while i > a {
            if !insideSurrogatePair(u, at: i) {
                return (i, i)
            }
            i -= 1
        }
        return (end, end)
    }

    /// A cut at the white space at `i`: the message ends before its run, the next one starts after it.
    private static func atWhiteSpace(_ u: UnsafeBufferPointer<UInt16>, from a: Int, at i: Int) -> (end: Int, next: Int)? {
        var end = i
        while end > a && isWhiteSpace(u[end - 1]) {
            end -= 1
        }
        let next = skipWhiteSpace(u, from: i)
        return end > a && startsWell(u, at: next) ? (end, next) : nil
    }

    /// A cut right after a sentence that ends at `p`: a run of stops and closers that holds a stop, before white space
    /// unless a full stop is in it. The run is looked for within the message, from `a`.
    private static func afterSentence(_ u: UnsafeBufferPointer<UInt16>, from a: Int,
                                      at p: Int) -> (end: Int, next: Int)? {
        guard isSentenceMark(u[p - 1]), !isSentenceMark(u[p]) else {
            return nil
        }
        var stop = false
        var full = false
        var j = p
        while j > a && isSentenceMark(u[j - 1]) {
            j -= 1
            stop = stop || isStop(u[j]) || isFullStop(u[j])
            full = full || isFullStop(u[j])
        }
        guard stop, full || isWhiteSpace(u[p]) else {
            return nil
        }
        let next = skipWhiteSpace(u, from: p)
        return startsWell(u, at: next) ? (p, next) : nil
    }

    /// Whether a message may start at `i`: never with a code point that belongs to the one before it.
    private static func startsWell(_ u: UnsafeBufferPointer<UInt16>, at i: Int) -> Bool {
        guard i < u.count else {
            return true
        }
        let first = codePoint(u, at: i)
        return first != zeroWidthJoiner && !extendsCluster(first)
    }

    /// Whether the code points on both sides of `i` stay in one message: a surrogate pair, CR LF, ZWJ with what is on
    /// both sides of it, a mark, a skin tone or a tag with the code point before it, and the two regional indicators of a
    /// flag, counted in pairs from the start of their run (2.2).
    private static func holdsTogether(_ u: UnsafeBufferPointer<UInt16>, at i: Int) -> Bool {
        guard i > 0, i < u.count else {
            return false
        }
        if insideSurrogatePair(u, at: i) {
            return true
        }
        let before = codePoint(u, before: i)
        let after = codePoint(u, at: i)
        if before == 0x000D && after == 0x000A {
            return true
        }
        if before == zeroWidthJoiner || after == zeroWidthJoiner || extendsCluster(after) {
            return true
        }
        guard isRegionalIndicator(before), isRegionalIndicator(after) else {
            return false
        }
        var count = 0
        var j = i
        while j > 0 && isRegionalIndicator(codePoint(u, before: j)) {
            count += 1
            j -= 2
        }
        return count % 2 == 1
    }

    private static func insideSurrogatePair(_ u: UnsafeBufferPointer<UInt16>, at i: Int) -> Bool {
        return i > 0 && i < u.count && UTF16.isLeadSurrogate(u[i - 1]) && UTF16.isTrailSurrogate(u[i])
    }

    private static func codePoint(_ u: UnsafeBufferPointer<UInt16>, at i: Int) -> UInt32 {
        if UTF16.isLeadSurrogate(u[i]), i + 1 < u.count, UTF16.isTrailSurrogate(u[i + 1]) {
            return 0x10000 + ((UInt32(u[i]) - 0xD800) << 10) + (UInt32(u[i + 1]) - 0xDC00)
        }
        return UInt32(u[i])
    }

    private static func codePoint(_ u: UnsafeBufferPointer<UInt16>, before i: Int) -> UInt32 {
        if UTF16.isTrailSurrogate(u[i - 1]), i >= 2, UTF16.isLeadSurrogate(u[i - 2]) {
            return 0x10000 + ((UInt32(u[i - 2]) - 0xD800) << 10) + (UInt32(u[i - 1]) - 0xDC00)
        }
        return UInt32(u[i - 1])
    }

    /// A code point that belongs to the one before it: a mark, a skin tone, a tag.
    private static func extendsCluster(_ codePoint: UInt32) -> Bool {
        if (0x1F3FB ... 0x1F3FF).contains(codePoint) || (0xE0020 ... 0xE007F).contains(codePoint) {
            return true
        }
        guard let scalar = Unicode.Scalar(codePoint) else {
            return false
        }
        switch scalar.properties.generalCategory {
            case .nonspacingMark, .spacingMark, .enclosingMark:
                return true
            default:
                return false
        }
    }

    private static func isRegionalIndicator(_ codePoint: UInt32) -> Bool {
        return (0x1F1E6 ... 0x1F1FF).contains(codePoint)
    }

    private static func isWhiteSpace(_ unit: UInt16) -> Bool {
        return isLineBreak(unit) || isSpace(unit)
    }

    private static func skipWhiteSpace(_ u: UnsafeBufferPointer<UInt16>, from i: Int) -> Int {
        var i = i
        while i < u.count && isWhiteSpace(u[i]) {
            i += 1
        }
        return i
    }

    private static func isSentenceMark(_ unit: UInt16) -> Bool {
        return isStop(unit) || isFullStop(unit) || isCloser(unit)
    }

    /// The places between two grapheme clusters of a text, as Swift's Character takes them, walked from its start only
    /// as far as a cut asks.
    private final class Clusters {
        private let text: String
        private var index: String.Index
        private var offset = 0
        private var boundaries: Set<Int> = [0]

        init(_ text: String) {
            self.text = text
            index = text.startIndex
        }

        func isBoundary(_ p: Int) -> Bool {
            while offset < p && index < text.endIndex {
                let next = text.index(after: index)
                offset += text.utf16.distance(from: index, to: next)
                index = next
                boundaries.insert(offset)
            }
            return boundaries.contains(p)
        }
    }
}

extension OCTSubmanagerObjects {
    /// KHANDAQ (task 50, docs/LONG-TEXTS.md section 5): `text` kept in Saved Messages as notes of up to 4096 characters,
    /// in order, cut as a message is (AirTextLimit), the head in the first. A text that is one note keeps `msgv3HashHex`.
    /// The notes kept: fewer when one could not be kept, and none after it.
    @discardableResult
    func addSavedNotes(_ text: String, msgv3HashHex: String? = nil, to chat: OCTChat) -> [OCTMessageAbstract] {
        let notes = AirTextLimit.messages(of: text)
        var kept: [OCTMessageAbstract] = []
        for note in notes {
            let message: OCTMessageAbstract? = notes.count == 1 && msgv3HashHex != nil
                ? addSavedTextMessage(note, msgv3HashHex: msgv3HashHex, to: chat)
                : addSavedTextMessage(note, to: chat)
            guard let message = message else {
                break
            }
            kept.append(message)
        }
        return kept
    }
}

enum AirKeyFormat {
    /// A key in groups of four, so two people can read it to each other: "7F3A 91C0 5D2E ...".
    static func groups(_ key: String, size: Int = 4) -> [String] {
        let characters = Array(key.uppercased().filter { !$0.isWhitespace })
        guard size > 0, !characters.isEmpty else {
            return []
        }
        return stride(from: 0, to: characters.count, by: size).map {
            String(characters[$0..<min($0 + size, characters.count)])
        }
    }

    /// The groups in lines of `perLine`, joined by spaces and line breaks.
    static func lines(_ key: String, perLine: Int = 4) -> String {
        let all = groups(key)
        guard perLine > 0 else {
            return all.joined(separator: " ")
        }
        return stride(from: 0, to: all.count, by: perLine).map {
            all[$0..<min($0 + perLine, all.count)].joined(separator: " ")
        }.joined(separator: "\n")
    }
}
