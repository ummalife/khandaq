// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Darwin
import Foundation
import Security

/// Where the copy of lock/state is kept (section 6): the Keychain in the app, memory in the tests.
protocol LockCopyStore {
    func read() -> Data?
    func write(_ data: Data)
    func delete()
}

/**
 KHANDAQ (task 18, I3; docs/DESIGN-spaces.md 6, 14): lock/state on iOS. The record is `Application Support/lock/state`,
 beside the vault, with an HMAC under a Keychain key that needs no PIN; the copy of n, the end of the wait and the
 running time written last is a Keychain item for this device only. The larger n and end of the wait and the smaller
 running time are used, and a record that fails its HMAC counts as n = 5 (LockTries).

 The counters of the builds before (KeychainManager's failed attempts and the end of their lockout) are carried into
 the first record once, and go when it is written (14).
 */
final class LockStateStore {
    static let service = "org.khandaq.lock"
    static let keyAccount = "khandaq_lock_state_v1"
    static let copyAccount = "khandaq_lock_state_copy_v1"

    /// n and what was left of the wait, in seconds, as the builds before the vault kept them.
    typealias Legacy = (n: Int, waitLeft: Int64)

    let recordURL: URL
    let copy: LockCopyStore
    let signer: (Data) -> Data?
    let eraseOn: Bool
    /// The counters of the builds before; nil when there are none.
    var legacy: (() -> Legacy?)?
    /// Called once the counters of the builds before are in a record written.
    var legacyTaken: (() -> Void)?

    private var legacyInLock = false

    init(recordURL: URL, copy: LockCopyStore, signer: @escaping (Data) -> Data?, eraseOn: Bool) {
        self.recordURL = recordURL
        self.copy = copy
        self.signer = signer
        self.eraseOn = eraseOn
    }

    /// The store of this app: the record beside the vault, the copy and the HMAC key in the Keychain.
    static func app(eraseOn: Bool) -> LockStateStore {
        let store = LockStateStore(recordURL: LockSession.lockFolder().appendingPathComponent("state"),
                                   copy: KeychainLockCopy(), signer: keychainSigner, eraseOn: eraseOn)
        store.legacy = {
            let keychain = KeychainManager()
            let failed = keychain.failedPinAttemptsNumber ?? 0
            let lockedUntil = keychain.pinLockedUntil.map { Int64($0) } ?? 0
            let left = min(max(0, lockedUntil - Int64(Date().timeIntervalSince1970)), LockTries.longWait)
            guard failed > 0 || left > 0 else {
                return nil
            }
            // The old screen counted ten to a batch; the attempts of the batch are the wrong tries in a row.
            return (n: failed % 10, waitLeft: left)
        }
        store.legacyTaken = {
            let keychain = KeychainManager()
            keychain.failedPinAttemptsNumber = nil
            keychain.pinLockedUntil = nil
        }
        return store
    }

    /// The wrong tries as they were kept: a fresh count when nothing was, n = 5 for a record that fails.
    func load() -> LockTries.Lock {
        let stored = try? Data(contentsOf: recordURL)
        let copied = copy.read()
        if stored == nil && copied == nil {
            var lock = LockTries.Lock(eraseOn: eraseOn)
            if let old = legacy?() {
                // The running clock of a fresh count starts at 0, so the rest of the old wait ends at that.
                lock.tries.n = old.n
                lock.tries.until = old.waitLeft
                legacyInLock = true
            }
            return lock
        }
        var lock: LockTries.Lock
        var recordRead = false
        if let stored = stored, let read = LockTries.deserialize(stored, signer: signer, eraseOn: eraseOn) {
            lock = read
            recordRead = true
        } else {
            // No record beside a copy, or one that fails its HMAC: n = 5 (section 6).
            lock = LockTries.failedRecord(eraseOn: eraseOn)
        }
        if let copied = copied {
            _ = LockTries.takeCopy(copied, into: &lock, recordRead: recordRead)
        }
        return lock
    }

    /// The record and its copy written; false when the record could not be.
    @discardableResult
    func save(_ lock: LockTries.Lock) -> Bool {
        guard let bytes = LockTries.serialize(lock, signer: signer) else {
            return false
        }
        let folder = recordURL.deletingLastPathComponent()
        do {
            // Readable from the first unlock on, so a read never takes a record kept from the app for a failed one; it
            // holds no secret, and its HMAC makes it tamper-evident.
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true,
                                                    attributes: [.protectionKey: FileProtectionType.complete])
            try bytes.write(to: recordURL, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        } catch {
            return false
        }
        copy.write(LockTries.copyBytes(lock))
        if legacyInLock {
            legacyInLock = false
            legacyTaken?()
        }
        return true
    }

    /// Both taken away: Erase everything, and turning the lock off.
    func delete() {
        try? FileManager.default.removeItem(at: recordURL)
        copy.delete()
    }

    // MARK: - The clocks (section 6)

    /// The boot of this phone: kern.bootsessionuuid, new at every start (kern.boottime moves with the wall clock).
    static func bootId() -> String {
        var size = 0
        guard sysctlbyname("kern.bootsessionuuid", nil, &size, nil, 0) == 0, size > 0 else {
            return "boot-unknown"
        }
        var buffer = [CChar](repeating: 0, count: size)
        guard sysctlbyname("kern.bootsessionuuid", &buffer, &size, nil, 0) == 0 else {
            return "boot-unknown"
        }
        return "boot-" + String(cString: buffer)
    }

    /// The monotonic time of this boot in seconds, sleep included (mach_continuous_time).
    static func monotonicSeconds() -> Int64 {
        return Int64(PinLockMoment.continuousSeconds())
    }

    // MARK: - The Keychain

    /// HMAC-SHA256 under a Keychain key that needs no PIN, made at the first use. A key made again (the Keychain lost
    /// it) makes the record before it fail, which counts as n = 5: a wait at most, never the lock.
    static let keychainSigner: (Data) -> Data? = { body in
        guard let key = keychainKey() else {
            return nil
        }
        return Data(HMAC<SHA256>.authenticationCode(for: body, using: SymmetricKey(data: key)))
    }

    private static func keychainKey() -> Data? {
        if let found = KeychainLockCopy.item(account: keyAccount) {
            return found
        }
        var key = Data(count: 32)
        let made = key.withUnsafeMutableBytes { SecRandomCopyBytes(kSecRandomDefault, 32, $0.baseAddress!) }
        guard made == errSecSuccess, KeychainLockCopy.store(key, account: keyAccount) else {
            return nil
        }
        return key
    }
}

/// The copy of lock/state as a Keychain item of this device only (section 6).
struct KeychainLockCopy: LockCopyStore {
    func read() -> Data? {
        return KeychainLockCopy.item(account: LockStateStore.copyAccount)
    }

    func write(_ data: Data) {
        KeychainLockCopy.store(data, account: LockStateStore.copyAccount)
    }

    func delete() {
        KeychainLockCopy.remove(account: LockStateStore.copyAccount)
    }

    static func item(account: String) -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: LockStateStore.service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var found: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &found) == errSecSuccess else {
            return nil
        }
        return found as? Data
    }

    @discardableResult
    static func store(_ data: Data, account: String) -> Bool {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: LockStateStore.service,
            kSecAttrAccount as String: account,
        ]
        let update: [String: Any] = [kSecValueData as String: data]
        if SecItemUpdate(query as CFDictionary, update as CFDictionary) == errSecSuccess {
            return true
        }
        var item = query
        item[kSecValueData as String] = data
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(item as CFDictionary, nil) == errSecSuccess
    }

    static func remove(account: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: LockStateStore.service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(query as CFDictionary)
    }
}

/**
 KHANDAQ (SEC-01; docs/DESIGN-spaces.md 6, 13.1): Erase after 10 wrong tries, a setting of the device and not of a space
 (the lock screen cannot know whose PIN is being guessed), off by default, as Android's PREF_ERASE_AFTER_TEN and the
 desktop's lock erase setting. LockSession.app reads it at every try; Erase everything takes it with the app's defaults.
 */
enum LockEraseAfterTen {
    static let key = "lock/erase-after-ten"
    /// Where it is kept: the app's defaults; a test gives a suite of its own.
    static var defaults = UserDefaults.standard

    static var isOn: Bool {
        get {
            return defaults.bool(forKey: key)
        }
        set {
            defaults.set(newValue, forKey: key)
        }
    }
}
