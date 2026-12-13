// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 31, docs/AUTO-DELETE.md sections 1, 5 and 9): the words of auto-delete on iOS: a period's name by the
/// largest unit that measures it (OCTAutoDelete.name), in the plural forms and digits of the app's language; the time
/// left for the line under the menu; the service lines of a change; what a screen reader says of the header's timer.
enum AutoDeleteWords {
    /// A predicate's words for a service line of a timer (OCTAutoDeleteBook: its payload begins with the key of the
    /// line): such a line shows in a group whose notices of members are hidden, as it is not one of them.
    static let lineFormat = "messageText.groupSystemPayload BEGINSWITH '{\"autoDelete\"'"

    /// "Off", "1 hour", "6 hours", "2 days", "1 week", "2 months", "1 year".
    static func name(_ seconds: Int64) -> String {
        return words(OCTAutoDelete.name(period: seconds))
    }

    static func words(_ name: OCTAutoDeleteName) -> String {
        let count = Int(min(Int64(Int32.max), name.count))
        switch name.unit {
            case "off":
                return String(localized: "air_autodelete_off")
            case "year":
                return String(localized: "air_autodelete_year")
            case "month":
                return String(localized: "air_autodelete_months", count)
            case "week":
                return String(localized: "air_autodelete_weeks", count)
            case "day":
                return String(localized: "air_autodelete_days", count)
            case "hour":
                return String(localized: "air_autodelete_hours", count)
            default:
                return String(localized: "air_autodelete_minutes", count)
        }
    }

    /// The line under the menu of a message with an end: "Deletes in 6 days", the time left when the menu opens.
    static func remaining(expiresMs: Int64, now: Date = Date()) -> String {
        let left = OCTAutoDelete.remaining(until: expiresMs, now: Int64(now.timeIntervalSince1970 * 1000))
        return String(localized: "air_autodelete_remaining", words(left))
    }

    /// The line under the menu of a message (section 9 rule 4): "Deletes in 6 days" for a message with an end still
    /// ahead, in every chat, ours and theirs; nil for one without.
    static func menuLine(of message: OCTMessageAbstract, now: Date = Date()) -> String? {
        guard !message.isInvalidated, message.autoDeleteExpires > 0,
              !AutoDeleteSweeper.isHidden(message, now: now) else {
            return nil
        }
        return remaining(expiresMs: message.autoDeleteExpires, now: now)
    }

    /// What a screen reader says of the small timer of a chat's header: "Auto-delete: 1 week".
    static func spoken(_ seconds: Int64) -> String {
        return String(localized: "air_autodelete_spoken", name(seconds))
    }

    /// The key of the words of a service line (sections 5.1 rule 8 and 5.2 rule 3), and whether they name the person.
    private static func key(of line: String) -> (key: String, namesPerson: Bool, hasPeriod: Bool) {
        switch line {
            case kOCTAutoDeleteLineOurOff:
                return ("air_autodelete_line_our_off", false, false)
            case kOCTAutoDeleteLineOurDefault:
                return ("air_autodelete_line_our_default", false, true)
            case kOCTAutoDeleteLineTheirSet:
                return ("air_autodelete_line_their_set", true, true)
            case kOCTAutoDeleteLineTheirOff:
                return ("air_autodelete_line_their_off", true, false)
            case kOCTAutoDeleteLineTheirDefault:
                return ("air_autodelete_line_their_default", true, true)
            case kOCTAutoDeleteLineOwnSet:
                return ("air_autodelete_line_own_set", false, true)
            case kOCTAutoDeleteLineOwnOff:
                return ("air_autodelete_line_own_off", false, false)
            case kOCTAutoDeleteLineOwnDefault:
                return ("air_autodelete_line_own_default", false, true)
            default:
                return ("air_autodelete_line_our_set", false, true)
        }
    }

    /// The service line a row of a timer keeps (OCTAutoDeleteBook.linePayload), in the app's language now: the person
    /// by the name every screen gives them (OCTFriend.displayName, isolated as every name of a system line is), the
    /// period by its name. nil for any other row.
    static func systemLine(of message: OCTMessageAbstract) -> AirSystemLine? {
        guard let payload = OCTAutoDeleteBook.linePayload(of: message),
              let line = payload[kOCTAutoDeleteLinePayloadKey] as? String else {
            return nil
        }
        let period = (payload[kOCTAutoDeleteLinePeriodKey] as? NSNumber)?.int64Value ?? 0
        let chat = message.realm.flatMap { OCTChat.object(in: $0, forPrimaryKey: message.chatUniqueIdentifier) }
        let friend = chat?.isGroup == false ? chat?.friends.firstObject() as? OCTFriend : nil
        return systemLine(line, period: period, personName: friend?.displayName, personKey: friend?.publicKey)
    }

    /// `personName`: the name as it is shown, cleaned.
    static func systemLine(_ line: String, period: Int64, personName: String?, personKey: String?) -> AirSystemLine {
        let words = key(of: line)
        // The words as the app's language has them, placeholders and all: they are filled here.
        let format = NSLocalizedString(words.key, tableName: nil, bundle: Bundle.main, value: "", comment: "")
        // The period first, in the slot of a period: %1$@ (or %@) where the line names no person, %2$@ where it does.
        var template = format
        if words.hasPeriod {
            let periodName = name(period).replacingOccurrences(of: "%", with: "%%")
            let slot = words.namesPerson ? "%2$@" : (format.contains("%1$@") ? "%1$@" : "%@")
            template = format.replacingOccurrences(of: slot, with: periodName)
        }
        guard words.namesPerson else {
            return AirSystemLine.plain(template.replacingOccurrences(of: "%%", with: "%"))
        }
        let key = (personKey ?? "").uppercased()
        let shown = personName ?? ""
        if let made = AirSystemLine.make(template: template, members: [AirSystemLine.Member(name: shown, key: key)]) {
            return made
        }
        // A translation whose placeholders the template cannot take: its words as they format.
        return AirSystemLine.plain(words.hasPeriod ? String(format: format, shown, name(period)) : String(format: format, shown))
    }
}
