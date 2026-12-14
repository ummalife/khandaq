// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

// KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): auto-delete in the profile backup (docs/PROFILE-BACKUP.md). A backup
// never holds a message that has ended when it is written. The line of a message with an end gains `expires` (Unix
// ms); the chat line of a person gains `autoDelete`, the kept changes oldest first, each {"period", "version", "at",
// "by", "default"} (`by` "me" or the person's key), the last the timer of the chat; the chat line of a group gains
// `autoDeleteOwn`, our own period there; the profile section gains `autoDeleteDefault`. A restore writes no message
// whose `expires` is past and says how many had ended; it writes the rest back as they were. A value that does not
// hold is left out, as an older reader leaves out a key it does not know (the rest of the backup is taken).

extension ProfileBackup {
    /// The most changes a person's line keeps (OCTAutoDeleteBook keeps the last 16).
    static var autoDeleteChangesMax: Int {
        return Int(kOCTAutoDeleteKeptChanges)
    }

    /// `autoDelete` of a person's chat line: the kept changes of what this device holds; nil when it holds none.
    static func autoDeleteLine(of held: OCTAutoDeleteHeld, friendKey: String) -> KQJSON? {
        guard held.timer.version > 0 else {
            return nil
        }
        // The changes taken, oldest first; the timer is the last of them (OCTAutoDeleteBook keeps it so). They are
        // read by key: the test bundle has a copy of objcTox of its own, so a cast to its class fails on them.
        let items: [KQJSON] = held.changes.suffix(autoDeleteChangesMax).compactMap { any in
            let change = any as AnyObject
            guard let version = (change.value(forKey: "version") as? NSNumber)?.int64Value,
                  let period = (change.value(forKey: "period") as? NSNumber)?.int64Value,
                  let at = (change.value(forKey: "atMs") as? NSNumber)?.int64Value,
                  let changer = (change.value(forKey: "changer") as? NSNumber)?.intValue,
                  changer == OCTAutoDeleteChanger.me.rawValue || changer == OCTAutoDeleteChanger.them.rawValue else {
                return nil
            }
            let by = changer == OCTAutoDeleteChanger.me.rawValue ? "me" : friendKey.uppercased()
            let byDefault = (change.value(forKey: "byDefault") as? NSNumber)?.boolValue ?? false
            return .object(KQJSONObject([("period", integer(period)), ("version", integer(version)),
                                         ("at", integer(at)), ("by", .string(by)), ("default", .bool(byDefault))]))
        }
        return items.isEmpty ? nil : .array(items)
    }

    /// What a person's `autoDelete` holds; nil for a value that does not hold (it is left out).
    static func autoDeleteHeld(from value: KQJSON?, friendKey: String) -> OCTAutoDeleteHeld? {
        guard case .array(let items)? = value, !items.isEmpty, items.count <= autoDeleteChangesMax else {
            return nil
        }
        var changes: [OCTAutoDeleteChange] = []
        for item in items {
            guard let object = item.object,
                  let period = wholeNumber(object["period"]), period == 0 || OCTAutoDelete.isValid(period: period),
                  let version = wholeNumber(object["version"]), version >= 1, version <= Int64(UInt32.max),
                  let at = wholeNumber(object["at"]), at >= 1, at <= safeInteger,
                  case .bool(let byDefault)? = object["default"],
                  let by = object["by"]?.string, by == "me" || by == friendKey.uppercased() else {
                return nil
            }
            changes.append(OCTAutoDeleteChange(version: version, period: period, atMs: at,
                                               changer: by == "me" ? .me : .them, byDefault: byDefault))
        }
        guard let last = changes.last else {
            return nil
        }
        let timer = OCTAutoDeleteTimer(period: last.period, version: last.version, changer: last.changer,
                                       atMs: last.atMs, byDefault: last.byDefault)
        return OCTAutoDeleteHeld(timer: timer, changes: changes, confirmed: nil)
    }

    /// A period of `autoDeleteOwn` or `autoDeleteDefault` (OCTAutoDelete.isValid(period:)); 0 for anything else.
    static func autoDeletePeriod(from value: KQJSON?) -> Int64 {
        return autoDeleteSetting(from: value) ?? 0
    }

    /// `autoDeleteOwn` or `autoDeleteDefault` as a reader keeps it: 0 (off) or a period; nil for a value that does not
    /// read (it is left out).
    static func autoDeleteSetting(from value: KQJSON?) -> Int64? {
        guard let seconds = wholeNumber(value), seconds == 0 || OCTAutoDelete.isValid(period: seconds) else {
            return nil
        }
        return seconds
    }

    /// `expires` of a message line, Unix ms; nil for none or one that does not hold.
    static func autoDeleteExpires(from value: KQJSON?) -> Int64? {
        guard let ms = wholeNumber(value), ms >= 1, ms <= safeInteger else {
            return nil
        }
        return ms
    }

    /// A whole number of JSON within the safe integers; nil for anything else.
    private static func wholeNumber(_ value: KQJSON?) -> Int64? {
        guard case .number(let number, _)? = value, number.isFinite, number.rounded(.towardZero) == number,
              abs(number) <= Double(safeInteger) else {
            return nil
        }
        return Int64(number)
    }
}
