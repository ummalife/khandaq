// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

extension Notification.Name {
    /// KHANDAQ (task 18, I9; DESIGN-spaces.md 13.3): Delete this space: its slots are gone; the session closes it.
    static let khandaqDeleteSecondSpace = Notification.Name("KhandaqDeleteSecondSpace")
}

/**
 KHANDAQ (task 18, I9; DESIGN-spaces.md 3.1, 5.4, 9.2, 13.3, F11): a second space made from the main one. Its slots
 first (its PIN and a recovery key; the main space's slots kept), then every earlier space's folder goes (F11: making
 one erases any other), its own folder is made, its profile secret drawn (32 random bytes, in hex: the password Tox
 encrypts its profile with) and sealed in its key.bin under its SK, and its settings start at the notification level
 Off (F9). Its Tox profile, a new Khandaq ID, is made when it first opens, as a new profile is. Off the main thread.
 */
enum SpaceCreation {
    /// The key UserDefaultsManager keeps the notification level under.
    static let notificationLevelKey = "user-info/notification-level"

    /// The recovery key of the new space, to show once; nil when spaces are off, the PIN is refused (weak or the main
    /// space's, 7.2), or the vault or a file refuses; then nothing of it is left.
    static func make(_ typed: String, session: LockSession, folders: SpaceFolders = .app,
                     primitives: LockVaultPrimitives = SodiumLockPrimitives()) -> Data? {
        guard LockSession.spacesOn, session.secondRefusal(typed) == nil,
              let made = session.makeSecond(typed) else {
            return nil
        }
        // Biometrics that opened the space this one replaces open nothing now (13.3: not moved to the main space).
        if SpaceBiometrics.targetIsSecond {
            session.dropBiometrics()
            SpaceBiometrics.targetIsSecond = false
        }
        folders.removeAll()
        let secret = Data(SpaceFolders.hex(primitives.random(LockVault.keySize)).utf8)
        guard let folder = folders.make(made.slot.spaceId),
              session.writeSecondSecret(made.slot, secret: secret, folders: folders),
              let settings = SpaceSettingsStore(folder: folder, spaceId: made.slot.spaceId,
                                                key: SpaceKeys.settings(made.slot.sk), primitives: primitives) else {
            _ = session.removeSecond()
            folders.removeAll()
            return nil
        }
        settings.setObject(NotifyLevel.off.rawValue, forKey: notificationLevelKey)
        settings.close()
        return made.recoveryKey
    }
}

/**
 KHANDAQ (task 18, I9; DESIGN-spaces.md 9.1, 8): which space biometrics open, for the rows of the Lock screen of each
 space: the copy in the Keychain says it only through the system's prompt. Kept as a setting of the device, since
 each space's row must say whether they open it; the limit of section 8: in the main space its own row says when they
 open the other one.
 */
enum SpaceBiometrics {
    static let targetKey = "user-info/biometric-target"

    static var targetIsSecond: Bool {
        get {
            return UserDefaults.standard.integer(forKey: targetKey) == 1
        }
        set {
            UserDefaults.standard.set(newValue ? 1 : 0, forKey: targetKey)
        }
    }
}
