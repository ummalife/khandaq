// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import LocalAuthentication
import Security

/// Where the biometric copy of a slot is kept (5.1): a Keychain item under the system's biometrics in the app, memory in
/// the tests.
protocol LockBiometricStore {
    /// Whether there is a copy, asked without a prompt.
    var exists: Bool { get }
    /// The copy written; false when the Keychain refuses.
    func write(_ record: Data) -> Bool
    /// The copy, once the system's own prompt was answered. Blocks while the prompt is up: never on the main thread.
    func read(reason: String) -> LockBiometric.Read
    func delete()
}

/**
 KHANDAQ (task 18, I5; docs/DESIGN-spaces.md 5.1, 9.1): Face ID and Touch ID over the lock vault. The system's own
 mechanism: a Keychain item whose SecAccessControl has `.biometryCurrentSet`, for this device only, holds the copy of the
 target space's slot index and SK. Only a face or a finger the system knows releases it; Khandaq never sees or keeps
 either, and no boolean "authenticated" opens anything: what opens the lock is the SK the item gives back. A new
 enrolment makes the item unreadable, and the lock then asks for the PIN.

 The record is one size whatever space it opens (the slot index and SK), so the item says nothing about which one it is.
 The target is the main space; moving it to a second space comes with the second space (I9).
 */
enum LockBiometric {
    static let account = "khandaq_lock_bio_v1"
    static let magic = Data("KHQBIO1".utf8)
    static let version: UInt8 = 1
    /// The slot index and SK: one size for every space.
    static let plainSize = 1 + LockVault.keySize
    static let recordSize = magic.count + 1 + plainSize

    /// What a prompt gave.
    enum Read: Equatable {
        /// The record, the face or the finger known to the system.
        case opened(Data)
        /// Cancelled, or the PIN chosen instead: the keypad stays.
        case cancelled
        /// No copy, or one a new enrolment made unreadable: biometrics are off until turned on again.
        case gone
        /// The system did not let it out (too many tries, no biometrics now): the keypad stays.
        case failed
    }

    /// The record of an unlock slot, or nil for anything but slot 0 or 1 with a key of its size.
    static func record(_ slot: LockVault.Slot) -> Data? {
        guard slot.index == 0 || slot.index == 1, slot.sk.count == LockVault.keySize else {
            return nil
        }
        var record = magic
        record.append(version)
        record.append(UInt8(slot.index))
        record.append(slot.sk)
        return record
    }

    /// The unlock slot a record names, with its SK; nil for anything else.
    static func slot(_ record: Data) -> LockVault.Slot? {
        let bytes = [UInt8](record)
        guard bytes.count == recordSize, Data(bytes.prefix(magic.count)) == magic, bytes[magic.count] == version else {
            return nil
        }
        let index = Int(bytes[magic.count + 1])
        guard index == 0 || index == 1 else {
            return nil
        }
        return LockVault.Slot(index: index, kind: index == 0 ? LockVault.kindMain : LockVault.kindSecond, level: 1,
                              spaceId: Data(count: LockVault.spaceIdSize), sk: Data(bytes.suffix(LockVault.keySize)))
    }

    /// Whether the phone has Face ID or Touch ID enrolled and allowed for this app now.
    static var canUseBiometrics: Bool {
        var error: NSError?
        return LAContext().canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: &error)
    }
}

/// The copy in the Keychain of the app (not the group the notification extension reads), under `.biometryCurrentSet`.
struct KeychainBiometricStore: LockBiometricStore {
    /// Only a face or a finger enrolled when the copy was written releases it, on this device only, while unlocked.
    static let accessFlags: SecAccessControlCreateFlags = .biometryCurrentSet
    static let accessible = kSecAttrAccessibleWhenUnlockedThisDeviceOnly

    /// The item's account: the lock's, or one of a test's own.
    var account = LockBiometric.account

    private var query: [String: Any] {
        return [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: LockStateStore.service,
            kSecAttrAccount as String: account,
        ]
    }

    var exists: Bool {
        // The attributes of an item under access control are read without its prompt; its data is not.
        var found = query
        found[kSecReturnAttributes as String] = true
        found[kSecMatchLimit as String] = kSecMatchLimitOne
        let context = LAContext()
        context.interactionNotAllowed = true
        found[kSecUseAuthenticationContext as String] = context
        return SecItemCopyMatching(found as CFDictionary, nil) == errSecSuccess
    }

    func write(_ record: Data) -> Bool {
        delete()
        guard let access = SecAccessControlCreateWithFlags(nil, KeychainBiometricStore.accessible,
                                                           KeychainBiometricStore.accessFlags, nil) else {
            return false
        }
        var item = query
        item[kSecAttrAccessControl as String] = access
        item[kSecValueData as String] = record
        return SecItemAdd(item as CFDictionary, nil) == errSecSuccess
    }

    func read(reason: String) -> LockBiometric.Read {
        let context = LAContext()
        context.localizedReason = reason
        context.localizedFallbackTitle = String(localized: "air_lock_biometric_use_pin")
        var found = query
        found[kSecReturnData as String] = true
        found[kSecMatchLimit as String] = kSecMatchLimitOne
        found[kSecUseAuthenticationContext as String] = context
        var data: CFTypeRef?
        let status = SecItemCopyMatching(found as CFDictionary, &data)
        switch status {
            case errSecSuccess:
                guard let record = data as? Data else {
                    return .failed
                }
                return .opened(record)
            case errSecItemNotFound:
                return .gone
            case errSecUserCanceled:
                return .cancelled
            default:
                return .failed
        }
    }

    func delete() {
        SecItemDelete(query as CFDictionary)
    }
}
