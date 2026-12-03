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
                return "clock"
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
    /// `countsAsUnread(i)` whether it is one the unread count counts, `id(i)` its id.
    init(count: Int,
         lastRead: TimeInterval,
         arrival: (Int) -> TimeInterval,
         countsAsUnread: (Int) -> Bool,
         id: (Int) -> String?) {
        let index = AirUnreadBand.index(count: count, lastRead: lastRead, arrival: arrival, countsAsUnread: countsAsUnread)
        self.init(messageId: index.flatMap(id), jumpIndex: index)
    }

    /// The band goes on the oldest message that counts as unread among those that came after `lastRead`,
    /// looking no further back than the first message that came before it: everything under the band is
    /// new. Nil when nothing new counts.
    static func index(count: Int,
                      lastRead: TimeInterval,
                      arrival: (Int) -> TimeInterval,
                      countsAsUnread: (Int) -> Bool) -> Int? {
        let readUntil = lastRead - creationLead
        var found: Int?
        for index in 0..<max(count, 0) {
            if arrival(index) <= readUntil {
                break
            }
            if countsAsUnread(index) {
                found = index
            }
        }
        return found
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

/// How the link to the person looks right now, for the mark beside the presence line and the path
/// picture in the dossier.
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

    var spokenText: String {
        switch self {
            case .direct:
                return String(localized: "air_link_direct")
            case .relay:
                return String(localized: "air_link_relay")
            case .none:
                return String(localized: "air_link_none")
        }
    }
}

enum AirPresenceLine {
    /// The quiet line under the header: "online since 9:40, direct", "offline for 25 minutes", "typing".
    /// `onlineSince` is when this device saw the person come online; without it the time is left out.
    static func text(reach: AirReach, onlineSince: Date?, isTyping: Bool, time: (Date) -> String) -> String {
        if isTyping && reach.isLive {
            return String(localized: "air_presence_typing")
        }
        switch reach {
            case .direct:
                if let since = onlineSince {
                    return String(localized: "air_presence_direct_since_format", time(since))
                }
                return String(localized: "air_presence_direct")
            case .relay:
                if let since = onlineSince {
                    return String(localized: "air_presence_relay_since_format", time(since))
                }
                return String(localized: "air_presence_relay")
            case .pending:
                return String(localized: "air_presence_pending")
            case .connecting:
                return String(localized: "air_reach_connecting")
            case .away(let seconds):
                return awayText(seconds: seconds)
            case .ownNode(let state):
                // KHANDAQ (UX-1, NET-01): the state of our own node, in the words of the Network screen.
                return AirNetworkReport(state: state).title
            case .group, .local:
                return ""
        }
    }

    /// Whether `text(reach:onlineSince:isTyping:time:)` already says how the person is reached: how the link
    /// runs while they are online, or offline, connecting or waiting, where there is no link. Only the typing
    /// line and the empty one of a group leave it out. The band reads the link after the line, and read it
    /// twice, "online since 3:20, direct link. direct link." (QA live 0.2.61).
    static func namesLink(reach: AirReach, isTyping: Bool) -> Bool {
        if isTyping && reach.isLive {
            return false
        }
        switch reach {
            case .direct, .relay, .pending, .connecting, .away, .ownNode:
                return true
            case .group, .local:
                return false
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

/// The line under the message field: what happens to a message sent now.
struct AirComposeHint: Equatable {
    enum Dot: Equatable {
        case live
        case transit
        case none
    }

    let text: String
    let dot: Dot

    /// `name` is the person's name as the header shows it, whole (inbox #80); `contactExists` is false once the
    /// contact was removed.
    static func make(isSaved: Bool, contactExists: Bool, name: String, reach: AirReach) -> AirComposeHint {
        if isSaved {
            return AirComposeHint(text: String(localized: "air_compose_hint_saved"), dot: .none)
        }
        guard contactExists else {
            return AirComposeHint(text: "", dot: .none)
        }
        if reach.isLive {
            return AirComposeHint(text: String(localized: "air_compose_hint_live_format", NameDisplay.isolate(name)), dot: .live)
        }
        return AirComposeHint(text: String(localized: "air_compose_hint_wait_format", NameDisplay.isolate(name)), dot: .transit)
    }

    /// KHANDAQ (inbox #81): the person is online in a group of yours while the link of the two of you is down
    /// (AirContactInGroup): the message waits for that link, and goes by itself once it is up.
    static func waitsForDirectLink(name: String) -> AirComposeHint {
        return AirComposeHint(text: String(localized: "air_compose_hint_wait_direct_format", NameDisplay.isolate(name)), dot: .transit)
    }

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

/// The 24 cells of the day strip. Each cell is a clock hour; it shows the most recent time that hour
/// came round, so the hours after now belong to yesterday and the strip always covers the last day.
struct AirDayStrip: Equatable {
    /// Index 0 is the hour from midnight to one o'clock.
    let online: [Bool]
    /// The current clock hour, outlined on the strip.
    let nowHour: Int

    var hasMarks: Bool {
        return online.contains(true)
    }

    /// `hours` holds the start of every hour the person was seen online, in seconds since 1970.
    static func make(hours: Set<Int>, now: Date, calendar: Calendar = Calendar.current) -> AirDayStrip {
        let nowHour = calendar.component(.hour, from: now)
        let today = calendar.startOfDay(for: now)
        var online = [Bool](repeating: false, count: 24)
        for hour in 0..<24 {
            let day = hour <= nowHour ? today : calendar.date(byAdding: .day, value: -1, to: today)
            guard let base = day, let start = calendar.date(bySettingHour: hour, minute: 0, second: 0, of: base) else {
                continue
            }
            online[hour] = hours.contains(Int(start.timeIntervalSince1970))
        }
        return AirDayStrip(online: online, nowHour: nowHour)
    }

    /// Runs of online hours as (from, to) on the clock: 7 to 9 is the hours 7 and 8.
    var ranges: [(from: Int, to: Int)] {
        var result: [(from: Int, to: Int)] = []
        var start: Int?
        for hour in 0...24 {
            let isOn = hour < 24 && online[hour]
            if isOn, start == nil {
                start = hour
            }
            else if !isOn, let from = start {
                result.append((from: from, to: hour))
                start = nil
            }
        }
        return result
    }

    /// What a screen reader says for the strip.
    func spokenText(locale: Locale, nowOnline: Bool) -> String {
        let parts = ranges.map { String(localized: "air_day_range_format", $0.from, $0.to) }
        var text: String
        if parts.isEmpty {
            text = String(localized: "air_day_a11y_none")
        }
        else {
            let formatter = ListFormatter()
            formatter.locale = locale
            text = String(localized: "air_day_a11y_format", formatter.string(from: parts) ?? parts.joined(separator: ", "))
        }
        if nowOnline {
            text += ". " + String(localized: "air_day_now_online")
        }
        return text
    }
}

/// When the person is usually online, from the last week of hourly marks: the longest run of clock
/// hours seen on the most days. Needs marks on at least two different days, or it would only repeat
/// the strip.
enum AirBestHours {
    static func find(hours: Set<Int>, now: Date, calendar: Calendar = Calendar.current) -> (from: Int, to: Int)? {
        let weekAgo = now.timeIntervalSince1970 - 7 * 86400
        var daysPerHour = [Set<Int>](repeating: Set<Int>(), count: 24)
        var allDays = Set<Int>()
        for start in hours where TimeInterval(start) >= weekAgo {
            let date = Date(timeIntervalSince1970: TimeInterval(start))
            let hour = calendar.component(.hour, from: date)
            let day = Int(calendar.startOfDay(for: date).timeIntervalSince1970)
            daysPerHour[hour].insert(day)
            allDays.insert(day)
        }
        guard allDays.count >= 2 else {
            return nil
        }
        let counts = daysPerHour.map { $0.count }
        guard let top = counts.max(), top >= 2 else {
            return nil
        }
        var best: (from: Int, to: Int)?
        var bestLength = 0
        var start: Int?
        for hour in 0...24 {
            let isTop = hour < 24 && counts[hour] == top
            if isTop, start == nil {
                start = hour
            }
            else if !isTop, let from = start {
                if hour - from > bestLength {
                    best = (from: from, to: hour)
                    bestLength = hour - from
                }
                start = nil
            }
        }
        // A person online almost all day has no "best time"; the strip says enough.
        guard let found = best, bestLength < 20 else {
            return nil
        }
        return found
    }
}
