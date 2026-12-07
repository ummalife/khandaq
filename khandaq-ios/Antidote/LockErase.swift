// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import Security

extension Notification.Name {
    /// KHANDAQ (task 18, I11): Erase everything was held in the settings; the running session closes and erases.
    static let khandaqEraseEverything = Notification.Name("KhandaqEraseEverything")
}

/**
 KHANDAQ (task 18, I11; docs/DESIGN-spaces.md 11, 13.3): Erase everything on iOS, as the desktop's LockErase (D10). The
 lock is the device's, so the erase is the device's: every profile with its chats, contacts, files, wallpapers and
 settings, the keys this device kept for them, the lock, the push identity and previews, the app's settings, caches and
 the share inbox.

 `begin` writes a marker, then takes the lock away (the vault, key.bin, the binding, the biometric copy, the wrong
 tries): from there nothing opens a profile with a PIN. `finish` erases the rest, the marker last; a start that finds the
 marker finishes again before anything reads a profile, whatever stopped the erase before.

 Every place is given, so that the tests erase folders of their own and never the app they run in.
 */
struct LockErase {
    /// Documents: the profiles (saves) and anything else the app put there.
    let documents: URL
    /// Application Support: the lock, and the app's own data.
    let support: URL
    let caches: URL
    let temporary: URL
    /// The app group's container: the share inbox. Nil in the tests.
    let shared: URL?
    /// The app's defaults; nil in the tests.
    let defaultsDomain: String?
    let keychain: KeychainManager
    /// The push previews' keys and records (objcTox); off in the tests.
    let resetsPush: Bool

    /// The erase of this app.
    static var app: LockErase {
        let manager = FileManager.default
        return LockErase(documents: manager.urls(for: .documentDirectory, in: .userDomainMask)[0],
                         support: manager.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0],
                         caches: manager.urls(for: .cachesDirectory, in: .userDomainMask)[0],
                         temporary: manager.temporaryDirectory,
                         shared: ShareInboxStorage.containerURL(),
                         defaultsDomain: Bundle.main.bundleIdentifier,
                         keychain: KeychainManager(),
                         resetsPush: true)
    }

    var markerURL: URL {
        return support.appendingPathComponent("erase-pending")
    }

    /// An erase was begun and is not finished.
    var pending: Bool {
        return FileManager.default.fileExists(atPath: markerURL.path)
    }

    /// The marker, then the lock. False when the marker cannot be written: then nothing was taken.
    func begin(_ session: LockSession) -> Bool {
        do {
            try FileManager.default.createDirectory(at: support, withIntermediateDirectories: true, attributes: nil)
            try Data().write(to: markerURL, options: .atomic)
        } catch {
            return false
        }
        session.remove()
        LockLevelTwo.drop()
        return true
    }

    /**
     Everything else, the marker last: the keys of the profiles made without a password (named by their folders, so
     read before the folders go), the stored password, the folders, the push previews, the share inbox, the defaults, the
     caches. True when nothing was left; what could not go keeps the marker, and the next start tries again.
     */
    @discardableResult
    func finish() -> Bool {
        let manager = FileManager.default
        // The folder of the profiles, as ProfileManager names it.
        let saves = documents.appendingPathComponent("saves", isDirectory: true)
        if let folders = try? manager.contentsOfDirectory(at: saves, includingPropertiesForKeys: nil) {
            for folder in folders {
                if let identifier = ProfileDeviceKey.identifier(profilePath: folder.path) {
                    keychain.setDeviceKey(nil, forIdentifier: identifier)
                }
            }
        }
        keychain.deleteActiveAccountData()
        if resetsPush {
            OCTPushPreview.resetAll()
        }
        var whole = true
        for root in [documents, caches, temporary] + [shared].compactMap({ $0 }) {
            whole = empty(root) && whole
        }
        // The lock's own folder and the rest of Application Support; the marker stays until the end.
        if let items = try? manager.contentsOfDirectory(at: support, includingPropertiesForKeys: nil) {
            for item in items where item.lastPathComponent != markerURL.lastPathComponent {
                do {
                    try manager.removeItem(at: item)
                } catch {
                    whole = false
                }
            }
        }
        if let domain = defaultsDomain {
            UserDefaults.standard.removePersistentDomain(forName: domain)
            UserDefaults.standard.synchronize()
        }
        if whole {
            try? manager.removeItem(at: markerURL)
        }
        return whole
    }

    /// The folder's contents removed, the folder kept; true when nothing is left.
    private func empty(_ root: URL) -> Bool {
        let manager = FileManager.default
        guard let items = try? manager.contentsOfDirectory(at: root, includingPropertiesForKeys: nil) else {
            return true
        }
        var whole = true
        for item in items {
            do {
                try manager.removeItem(at: item)
            } catch {
                whole = false
            }
        }
        return whole
    }
}
