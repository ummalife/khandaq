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
    static let AppearanceKey = "AppearanceKey"
}

class ProfileSettings: NSObject, NSCoding {
    enum LockTimeout: String {
        case Immediately
        case Seconds30
        case Minute1
        case Minute2
        case Minute5
    }

    /// Pin code used to unlock device.
    var unlockPinCode: String?

    /// Whether use Touch ID for unlocking Antidote.
    var useTouchID: Bool

    /// Time after which Antidote will be blocked in background.
    var lockTimeout: LockTimeout

    /// KHANDAQ (task 16): the appearance of the profile, its document as JSON (ThemeAppearance); nil
    /// until the profile first opens with this version.
    var appearance: String?

    required override init() {
        unlockPinCode = nil
        useTouchID = false
        lockTimeout = .Immediately
        appearance = nil

        super.init()
    }

    required init(coder aDecoder: NSCoder) {
        unlockPinCode = aDecoder.decodeObject(forKey: Constants.UnlockPinCodeKey) as? String
        useTouchID = aDecoder.decodeBool(forKey: Constants.UseTouchIDKey)

        if let rawTimeout = aDecoder.decodeObject(forKey: Constants.LockTimeoutKey) as? String {
            lockTimeout = LockTimeout(rawValue: rawTimeout) ?? .Immediately
        }
        else {
            lockTimeout = .Immediately
        }
        appearance = aDecoder.decodeObject(forKey: Constants.AppearanceKey) as? String

        super.init()
    }

    func encode(with aCoder: NSCoder) {
        aCoder.encode(unlockPinCode, forKey: Constants.UnlockPinCodeKey)
        aCoder.encode(useTouchID, forKey: Constants.UseTouchIDKey)
        aCoder.encode(lockTimeout.rawValue, forKey: Constants.LockTimeoutKey)
        aCoder.encode(appearance, forKey: Constants.AppearanceKey)
    }
}
