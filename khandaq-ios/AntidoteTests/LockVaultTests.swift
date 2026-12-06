// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I2; docs/DESIGN-spaces.md 5.2 to 5.5, 7.2, 11, 15): the lock vault against the cases every client reads,
 where the repository keeps them (tools/spaces/spaces_vectors.json), as the desktop's lockvault_test and Android's
 LockVaultTest do, through libsodium 1.0.18 (OCTLockCrypto). Then the Apple binding of 5.3, with a software P-256 key
 standing in for the Secure Enclave, which a simulator does not have: its scalar, its shape, and a vault bound with it.
 */
final class LockVaultTests: XCTestCase {
    private let primitives = SodiumLockPrimitives()

    // MARK: - The vectors

    func testAPinReadsAsAsciiDigitsAndAPasswordAsNfcUtf8() throws {
        for c in try Self.cases("normalize") {
            XCTAssertEqual(LockVault.normalizePin(c["typed"] as! String, length: c["length"] as! Int),
                           c["pin"] as? String, "\(c["typed"]!)")
        }
        for c in try Self.cases("passwords") {
            let typed = c["typed"] as! String
            XCTAssertEqual(LockVault.normalizePassword(typed), try Self.bytes(c["utf8"]), typed)
            XCTAssertEqual(LockVault.passwordProblem(typed), c["problem"] as? String, typed)
        }
    }

    func testWeakPinsAreRefusedForTheirReason() throws {
        for c in try Self.cases("weak") {
            let pin = c["pin"] as! String
            XCTAssertEqual(LockVault.weakReason(pin), c["reason"] as? String, pin)
        }
    }

    func testHkdfGivesTheKeysOfTheSlots() throws {
        for c in try Self.cases("hkdf") {
            let ikm = try Self.bytes(c["ikm"]), okm = try Self.bytes(c["okm"])
            XCTAssertEqual(LockVault.hkdfSha256(ikm, info: try Self.bytes(c["info"]), length: okm.count), okm)
            if c["label"] as? String == "unlock" {
                XCTAssertEqual(LockVault.unlockKey(ikm, index: c["index"] as! Int), okm)
            } else if c["label"] as? String == "recovery" {
                XCTAssertEqual(LockVault.recoverySlotKey(ikm, index: c["index"] as! Int), okm)
            }
        }
    }

    func testEveryVaultReadsAsItsHeaderSays() throws {
        for name in ["four", "six", "password"] {
            let v = try Self.vault(name), bytes = try Self.bytes(v["bytes"])
            let header = try XCTUnwrap(LockVault.readHeader(bytes), name)
            XCTAssertEqual(Int(header.passes), v["t"] as? Int, name)
            XCTAssertEqual(Int(header.memoryKiB), v["m"] as? Int, name)
            XCTAssertEqual(Int(header.format), v["format"] as? Int, name)
            XCTAssertEqual(LockVault.headerBytes(header), bytes.prefix(LockVault.headerSize), name)
        }
    }

    func testAPinOrAPasswordOpensItsSlotAndNothingElse() throws {
        for c in try Self.cases("unlock") {
            let name = c["vault"] as! String
            try assertOpened("\(name) \(c["typed"]!)", vault: name, slot: c["slot"],
                             LockVault.unlock(primitives, binder: LockVault.noBinding,
                                              vault: try Self.bytes(Self.vault(name)["bytes"]), typed: c["typed"] as! String))
        }
    }

    func testARecoveryKeyOpensItsRecoverySlot() throws {
        for c in try Self.cases("recovery_unlock") {
            let name = c["vault"] as! String
            let vault = try Self.bytes(Self.vault(name)["bytes"])
            let opened = LockVault.readRecovery(c["text"] as! String).flatMap {
                LockVault.unlockWithRecovery(primitives, vault: vault, recoveryKey: $0)
            }
            try assertOpened("recovery \(name)", vault: name, slot: c["slot"], opened)
        }
    }

    func testAPinThatIsWeakOrOpensTheOtherSlotIsNotSet() throws {
        for c in try Self.cases("set_pin") {
            let name = c["vault"] as! String
            let refusal = LockVault.setRefusal(primitives, binder: LockVault.noBinding,
                                               vault: try Self.bytes(Self.vault(name)["bytes"]),
                                               typed: c["typed"] as! String, slotIndex: c["slot"] as! Int)
            XCTAssertEqual(refusal, c["reason"] as? String, "\(name) \(c["typed"]!)")
        }
    }

    func testAChangedByteOfTheVaultOpensNothing() throws {
        for c in try Self.cases("tampered") {
            let name = c["vault"] as! String
            var bytes = [UInt8](try Self.bytes(Self.vault(name)["bytes"]))
            bytes[c["offset"] as! Int] = UInt8(c["value"] as! Int)
            try assertOpened(c["why"] as! String, vault: name, slot: c["slot"],
                             LockVault.unlock(primitives, binder: LockVault.noBinding, vault: Data(bytes),
                                              typed: c["typed"] as! String))
        }
    }

    func testTheProfileSecretSealsIntoKeyBinAndOpensBack() throws {
        for c in try Self.cases("key_bin") {
            let sk = try Self.bytes(c["sk"]), space = try Self.bytes(c["space"]), file = try Self.bytes(c["file"])
            let secret = try Self.bytes(c["secret"])
            XCTAssertEqual(LockVault.sealProfileSecret(primitives, sk: sk, spaceId: space,
                                                       nonce: try Self.bytes(c["nonce"]), secret: secret), file)
            XCTAssertEqual(LockVault.openProfileSecret(primitives, sk: sk, spaceId: space, data: file), secret)
            var otherSpace = space
            otherSpace[0] ^= 1
            XCTAssertNil(LockVault.openProfileSecret(primitives, sk: sk, spaceId: otherSpace, data: file))
        }
    }

    func testARecoveryKeyWritesAndReadsAsItsText() throws {
        for c in try Self.cases("recovery_key") {
            XCTAssertEqual(LockVault.recoveryText(try Self.bytes(c["key"])), c["text"] as? String)
            for r in c["reads"] as! [[String: Any]] {
                let typed = r["typed"] as! String
                XCTAssertEqual(LockVault.recoveryProblem(typed), r["why"] as? String, typed)
                if r["why"] as? String == nil {
                    XCTAssertEqual(LockVault.readRecovery(typed), try Self.bytes(r["key"]), typed)
                } else {
                    XCTAssertNil(LockVault.readRecovery(typed), typed)
                }
            }
        }
    }

    // MARK: - What the vectors leave out (as Android's LockVaultTest)

    func testAHeaderOutOfItsRangesIsNoVault() throws {
        let six = [UInt8](try Self.bytes(Self.vault("six")["bytes"]))
        for (offset, value) in [(8, 2), (9, 2), (35, 5), (36, 1), (39, 1)] {
            var changed = six
            changed[offset] = UInt8(value)
            XCTAssertNil(LockVault.readHeader(Data(changed)), "byte \(offset)")
        }
        var noPasses = six
        noPasses.replaceSubrange(10..<14, with: [0, 0, 0, 0])
        XCTAssertNil(LockVault.readHeader(Data(noPasses)))
        var smallMemory = six
        smallMemory.replaceSubrange(14..<18, with: [0, 0, 0, 7])
        XCTAssertNil(LockVault.readHeader(Data(smallMemory)))
        XCTAssertNil(LockVault.readHeader(Data(six.dropLast())))
        XCTAssertNotNil(LockVault.readHeader(Data(six)))
    }

    func testASlotHoldingTheOtherKindOpensNothing() {
        let salt = primitives.random(LockVault.saltSize)
        let header = LockVault.headerBytes(.init(passes: 1, memoryKiB: 64, salt: salt, binding: LockVault.bindingNone,
                                                 format: LockVault.formatSix))
        let x = primitives.argon2id(password: Data("582039".utf8), salt: salt, passes: 1, memoryKiB: 64)!
        let sk = primitives.random(LockVault.keySize)
        let mainInSecond = LockVault.sealSlot(primitives, header: header, kind: LockVault.unlock, index: 1,
                                              key: LockVault.unlockKey(x, index: 1), nonce: primitives.random(24),
                                              plain: LockVault.slotPlain(kind: LockVault.kindMain, level: 1,
                                                                         spaceId: Data(count: 16), sk: sk))
        let secondInMain = LockVault.sealSlot(primitives, header: header, kind: LockVault.unlock, index: 0,
                                              key: LockVault.unlockKey(x, index: 0), nonce: primitives.random(24),
                                              plain: LockVault.slotPlain(kind: LockVault.kindSecond, level: 2,
                                                                         spaceId: primitives.random(16), sk: sk))
        XCTAssertNil(LockVault.unlock(primitives, binder: LockVault.noBinding,
                                      vault: LockVault.buildVault(primitives, header: header,
                                                                  slots: [nil, mainInSecond, nil, nil]),
                                      typed: "582039"))
        XCTAssertNil(LockVault.unlock(primitives, binder: LockVault.noBinding,
                                      vault: LockVault.buildVault(primitives, header: header,
                                                                  slots: [secondInMain, nil, nil, nil]),
                                      typed: "582039"))
    }

    // MARK: - The Apple binding (5.3), a software key in place of the Secure Enclave

    func testTheScalarIsReducedModuloTheOrderAndNeverZero() {
        let n: [UInt8] = [0xFF, 0xFF, 0xFF, 0xFF, 0, 0, 0, 0, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF,
                          0xBC, 0xE6, 0xFA, 0xAD, 0xA7, 0x17, 0x9E, 0x84, 0xF3, 0xB9, 0xCA, 0xC2, 0xFC, 0x63, 0x25, 0x51]
        var atN = n
        LockEnclaveBinding.reduce(&atN)
        XCTAssertEqual(atN, [UInt8](repeating: 0, count: 31) + [1], "n is 0, which becomes 1")
        var top = [UInt8](repeating: 0xFF, count: 32)
        LockEnclaveBinding.reduce(&top)
        // (2^256 - 1) mod n, as Python's integers give it.
        XCTAssertEqual(top, [0, 0, 0, 0, 0xFF, 0xFF, 0xFF, 0xFF, 0, 0, 0, 0, 0, 0, 0, 0,
                             0x43, 0x19, 0x05, 0x52, 0x58, 0xE8, 0x61, 0x7B, 0x0C, 0x46, 0x35, 0x3D, 0x03, 0x9C, 0xDA, 0xAE])
        var seven = [UInt8](repeating: 0, count: 31) + [7]
        LockEnclaveBinding.reduce(&seven)
        XCTAssertEqual(seven, [UInt8](repeating: 0, count: 31) + [7])
    }

    func testABoundVaultOpensThroughItsBindingOnly() {
        let device = P256.KeyAgreement.PrivateKey()
        let binding = Self.binding(device)
        let x = Data(repeating: 3, count: 32)
        let y = binding.bind(x)
        XCTAssertEqual(y?.count, 32)
        XCTAssertEqual(binding.bind(x), y)
        XCTAssertNotEqual(Self.binding(P256.KeyAgreement.PrivateKey()).bind(x), y, "another device, another Y")
        XCTAssertNil(LockEnclaveBinding(agree: { _ in nil }).bind(x), "no key, no answer")

        let salt = primitives.random(LockVault.saltSize)
        let header = LockVault.headerBytes(.init(passes: 1, memoryKiB: 1024, salt: salt, binding: LockVault.bindingApple,
                                                 format: LockVault.formatSix))
        let sk = primitives.random(LockVault.keySize)
        let plain = LockVault.slotPlain(kind: LockVault.kindMain, level: 1, spaceId: Data(count: 16), sk: sk)
        let typedX = primitives.argon2id(password: Data("582039".utf8), salt: salt, passes: 1, memoryKiB: 1024)!
        let recovery = primitives.random(LockVault.recoveryKeySize)
        let vault = LockVault.buildVault(primitives, header: header, slots: [
            LockVault.sealSlot(primitives, header: header, kind: LockVault.unlock, index: 0,
                               key: LockVault.unlockKey(binding.bind(typedX)!, index: 0), nonce: primitives.random(24),
                               plain: plain),
            nil,
            LockVault.sealSlot(primitives, header: header, kind: LockVault.recovery, index: 0,
                               key: LockVault.recoverySlotKey(recovery, index: 0), nonce: primitives.random(24),
                               plain: plain),
            nil,
        ])
        XCTAssertEqual(LockVault.unlock(primitives, binder: binding, vault: vault, typed: "582039")?.sk, sk)
        XCTAssertNil(LockVault.unlock(primitives, binder: binding, vault: vault, typed: "582038"))
        XCTAssertNil(LockVault.unlock(primitives, binder: LockVault.noBinding, vault: vault, typed: "582039"),
                     "not without the binding")
        XCTAssertNil(LockVault.unlock(primitives, binder: Self.binding(P256.KeyAgreement.PrivateKey()), vault: vault,
                                      typed: "582039"), "nor on another device")
        // The key gone: the recovery key still opens it.
        XCTAssertEqual(LockVault.unlockWithRecovery(primitives, vault: vault, recoveryKey: recovery)?.sk, sk)
    }

    // MARK: - Reading the vectors

    private static func binding(_ key: P256.KeyAgreement.PrivateKey) -> LockEnclaveBinding {
        return LockEnclaveBinding(agree: { point in
            (try? key.sharedSecretFromKeyAgreement(with: point)).map { secret in secret.withUnsafeBytes { Data($0) } }
        })
    }

    private func assertOpened(_ name: String, vault: String, slot: Any?, _ opened: LockVault.Slot?) throws {
        guard let index = slot as? Int else {
            XCTAssertNil(opened, name)
            return
        }
        let got = try XCTUnwrap(opened, name)
        let space = try XCTUnwrap((Self.vault(vault)["spaces"] as? [String: Any])?[String(index)] as? [String: Any])
        XCTAssertEqual(got.index, index, name)
        XCTAssertEqual(Int(got.kind), space["kind"] as? Int, name)
        XCTAssertEqual(Int(got.level), space["level"] as? Int, name)
        XCTAssertEqual(got.spaceId, try Self.bytes(space["space"]), name)
        XCTAssertEqual(got.sk, try Self.bytes(space["sk"]), name)
    }

    /// tools/spaces/spaces_vectors.json in the checkout the tests were built from.
    private static func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/spaces/spaces_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private static func cases(_ name: String) throws -> [[String: Any]] {
        let found = try XCTUnwrap(try vectors()[name] as? [[String: Any]], name)
        XCTAssertFalse(found.isEmpty, name)
        return found
    }

    private static func vault(_ name: String) throws -> [String: Any] {
        return try XCTUnwrap((try vectors()["vaults"] as? [String: Any])?[name] as? [String: Any], name)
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
