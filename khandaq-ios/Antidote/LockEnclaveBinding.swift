// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Foundation
import Security

/**
 KHANDAQ (task 18, I2; docs/DESIGN-spaces.md 5.1, 5.3): the binding of the lock vault on iOS. Every guess at a copied
 vault costs one key agreement inside this phone's Secure Enclave, and none anywhere else:

     s = HKDF(X, info "khandaq lock p256 v1") read as a P-256 scalar (reduced mod n; zero is replaced by 1)
     P = s * G
     Z = ECDH(Secure Enclave key, P)
     Y = HKDF(X || Z, info "khandaq lock bind v1")

 The key, a Secure Enclave P-256 key-agreement key, never leaves the Secure Enclave: the Keychain keeps only its
 encrypted handle (`dataRepresentation`), this device only and only while it is unlocked. It is made when a vault is
 made (`ensureKey`), and never in passing: an attempt without the key gets no answer, not a wrong PIN.

 The agreement is a seam (`agree`), so that the tests can stand a software key in where the simulator has no Secure
 Enclave; the app uses `LockEnclaveBinding.secureEnclave()`.
 */
struct LockEnclaveBinding: LockVaultBinder {
    static let account = "khandaq_lock_bind_v1"
    static let service = "org.khandaq.lock"
    private static let scalarInfo = Data("khandaq lock p256 v1".utf8)
    private static let bindInfo = Data("khandaq lock bind v1".utf8)
    /// The order n of P-256, big-endian.
    private static let order: [UInt8] = [
        0xFF, 0xFF, 0xFF, 0xFF, 0x00, 0x00, 0x00, 0x00, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF,
        0xBC, 0xE6, 0xFA, 0xAD, 0xA7, 0x17, 0x9E, 0x84, 0xF3, 0xB9, 0xCA, 0xC2, 0xFC, 0x63, 0x25, 0x51,
    ]

    /// Z for a public point: the agreement of the key behind this binding with it, or nil when there is no key.
    let agree: (P256.KeyAgreement.PublicKey) -> Data?

    var binding: UInt8 { return LockVault.bindingApple }

    func bind(_ x: Data) -> Data? {
        let point = LockEnclaveBinding.point(for: x)
        guard let z = agree(point) else {
            return nil
        }
        return LockVault.hkdfSha256(x + z, info: LockEnclaveBinding.bindInfo, length: LockVault.keySize)
    }

    /// P = s * G for X, s the scalar of 5.3.
    static func point(for x: Data) -> P256.KeyAgreement.PublicKey {
        var scalar = [UInt8](LockVault.hkdfSha256(x, info: scalarInfo, length: 32))
        defer { LockVault.wipe(&scalar) }
        reduce(&scalar)
        // A scalar in 1...n-1 is a valid private key; its public key is s * G.
        let key = try! P256.KeyAgreement.PrivateKey(rawRepresentation: scalar)
        return key.publicKey
    }

    /// The 32 bytes as a P-256 scalar: reduced mod n (one subtraction is enough, as 2^256 < 2n), zero made 1.
    static func reduce(_ scalar: inout [UInt8]) {
        if !lessThanOrder(scalar) {
            var borrow = 0
            for i in stride(from: 31, through: 0, by: -1) {
                let difference = Int(scalar[i]) - Int(order[i]) - borrow
                scalar[i] = UInt8((difference + 256) & 0xFF)
                borrow = difference < 0 ? 1 : 0
            }
        }
        if scalar.allSatisfy({ $0 == 0 }) {
            scalar[31] = 1
        }
    }

    private static func lessThanOrder(_ scalar: [UInt8]) -> Bool {
        for i in 0..<32 where scalar[i] != order[i] {
            return scalar[i] < order[i]
        }
        return false
    }

    // MARK: - The Secure Enclave key

    /// Whether this device has a Secure Enclave (a simulator has none).
    static var isAvailable: Bool {
        return SecureEnclave.isAvailable
    }

    /// The binding through the key the Keychain keeps for the lock.
    static func secureEnclave() -> LockEnclaveBinding {
        return LockEnclaveBinding(agree: { point in
            guard let key = storedKey() else {
                return nil
            }
            guard let secret = try? key.sharedSecretFromKeyAgreement(with: point) else {
                return nil
            }
            return secret.withUnsafeBytes { Data($0) }
        })
    }

    /// The key, made when there is none yet; false when the device has no Secure Enclave or the Keychain refuses.
    static func ensureKey() -> Bool {
        if storedKey() != nil {
            return true
        }
        guard isAvailable,
              let access = SecAccessControlCreateWithFlags(nil, kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
                                                           .privateKeyUsage, nil),
              let key = try? SecureEnclave.P256.KeyAgreement.PrivateKey(accessControl: access) else {
            return false
        }
        let item: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
            kSecValueData as String: key.dataRepresentation,
        ]
        return SecItemAdd(item as CFDictionary, nil) == errSecSuccess
    }

    /// The key taken away, as Erase everything and turning the lock off do.
    @discardableResult
    static func deleteKey() -> Bool {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        let status = SecItemDelete(query as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound
    }

    private static func storedKey() -> SecureEnclave.P256.KeyAgreement.PrivateKey? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var found: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &found) == errSecSuccess, let data = found as? Data else {
            return nil
        }
        return try? SecureEnclave.P256.KeyAgreement.PrivateKey(dataRepresentation: data)
    }
}
