// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (13.12.2026, docs/MESSAGE-TIME-AND-EDITS.md section 2, MSG-31): a time of day of a message, on the clock of
/// the system and in the app's language: the hour and the minutes, never the seconds.
enum MessageClock {
    /// KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md section 2.4): the one moment a message is dated by, wherever
    /// its time is shown (the bubble, the row of the list of chats) and in the head of a reply to it: ours when we sent
    /// it; another's when it says it was sent (`sent`: the msgV3 trailer of a text to a person, the record of a group's
    /// history), never later than it came here (`arrived`); when it came, for one that says no such time. 0 or less for
    /// a time not known. KHANDAQ (MSG-47, version 11): a row is dated by objcTox (OCTMessageAbstract shownDateInterval),
    /// which keeps this rule and dates a text of a person that stands where it came never more than 2 s before it came;
    /// the head of a reply to a text of a person carries its second (replyDateInterval).
    static func shownInterval(ours: Bool, sent: TimeInterval, arrived: TimeInterval) -> TimeInterval {
        let sent = max(0, sent)
        let came = max(0, arrived)
        if ours || came == 0 {
            return sent > 0 ? sent : came
        }
        return sent > 0 ? min(sent, came) : came
    }

    /// Whether the system's clock is of 24 hours: the template j of `system`, which carries the phone's 24-Hour Time
    /// switch (Locale.current); not the app's language, which knows nothing of the switch.
    static func twentyFourHours(system: Locale = Locale.current) -> Bool {
        guard let pattern = DateFormatter.dateFormat(fromTemplate: "j", options: 0, locale: system) else {
            return true
        }
        return !writesTwelveHourClock(pattern)
    }

    /// Whether a date pattern writes the hour of a 12-hour clock (h or K) outside its quoted words: fr-CA writes
    /// "HH 'h'", a clock of 24 hours.
    static func writesTwelveHourClock(_ pattern: String) -> Bool {
        var quoted = false
        for character in pattern {
            if character == "'" {
                quoted.toggle()
            }
            else if !quoted && (character == "h" || character == "K") {
                return true
            }
        }
        return false
    }

    /// The skeleton of the clock (section 2.2): the hour of 24 and the minutes, or the hour of 12 and the minutes.
    static func skeleton(twentyFourHours: Bool) -> String {
        return twentyFourHours ? "Hm" : "hm"
    }

    /// A formatter of a time of day in `language`, the app's, on the clock given, the system's by default.
    static func formatter(language: Locale = AppLanguage.locale,
                          twentyFourHours: Bool = MessageClock.twentyFourHours()) -> DateFormatter {
        let formatter = DateFormatter()
        formatter.locale = language
        formatter.setLocalizedDateFormatFromTemplate(skeleton(twentyFourHours: twentyFourHours))
        return formatter
    }
}

extension DateFormatter {
    enum FormatterType {
        case time
        case dateAndTime
        case relativeDate
        case relativeDateAndTime
    }

    convenience init(type: FormatterType) {
        self.init()

        // KHANDAQ (UX-1, CNT-10): the time too, so that its digits are those of the app's language; with the phone's
        // locale an English Khandaq on an Arabic phone wrote "١٨:٠٥", and an Arabic one in some regions "18:05".
        locale = AppLanguage.locale

        switch type {
            case .time:
                // KHANDAQ (13.12.2026, docs/MESSAGE-TIME-AND-EDITS.md section 2, MSG-31): the hour and the minutes on
                // the system's clock, 12 or 24 hours, by the pattern of the app's language; it wrote "H:mm" on every
                // phone, an American one set to 12 hours too.
                let clock = MessageClock.skeleton(twentyFourHours: MessageClock.twentyFourHours())
                setLocalizedDateFormatFromTemplate(clock)
            case .dateAndTime:
                dateStyle = .short
                timeStyle = .short
                doesRelativeDateFormatting = false
            case .relativeDate:
                dateStyle = .short
                timeStyle = .none
                doesRelativeDateFormatting = true
            case .relativeDateAndTime:
                dateStyle = .short
                timeStyle = .short
                doesRelativeDateFormatting = true
        }
    }

    /// KHANDAQ (09.12.2026, docs/APP-LANGUAGES.md 9): `date` as the formatter writes it, our own words for today and
    /// yesterday (air_day_today, air_day_yesterday) in place of Foundation's where the locale has no relative words of
    /// its own (`hasRelativeDays`): Foundation writes them in English, as the root locale does, for Punjabi in Shahmukhi
    /// (pa_Arab: "today", "yesterday ۲:۰۲"). There the time stays where the locale puts it, and another day is the
    /// date without words. The words are those of the language of the formatter's locale, the app's (AppLanguage.locale);
    /// a formatter that is not relative, and a locale with words of its own, write as before.
    func relativeString(from date: Date, now: Date = Date()) -> String {
        guard doesRelativeDateFormatting, !DateFormatter.hasRelativeDays(locale) else {
            return string(from: date)
        }
        var calendar: Calendar = self.calendar
        calendar.timeZone = timeZone
        var key: String?
        if calendar.isDate(date, inSameDayAs: now) {
            key = "air_day_today"
        }
        else if let yesterday = calendar.date(byAdding: .day, value: -1, to: now), calendar.isDate(date, inSameDayAs: yesterday) {
            key = "air_day_yesterday"
        }
        // A copy, so that a formatter kept by a screen keeps its settings.
        guard let plain = copy() as? DateFormatter else {
            return string(from: date)
        }
        plain.doesRelativeDateFormatting = false
        let written = plain.string(from: date)
        guard let found = key else {
            return written
        }
        let word = AppStrings.string(found, language: DateFormatter.language(of: locale))
        guard timeStyle != .none else {
            return word
        }
        plain.timeStyle = .none
        let day = plain.string(from: date)
        if !day.isEmpty, let range = written.range(of: day) {
            return written.replacingCharacters(in: range, with: word)
        }
        plain.dateStyle = .none
        plain.timeStyle = timeStyle
        return word + " " + plain.string(from: date)
    }

    /// Whether `locale` has words of its own for today and yesterday in a relative date. A locale whose data has none
    /// writes those of the root locale, the English "today" and "yesterday", so its words equal English's (case aside);
    /// English has them. Found by the locale, not by a list of languages: a language added later is covered too.
    static func hasRelativeDays(_ locale: Locale) -> Bool {
        let language = NSLocale.components(fromLocaleIdentifier: locale.identifier)[NSLocale.Key.languageCode.rawValue]
        guard language != AppStrings.english else {
            return true
        }
        relativeDaysLock.lock()
        defer {
            relativeDaysLock.unlock()
        }
        if let known = relativeDays[locale.identifier] {
            return known
        }
        let words = relativeDayWords(locale)
        let has = words != relativeDayWords(Locale(identifier: AppStrings.english)) && words != relativeDayWords(Locale(identifier: ""))
        relativeDays[locale.identifier] = has
        return has
    }

    private static let relativeDaysLock = NSLock()
    private static var relativeDays: [String: Bool] = [:]

    /// The words for today and yesterday a relative formatter of `locale` writes, in lower case.
    private static func relativeDayWords(_ locale: Locale) -> [String] {
        let formatter = DateFormatter()
        formatter.locale = locale
        formatter.timeZone = TimeZone(identifier: "UTC")
        formatter.dateStyle = .medium
        formatter.timeStyle = .none
        formatter.doesRelativeDateFormatting = true
        let now = Date()
        return [now, now.addingTimeInterval(-86400)].map { formatter.string(from: $0).lowercased() }
    }

    /// The language of the set `locale` is of, as iOS names it ("pa-Arab" for pa-Arab_US@numbers=arabext); English for
    /// another (AppStrings.systemLanguage over its language, script and region).
    private static func language(of locale: Locale) -> String {
        let components = NSLocale.components(fromLocaleIdentifier: locale.identifier)
        let tag = [NSLocale.Key.languageCode, .scriptCode, .countryCode].compactMap { components[$0.rawValue] }
            .joined(separator: "-")
        return AppStrings.systemLanguage([tag], offered: AppLanguageList.codes)
    }
}
