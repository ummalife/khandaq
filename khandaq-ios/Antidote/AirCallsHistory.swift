// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (redesign v2, C07; the owner, 16.12.2026): the rows of the Calls tab, read from the call entries the
/// conversations already keep (OCTMessageCall, written by objcTox when a call with a person ends): nothing new is
/// stored and nothing is written. An entry says who, when it was written (the end of the call), whether it was
/// answered and how long it went, and who called: objcTox keeps the caller as the entry's sender, and a restored
/// backup keeps the side of its row, so on iOS the side is always known. It never says whether the call was a video
/// one, and a group's live video leaves no entry, so the tab says neither. The screen's query takes the entries of
/// conversations with a person, newest first, at most `maxRows`, less those past their auto-delete end
/// (AutoDeleteSweeper.shown); a second space keeps its calls in its own database. Plain values and no views, the same
/// rules as Android's AirCallHistory, pinned by AirCallsHistoryTests.
enum AirCallsHistoryRows {
    /// The most entries the tab reads, newest first.
    static let maxRows = 500

    enum Outcome: Equatable {
        /// Answered, with its length.
        case answered
        /// Theirs, not answered here.
        case missed
        /// Ours, not answered there.
        case noAnswer
    }

    /// The glyph before the words: a missed call apart, then which way the call went.
    enum Glyph: Equatable {
        case missed
        case incoming
        case outgoing
    }

    /// One row of the tab.
    struct Entry: Equatable {
        /// The message's identifier: entries of the same moment keep one order between reads by it.
        let id: String
        /// The conversation a tap opens.
        let chatId: String
        /// The person's key: the screen takes the name, the photo and the presence from the contact.
        let personKey: String
        /// When the entry was written: the end of the call.
        let date: Date
        /// Ours: we called.
        let outgoing: Bool
        let outcome: Outcome
        /// The length of an answered call in seconds; 0 for the other outcomes.
        let duration: TimeInterval
    }

    /// A day of the tab and its entries, newest first.
    struct Day: Equatable {
        /// The date of its first (newest) entry; `title` writes "Today", "Yesterday" or the date from it.
        let date: Date
        let entries: [Entry]
    }

    /// The row of a call entry as the store keeps it, nil where no person is left to name it.
    static func entry(id: String, chatId: String, personKey: String?, date: Date, call: OCTMessageCall,
                      outgoing: Bool) -> Entry? {
        guard let key = personKey, !key.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return nil
        }
        let answered = call.callEvent == .answered
        let outcome: Outcome = answered ? .answered : (outgoing ? .noAnswer : .missed)
        return Entry(id: id, chatId: chatId, personKey: key, date: date, outgoing: outgoing, outcome: outcome,
                     duration: answered ? call.callDuration : 0)
    }

    /// The rows of the tab, newest first, at most `maxRows`.
    static func rows(_ entries: [Entry]) -> [Entry] {
        let sorted = entries.sorted { first, second in
            if first.date != second.date {
                return first.date > second.date
            }
            return first.id > second.id
        }
        return Array(sorted.prefix(maxRows))
    }

    /// The rows by day, newest first: a day begins where a row is of another calendar day than the one above.
    static func days(_ rows: [Entry], calendar: Calendar = Calendar.current) -> [Day] {
        var days: [Day] = []
        var current: [Entry] = []
        var dayDate: Date?
        for entry in rows {
            if let shown = dayDate, calendar.isDate(shown, inSameDayAs: entry.date) {
                current.append(entry)
                continue
            }
            if let shown = dayDate {
                days.append(Day(date: shown, entries: current))
            }
            dayDate = entry.date
            current = [entry]
        }
        if let shown = dayDate {
            days.append(Day(date: shown, entries: current))
        }
        return days
    }

    /// The heading of a day, as the transcript marks its days: "Today", "Yesterday", or the date.
    static func title(of day: Day, now: Date = Date(), locale: Locale = AppLanguage.locale,
                      calendar: Calendar = Calendar.current) -> String {
        return AirDayMark.text(for: day.date, now: now, locale: locale, calendar: calendar)
    }

    static func glyph(_ entry: Entry) -> Glyph {
        if entry.outcome == .missed {
            return .missed
        }
        return entry.outgoing ? .outgoing : .incoming
    }

    /// A missed call is marked by its words and its glyph in the danger colour, never by the colour alone.
    static func danger(_ entry: Entry) -> Bool {
        return entry.outcome == .missed
    }

    /// The words of the line under the name: "Missed call", "No answer", "Incoming call", "Outgoing call".
    static func words(_ entry: Entry) -> String {
        switch entry.outcome {
            case .missed:
                return String(localized: "air_call_missed")
            case .noAnswer:
                return String(localized: "air_call_no_answer")
            case .answered:
                return String(localized: entry.outgoing ? "air_call_outgoing" : "air_call_incoming")
        }
    }

    /// The length of an answered call, "4:12" in the app's digits, as VoiceOver hears it, alone; nil for the other
    /// outcomes. The row shows it after the app's separator (lengthShown).
    static func length(_ entry: Entry) -> String? {
        guard entry.outcome == .answered else {
            return nil
        }
        return AirCallText.duration(entry.duration)
    }

    /// KHANDAQ (redesign v2, C07, W6; Android's AirCallsPage.lengthShown, d9edd7003): the length as the row shows it,
    /// after the words, as the kit writes a call ("Incoming call", the dot, "0:42"): the app's separator
    /// (ForwardHeaders.dot, Android's AirForward.DOT, the one of a forwarded name's group), its spaces the gap; nil
    /// where there is no length. KHANDAQ (19.12.2026, the RTL audit): a right-to-left mark first in a language written
    /// right to left: the label of the length holds no letter, so it ran left to right, the dot at its far end and the
    /// digits against the words; Android's TextView takes the direction of its layout.
    static func lengthShown(_ entry: Entry, rightToLeft: Bool = AppLanguage.isRightToLeft) -> String? {
        return length(entry).map { (rightToLeft ? "\u{200F}" : "") + ForwardHeaders.dot + $0 }
    }

    /// What VoiceOver says of a row, in reading order: the name isolated (docs/NAMES.md 6.2), the words, the length,
    /// the time; an empty part is left out.
    static func spoken(name: String?, words: String, length: String?, time: String,
                       join: SpokenJoin = .current) -> String {
        return [NameDisplay.spokenName(name), words, length ?? "", time]
            .filter { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
            .joined(separator: join.parts)
    }

    /// What the tab says while it has no entry.
    static func emptyText() -> String {
        return String(localized: "air_calls_empty")
    }
}
