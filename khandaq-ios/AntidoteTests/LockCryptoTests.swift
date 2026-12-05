// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I1; docs/DESIGN-spaces.md 5.2, 15): the two primitives of the lock vault from libsodium 1.0.18
 (OCTLockCrypto), against the cases every client shares, read from the repository (tools/spaces/spaces_vectors.json),
 as the desktop's lockvault_test and Android's LockCryptoNativeTest read them:
 - Argon2id gives every case's X, the vault's own parameters (64 MiB, 3 passes) among them, so this platform derives
   the same keys as the desktop, Android and the reference; libsodium 1.0.12, which iOS had, has no Argon2id;
 - XChaCha20-Poly1305 seals to the cases' bytes and opens them back; a changed byte of the text, the tag, the
   associated data, the nonce or the key opens nothing;
 - every primitive refuses a malformed argument.
 */
final class LockCryptoTests: XCTestCase {
    func testArgon2idGivesTheSharedVectors() throws {
        let cases = try XCTUnwrap(try Self.vectors()["kdf"] as? [[String: Any]])
        XCTAssertFalse(cases.isEmpty)
        for (index, item) in cases.enumerated() {
            XCTAssertEqual(item["p"] as? Int, 1)
            XCTAssertEqual(item["length"] as? Int, 32)
            let passes = try XCTUnwrap(item["t"] as? Int)
            let memory = try XCTUnwrap(item["m"] as? Int)
            let started = Date()
            let x = OCTLockCrypto.argon2id(withPassword: try Self.bytes(item["password"]),
                                           salt: try Self.bytes(item["salt"]),
                                           passes: UInt32(passes), memoryKiB: UInt32(memory))
            XCTAssertEqual(x, try Self.bytes(item["x"]), "case \(index)")
            if passes == Int(kOCTLockCryptoPasses), memory == Int(kOCTLockCryptoMemoryKiB) {
                print("Argon2id at 64 MiB and 3 passes took \(Int(Date().timeIntervalSince(started) * 1000)) ms here")
            }
        }
    }

    func testXChaChaSealsAndOpensTheSharedVectors() throws {
        let cases = try XCTUnwrap(try Self.vectors()["aead"] as? [[String: Any]])
        XCTAssertFalse(cases.isEmpty)
        for (index, item) in cases.enumerated() {
            let key = try Self.bytes(item["key"])
            let nonce = try Self.bytes(item["nonce"])
            let plain = try Self.bytes(item["plain"])
            let associated = try Self.bytes(item["associated"])
            let sealed = try Self.bytes(item["sealed"])
            XCTAssertEqual(OCTLockCrypto.sealPlain(plain, associated: associated, nonce: nonce, key: key), sealed,
                           "seal \(index)")
            XCTAssertEqual(OCTLockCrypto.openSealed(sealed, associated: associated, nonce: nonce, key: key), plain,
                           "open \(index)")
        }
    }

    func testAChangedByteOpensNothing() throws {
        let cases = try XCTUnwrap(try Self.vectors()["aead"] as? [[String: Any]])
        let item = cases[1]
        let key = try Self.bytes(item["key"])
        let nonce = try Self.bytes(item["nonce"])
        let associated = try Self.bytes(item["associated"])
        let sealed = try Self.bytes(item["sealed"])
        for at in [0, sealed.count / 2, sealed.count - 1] {
            var changed = sealed
            changed[at] ^= 1
            XCTAssertNil(OCTLockCrypto.openSealed(changed, associated: associated, nonce: nonce, key: key), "byte \(at)")
        }
        XCTAssertNil(OCTLockCrypto.openSealed(sealed, associated: associated + Data([0]), nonce: nonce, key: key))
        var otherNonce = nonce
        otherNonce[0] ^= 1
        XCTAssertNil(OCTLockCrypto.openSealed(sealed, associated: associated, nonce: otherNonce, key: key))
        var otherKey = key
        otherKey[31] ^= 1
        XCTAssertNil(OCTLockCrypto.openSealed(sealed, associated: associated, nonce: nonce, key: otherKey))
    }

    func testAMalformedArgumentGivesNothing() {
        let salt = Data(count: Int(kOCTLockCryptoSaltSize))
        XCTAssertNil(OCTLockCrypto.argon2id(withPassword: Data([1]), salt: Data(count: 15), passes: 1, memoryKiB: 8))
        XCTAssertNil(OCTLockCrypto.argon2id(withPassword: Data([1]), salt: salt, passes: 0, memoryKiB: 8))
        XCTAssertNil(OCTLockCrypto.argon2id(withPassword: Data([1]), salt: salt, passes: 1, memoryKiB: 7))
        XCTAssertNotNil(OCTLockCrypto.argon2id(withPassword: Data(), salt: salt, passes: 1, memoryKiB: 8))
        let key = Data(count: Int(kOCTLockCryptoKeySize))
        let nonce = Data(count: Int(kOCTLockCryptoNonceSize))
        XCTAssertNil(OCTLockCrypto.sealPlain(Data([1]), associated: Data(), nonce: Data(count: 12), key: key))
        XCTAssertNil(OCTLockCrypto.sealPlain(Data([1]), associated: Data(), nonce: nonce, key: Data(count: 31)))
        XCTAssertNil(OCTLockCrypto.openSealed(Data(count: 15), associated: Data(), nonce: nonce, key: key))
        XCTAssertNil(OCTLockCrypto.openSealed(Data(count: 20), associated: Data(), nonce: nonce, key: key))
    }

    // MARK: - Reading the vectors

    /// tools/spaces/spaces_vectors.json in the checkout the tests were built from.
    private static func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/spaces/spaces_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path),
                                 "\(url.path) is not readable from here")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private static func bytes(_ value: Any?) throws -> Data {
        let hex = try XCTUnwrap(value as? String, "not hexadecimal: \(String(describing: value))")
        var out = Data()
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            out.append(try XCTUnwrap(UInt8(hex[index..<next], radix: 16)))
            index = next
        }
        return out
    }
}
