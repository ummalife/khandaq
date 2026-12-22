// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

extension Notification.Name {
    static let khandaqProfileSettingsDidChange = Notification.Name("KhandaqProfileSettingsDidChange")
}

private struct Constants {
    static let UnlockPinCodeKey = "UnlockPinCodeKey"
    static let UseTouchIDKey = "UseTouchIDKey"
    static let LockTimeoutKey = "LockTimeoutKey"
    static let LockTimeoutChosenKey = "LockTimeoutChosenKey"
    static let AppearanceKey = "AppearanceKey"
    static let EmojiRecentsKey = "EmojiRecentsKey"
}

class ProfileSettings: NSObject, NSCoding {
    /// KHANDAQ (task 18, I4; docs/DESIGN-spaces.md 13.1, 14): the auto-lock intervals every client offers. The raw
    /// values are what the profile keeps; a build before reads one it does not know as Immediately, which locks sooner.
    enum LockTimeout: String {
        case Immediately
        case Minute1
        case Minute5
        case Minute15
        case Minute30
        case Hour1

        /// The interval kept: one of the list, or one of the builds before that it lacks (30 seconds, 2 minutes) as
        /// the next shorter one, so a lock never comes later than the person chose (F16).
        static func kept(_ raw: String?) -> LockTimeout {
            switch raw {
                case "Seconds30":
                    return .Immediately
                case "Minute2":
                    return .Minute1
                default:
                    return raw.flatMap { LockTimeout(rawValue: $0) } ?? .Immediately
            }
        }
    }

    /// Pin code used to unlock device.
    var unlockPinCode: String?

    /// Whether use Touch ID for unlocking Antidote.
    var useTouchID: Bool

    /// Time after which Antidote will be blocked in background.
    var lockTimeout: LockTimeout

    /// KHANDAQ (task 18, I4; DESIGN-spaces.md 13.1): whether the person picked the interval. A lock turned on for the
    /// first time locks after 1 minute; a picked interval stays. An interval kept by a build before other than the
    /// default was picked.
    var lockTimeoutChosen: Bool

    /// KHANDAQ (task 16): the appearance of the profile, its document as JSON (ThemeAppearance); nil
    /// until the profile first opens with this version.
    var appearance: String?

    /// KHANDAQ (C04, 22.12.2026; docs/DESIGN-emoji.md 5): the emoji picked last in the panel of the composer, the newest
    /// first (EmojiRecents). Kept here, in the profile's own database, so that each space has its own and nothing of
    /// them is in UserDefaults; Export profile's backup leaves them out.
    var emojiRecents: [String]

    required override init() {
        unlockPinCode = nil
        useTouchID = false
        lockTimeout = .Immediately
        lockTimeoutChosen = false
        appearance = nil
        emojiRecents = []

        super.init()
    }

    required init(coder aDecoder: NSCoder) {
        unlockPinCode = aDecoder.decodeObject(forKey: Constants.UnlockPinCodeKey) as? String
        useTouchID = aDecoder.decodeBool(forKey: Constants.UseTouchIDKey)

        let rawTimeout = aDecoder.decodeObject(forKey: Constants.LockTimeoutKey) as? String
        lockTimeout = LockTimeout.kept(rawTimeout)
        if aDecoder.containsValue(forKey: Constants.LockTimeoutChosenKey) {
            lockTimeoutChosen = aDecoder.decodeBool(forKey: Constants.LockTimeoutChosenKey)
        }
        else {
            lockTimeoutChosen = rawTimeout != nil && rawTimeout != LockTimeout.Immediately.rawValue
        }
        appearance = aDecoder.decodeObject(forKey: Constants.AppearanceKey) as? String
        emojiRecents = aDecoder.decodeObject(forKey: Constants.EmojiRecentsKey) as? [String] ?? []

        super.init()
    }

    func encode(with aCoder: NSCoder) {
        aCoder.encode(unlockPinCode, forKey: Constants.UnlockPinCodeKey)
        aCoder.encode(useTouchID, forKey: Constants.UseTouchIDKey)
        aCoder.encode(lockTimeout.rawValue, forKey: Constants.LockTimeoutKey)
        aCoder.encode(lockTimeoutChosen, forKey: Constants.LockTimeoutChosenKey)
        aCoder.encode(appearance, forKey: Constants.AppearanceKey)
        aCoder.encode(emojiRecents, forKey: Constants.EmojiRecentsKey)
    }
}
