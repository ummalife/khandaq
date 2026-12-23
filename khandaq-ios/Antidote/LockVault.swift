// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Foundation
import Security

/**
 KHANDAQ (task 18, I2; docs/DESIGN-spaces.md 5.2 to 5.5, 7.2, 11): the lock vault, as the desktop's LockVault, Android's
 LockVault.java and tools/spaces/spaces_reference.py have it, held to the same vectors
 (tools/spaces/spaces_vectors.json).

 A file of 456 bytes: a header of 40, then two unlock slots (the main space, the second) and two recovery slots, of 104
 bytes each. A PIN or a password opens an unlock slot through Argon2id, the binding of the device and HKDF; a recovery
 key opens a recovery slot through HKDF alone. An empty slot is 104 random bytes, drawn again whenever another slot is
 written, so the file looks the same whatever it holds.

 Its two seams are `LockVaultPrimitives` (libsodium 1.0.18 through OCTLockCrypto) and `LockVaultBinder` (the Secure
 Enclave in the app, `LockVault.noBinding` in the vectors). Secrets made in between are overwritten once used.
 */
protocol LockVaultPrimitives {
    /// 32 bytes of Argon2id v1.3 with p = 1; nil when it could not run.
    func argon2id(password: Data, salt: Data, passes: UInt32, memoryKiB: UInt32) -> Data?
    /// The ciphertext and its 16-byte tag; nil when it could not run.
    func seal(key: Data, nonce: Data, plain: Data, associated: Data) -> Data?
    /// The plain text, or nil when the tag does not hold.
    func open(key: Data, nonce: Data, sealed: Data, associated: Data) -> Data?
    func random(_ count: Int) -> Data
}

/// Y from X by a binding (5.3).
protocol LockVaultBinder {
    /// The binding this binder gives, as byte 34 of a vault keeps it.
    var binding: UInt8 { get }
    /// Y, 32 bytes; nil when the key store refuses, which counts as no answer, never as a wrong PIN.
    func bind(_ x: Data) -> Data?
}

/// libsodium 1.0.18 through objcTox, and the system's random bytes.
struct SodiumLockPrimitives: LockVaultPrimitives {
    func argon2id(password: Data, salt: Data, passes: UInt32, memoryKiB: UInt32) -> Data? {
        return OCTLockCrypto.argon2id(withPassword: password, salt: salt, passes: passes, memoryKiB: memoryKiB)
    }

    func seal(key: Data, nonce: Data, plain: Data, associated: Data) -> Data? {
        return OCTLockCrypto.sealPlain(plain, associated: associated, nonce: nonce, key: key)
    }

    func open(key: Data, nonce: Data, sealed: Data, associated: Data) -> Data? {
        return OCTLockCrypto.openSealed(sealed, associated: associated, nonce: nonce, key: key)
    }

    func random(_ count: Int) -> Data {
        var bytes = [UInt8](repeating: 0, count: count)
        let status = SecRandomCopyBytes(kSecRandomDefault, count, &bytes)
        precondition(status == errSecSuccess, "the system gives no random bytes")
        return Data(bytes)
    }
}

enum LockVault {
    static let headerSize = 40
    static let slotSize = 104
    static let slotPlainSize = 64
    static let vaultSize = headerSize + 4 * slotSize
    static let saltSize = 16
    static let keySize = 32
    static let nonceSize = 24
    static let spaceIdSize = 16
    static let magic = Data("KHQLOCK1".utf8)
    static let keyMagic = Data("KHQSKEY1".utf8)
    static let version: UInt8 = 1
    static let kdfArgon2id: UInt8 = 1

    /// The binding of a vault (5.3), as byte 34 keeps it.
    static let bindingNone: UInt8 = 0
    static let bindingAndroid: UInt8 = 1
    static let bindingApple: UInt8 = 2
    static let bindingWindows: UInt8 = 3

    /// The input of a vault, as byte 35 keeps it: a PIN of 4 or 6 digits, or a password.
    static let formatPassword: UInt8 = 0
    static let formatFour: UInt8 = 4
    static let formatSix: UInt8 = 6

    /// The kinds of slot, as their associated data names them.
    static let unlock = UInt8(ascii: "u")
    static let recovery = UInt8(ascii: "r")
    static let kindMain: UInt8 = 1
    static let kindSecond: UInt8 = 2

    /// The KDF's parameters (5.2): 3 passes of 64 MiB; never below 2 and 19 MiB.
    static let defaultPasses: UInt32 = 3
    static let defaultMemoryKiB: UInt32 = 64 * 1024
    static let floorPasses: UInt32 = 2
    static let floorMemoryKiB: UInt32 = 19 * 1024

    static let passwordMinLength = 8
    static let recoveryKeySize = 16
    static let recoveryTextChars = 28

    private static let unlockInfo = Data("khandaq lock unlock v1".utf8)
    private static let recoveryInfo = Data("khandaq lock recovery v1".utf8)
    private static let crockford = Array("0123456789ABCDEFGHJKMNPQRSTVWXYZ")
    private static let digitBlocks: [UInt32] = [0x0660, 0x06F0, 0xFF10]
    /// Frequent choices the rules of `weakReason` do not catch (7.2).
    private static let commonPins: Set<String> = ["1004", "2000", "2001", "1122", "2580", "0852", "1313",
                                                  "159753", "147258", "258369", "147852", "123321", "112233"]

    /// No binding: Y = X (5.3, and the vectors).
    struct NoBinding: LockVaultBinder {
        var binding: UInt8 { return LockVault.bindingNone }

        func bind(_ x: Data) -> Data? {
            return x
        }
    }

    static let noBinding = NoBinding()

    // MARK: - What is typed (5.2)

    /// The ASCII digit a character stands for in a PIN (ASCII, Arabic-Indic, Extended Arabic-Indic, fullwidth), or nil.
    static func digitOf(_ scalar: Unicode.Scalar) -> Character? {
        let code = scalar.value
        if code >= 0x30 && code <= 0x39 {
            return Character(scalar)
        }
        for zero in digitBlocks where code >= zero && code <= zero + 9 {
            return Character(Unicode.Scalar(0x30 + code - zero)!)
        }
        return nil
    }

    /// KHANDAQ (SEC-01; DESIGN-spaces.md 7.4): every character `digitOf` reads, 0 to 9 of each kind of digits, ASCII
    /// first: the keys of a hardware keyboard a PIN takes.
    static let digitCharacters: [Character] = ([UInt32(0x30)] + digitBlocks).flatMap { zero in
        (zero...(zero + 9)).compactMap { Unicode.Scalar($0).map { Character($0) } }
    }

    /// A PIN as the vault reads it: exactly `length` ASCII digits; nil for anything else. `length` is 4 or 6.
    static func normalizePin(_ typed: String, length: Int) -> String? {
        precondition(length == 4 || length == 6, "a PIN has 4 or 6 digits")
        var digits = ""
        for scalar in typed.unicodeScalars {
            guard let digit = digitOf(scalar) else {
                return nil
            }
            digits.append(digit)
        }
        return digits.count == length ? digits : nil
    }

    /// A password as the KDF reads it: NFC, then UTF-8; nothing trimmed.
    static func normalizePassword(_ typed: String) -> Data {
        return Data(typed.precomposedStringWithCanonicalMapping.utf8)
    }

    /// What the KDF reads for what was typed, in a vault's format; nil for a PIN that is not one.
    static func normalizeInput(_ typed: String, format: UInt8) -> Data? {
        if format == formatPassword {
            return normalizePassword(typed)
        }
        guard let pin = normalizePin(typed, length: Int(format)) else {
            return nil
        }
        return Data(pin.utf8)
    }

    /// What a person counts as characters, by the reference's rule (spaces_reference.visible_length): marks, a
    /// zero-width joiner with what it joins, variation selectors and skin tones are not counted, and two regional
    /// indicators make one flag.
    static func visibleLength(_ text: String) -> Int {
        var count = 0
        var joined = false
        var flagHalf = false
        for scalar in text.unicodeScalars {
            let code = scalar.value
            if joined {
                joined = false
                continue
            }
            if code == 0x200D {
                joined = true
                continue
            }
            switch scalar.properties.generalCategory {
            case .nonspacingMark, .enclosingMark, .spacingMark:
                continue
            default:
                break
            }
            if (0xFE00...0xFE0F).contains(code) || (0x1F3FB...0x1F3FF).contains(code) {
                continue
            }
            if (0x1F1E6...0x1F1FF).contains(code) {
                flagHalf.toggle()
                if !flagHalf {
                    continue
                }
            }
            count += 1
        }
        return count
    }

    /// Why a new password is refused: "empty", "short" or "weak" (no letter or no digit); nil when it is accepted.
    static func passwordProblem(_ text: String) -> String? {
        if text.isEmpty {
            return "empty"
        }
        if visibleLength(text) < passwordMinLength {
            return "short"
        }
        var letter = false
        var digit = false
        for scalar in text.unicodeScalars {
            switch scalar.properties.generalCategory {
            case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter:
                letter = true
            case .decimalNumber:
                digit = true
            default:
                break
            }
        }
        return letter && digit ? nil : "weak"
    }

    /// Why a PIN is refused when it is set (7.2): "repeated", "run", "alternating", "repeated_half", "common", or nil.
    static func weakReason(_ pin: String) -> String? {
        let digits = pin.unicodeScalars.map { Int($0.value) - 0x30 }
        precondition((digits.count == 4 || digits.count == 6) && digits.allSatisfy { (0...9).contains($0) },
                     "a normalized PIN")
        if Set(digits).count == 1 {
            return "repeated"
        }
        let steps = Set(zip(digits, digits.dropFirst()).map { $1 - $0 })
        if steps == [1] || steps == [-1] {
            return "run"
        }
        if digits.indices.dropFirst(2).allSatisfy({ digits[$0] == digits[$0 - 2] }) {
            return "alternating"
        }
        if digits.count == 6 && Array(digits[0..<3]) == Array(digits[3..<6]) {
            return "repeated_half"
        }
        return commonPins.contains(pin) ? "common" : nil
    }

    // MARK: - Keys (5.5)

    /// RFC 5869 with SHA-256, an empty salt (32 zero bytes as the HMAC key) and `length` bytes out.
    static func hkdfSha256(_ ikm: Data, info: Data, length: Int) -> Data {
        let derived = HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: ikm), salt: Data(), info: info,
                                             outputByteCount: length)
        return derived.withUnsafeBytes { Data($0) }
    }

    static func unlockKey(_ y: Data, index: Int) -> Data {
        return hkdfSha256(y, info: unlockInfo + [UInt8(index)], length: keySize)
    }

    static func recoverySlotKey(_ recoveryKey: Data, index: Int) -> Data {
        return hkdfSha256(recoveryKey, info: recoveryInfo + [UInt8(index)], length: keySize)
    }

    // MARK: - The header (5.4)

    struct Header {
        var passes: UInt32
        var memoryKiB: UInt32
        var salt: Data
        var binding: UInt8
        var format: UInt8
    }

    static func headerBytes(_ header: Header) -> Data {
        precondition(header.salt.count == saltSize && [formatPassword, formatFour, formatSix].contains(header.format),
                     "vault header")
        var out = magic
        out.append(contentsOf: [version, kdfArgon2id])
        out.append(contentsOf: bigEndian(header.passes))
        out.append(contentsOf: bigEndian(header.memoryKiB))
        out.append(header.salt)
        out.append(contentsOf: [header.binding, header.format, 0, 0, 0, 0])
        return out
    }

    /// The header of a vault this version reads; nil for any other file.
    static func readHeader(_ vault: Data) -> Header? {
        let bytes = [UInt8](vault)
        guard bytes.count == vaultSize, Data(bytes[0..<8]) == magic, bytes[8] == version, bytes[9] == kdfArgon2id else {
            return nil
        }
        let passes = readBigEndian(bytes, at: 10)
        let memoryKiB = readBigEndian(bytes, at: 14)
        let format = bytes[35]
        guard [formatPassword, formatFour, formatSix].contains(format), bytes[36..<40].allSatisfy({ $0 == 0 }),
              passes >= 1, memoryKiB >= 8 else {
            return nil
        }
        return Header(passes: passes, memoryKiB: memoryKiB, salt: Data(bytes[18..<34]), binding: bytes[34],
                      format: format)
    }

    // MARK: - Slots (5.4)

    /// What a slot holds, and which slot it is.
    struct Slot {
        let index: Int
        let kind: UInt8
        let level: UInt8
        let spaceId: Data
        let sk: Data
    }

    static func slotOffset(_ kind: UInt8, index: Int) -> Int {
        return headerSize + slotSize * ((kind == unlock ? 0 : 2) + index)
    }

    static func slotAssociated(_ header: Data, kind: UInt8, index: Int) -> Data {
        return Data(header.prefix(headerSize)) + [kind, UInt8(index)]
    }

    static func slotPlain(kind: UInt8, level: UInt8, spaceId: Data, sk: Data) -> Data {
        precondition([kindMain, kindSecond].contains(kind) && (level == 1 || level == 2)
                     && spaceId.count == spaceIdSize && sk.count == keySize, "slot contents")
        var out = Data([kind, level, 0, 0])
        out.append(spaceId)
        out.append(sk)
        out.append(Data(count: 12))
        return out
    }

    /// A sealed slot of 104 bytes: the nonce, then the slot's contents under key.
    static func sealSlot(_ primitives: LockVaultPrimitives, header: Data, kind: UInt8, index: Int, key: Data,
                         nonce: Data, plain: Data) -> Data? {
        guard let sealed = primitives.seal(key: key, nonce: nonce, plain: plain,
                                           associated: slotAssociated(header, kind: kind, index: index)),
              nonce.count + sealed.count == slotSize else {
            return nil
        }
        return nonce + sealed
    }

    /// The slot as it opens under key; nil when it does not, or holds what its index may not.
    static func openSlot(_ primitives: LockVaultPrimitives, vault: Data, kind: UInt8, index: Int, key: Data) -> Slot? {
        let bytes = [UInt8](vault)
        let at = slotOffset(kind, index: index)
        guard let opened = primitives.open(key: key, nonce: Data(bytes[at..<(at + nonceSize)]),
                                           sealed: Data(bytes[(at + nonceSize)..<(at + slotSize)]),
                                           associated: slotAssociated(vault, kind: kind, index: index)) else {
            return nil
        }
        var plain = [UInt8](opened)
        defer { wipe(&plain) }
        guard plain.count == slotPlainSize, [kindMain, kindSecond].contains(plain[0]), plain[1] == 1 || plain[1] == 2,
              plain[2] == 0, plain[3] == 0, plain[52..<64].allSatisfy({ $0 == 0 }) else {
            return nil
        }
        // The slot of the main space holds the main space, and the other the second.
        guard plain[0] == (index == 0 ? kindMain : kindSecond) else {
            return nil
        }
        return Slot(index: index, kind: plain[0], level: plain[1], spaceId: Data(plain[4..<20]),
                    sk: Data(plain[20..<52]))
    }

    // MARK: - Unlocking (5.5)

    /// Both unlock slots tried with Y, in their order, whatever the first gives.
    static func unlockWithY(_ primitives: LockVaultPrimitives, vault: Data, y: Data) -> Slot? {
        let first = openSlot(primitives, vault: vault, kind: unlock, index: 0, key: unlockKey(y, index: 0))
        let second = openSlot(primitives, vault: vault, kind: unlock, index: 1, key: unlockKey(y, index: 1))
        return first ?? second
    }

    /// An attempt with what was typed: normalized by the vault's format, Argon2id, the binding, then both unlock
    /// slots. Nil for a wrong input, a vault this version does not read, or a binding this binder does not give. The
    /// work up to the answer is the same for every input of the format.
    static func unlock(_ primitives: LockVaultPrimitives, binder: LockVaultBinder, vault: Data,
                       typed: String) -> Slot? {
        guard let header = readHeader(vault), header.binding == binder.binding,
              let input = normalizeInput(typed, format: header.format),
              let x = primitives.argon2id(password: input, salt: header.salt, passes: header.passes,
                                          memoryKiB: header.memoryKiB),
              let y = binder.bind(x) else {
            return nil
        }
        return unlockWithY(primitives, vault: vault, y: y)
    }

    /// Both recovery slots tried with a recovery key, without Argon2id and without binding.
    static func unlockWithRecovery(_ primitives: LockVaultPrimitives, vault: Data, recoveryKey: Data) -> Slot? {
        guard readHeader(vault) != nil, recoveryKey.count == recoveryKeySize else {
            return nil
        }
        let first = openSlot(primitives, vault: vault, kind: recovery, index: 0,
                             key: recoverySlotKey(recoveryKey, index: 0))
        let second = openSlot(primitives, vault: vault, kind: recovery, index: 1,
                              key: recoverySlotKey(recoveryKey, index: 1))
        return first ?? second
    }

    /// Whether `typed` may become the PIN of `slotIndex`: "weak" (7.2) for a weak PIN, "opens_other" when it opens the
    /// other slot, nil when it may. The person sees the same words for both.
    static func setRefusal(_ primitives: LockVaultPrimitives, binder: LockVaultBinder, vault: Data, typed: String,
                           slotIndex: Int) -> String? {
        guard let header = readHeader(vault) else {
            return nil
        }
        if header.format != formatPassword, let pin = normalizePin(typed, length: Int(header.format)),
           weakReason(pin) != nil {
            return "weak"
        }
        guard let opened = unlock(primitives, binder: binder, vault: vault, typed: typed) else {
            return nil
        }
        return opened.index != slotIndex ? "opens_other" : nil
    }

    /// A whole vault from its header and its four slots, in the order unlock 0, unlock 1, recovery 0, recovery 1; a
    /// slot given as nil is 104 new random bytes.
    static func buildVault(_ primitives: LockVaultPrimitives, header: Data, slots: [Data?]) -> Data {
        precondition(header.count == headerSize && slots.count == 4, "a header and four slots")
        var out = header
        for slot in slots {
            let made = slot ?? primitives.random(slotSize)
            precondition(made.count == slotSize, "a slot is 104 bytes")
            out.append(made)
        }
        return out
    }

    // MARK: - key.bin (5.4)

    /// KHQSKEY1, a 24-byte nonce, then the profile secret under SK with KHQSKEY1 and the space id bound to it.
    static func sealProfileSecret(_ primitives: LockVaultPrimitives, sk: Data, spaceId: Data, nonce: Data,
                                  secret: Data) -> Data? {
        guard let sealed = primitives.seal(key: sk, nonce: nonce, plain: secret, associated: keyMagic + spaceId) else {
            return nil
        }
        return keyMagic + nonce + sealed
    }

    /// The profile secret of key.bin, or nil when it is not one or does not open under SK.
    static func openProfileSecret(_ primitives: LockVaultPrimitives, sk: Data, spaceId: Data, data: Data) -> Data? {
        let bytes = [UInt8](data)
        guard bytes.count >= keyMagic.count + nonceSize + 16, Data(bytes[0..<keyMagic.count]) == keyMagic else {
            return nil
        }
        let nonceEnd = keyMagic.count + nonceSize
        return primitives.open(key: sk, nonce: Data(bytes[keyMagic.count..<nonceEnd]),
                               sealed: Data(bytes[nonceEnd...]), associated: keyMagic + spaceId)
    }

    // MARK: - The recovery key as text (11)

    private static func recoveryCheck(_ key: Data) -> UInt8 {
        return Array(SHA256.hash(data: key))[0]
    }

    /// 16 bytes and their check byte as 28 characters of Crockford base32 (the last 4 bits zero), in seven groups of
    /// four joined by "-".
    static func recoveryText(_ key: Data) -> String {
        precondition(key.count == recoveryKeySize, "a recovery key is 16 bytes")
        // 17 bytes and 4 zero bits: 140 bits, read 5 at a time from the left.
        let bits = [UInt8](key) + [recoveryCheck(key), 0]
        var text = ""
        for i in 0..<recoveryTextChars {
            if i > 0 && i % 4 == 0 {
                text.append("-")
            }
            var value = 0
            for b in 0..<5 {
                let bit = 5 * i + b
                value = (value << 1) | Int((bits[bit / 8] >> (7 - UInt8(bit % 8))) & 1)
            }
            text.append(crockford[value])
        }
        return text
    }

    /// Why a typed recovery key does not read ("length", "character", "check"), or nil when it does.
    static func recoveryProblem(_ typed: String) -> String? {
        return readRecoveryOrWhy(typed).why
    }

    /// A recovery key read from what was typed: case, white space and "-" ignored, O read as 0, I and L as 1, and the
    /// digits of 5.2 as ASCII digits; nil when it does not read (a wrong length, character or check).
    static func readRecovery(_ typed: String) -> Data? {
        return readRecoveryOrWhy(typed).key
    }

    private static func readRecoveryOrWhy(_ typed: String) -> (key: Data?, why: String?) {
        var chars: [Character] = []
        for scalar in typed.unicodeScalars {
            if scalar == "-" || scalar.properties.isWhitespace {
                continue
            }
            if let digit = digitOf(scalar) {
                chars.append(digit)
                continue
            }
            var upper = Character(scalar).uppercased()
            guard upper.unicodeScalars.count == 1, let value = upper.unicodeScalars.first?.value, value < 0x80 else {
                return (nil, "character")
            }
            if upper == "O" {
                upper = "0"
            } else if upper == "I" || upper == "L" {
                upper = "1"
            }
            guard let character = upper.first, crockford.contains(character) else {
                return (nil, "character")
            }
            chars.append(character)
        }
        guard chars.count == recoveryTextChars else {
            return (nil, "length")
        }
        var bits = [UInt8](repeating: 0, count: recoveryKeySize + 2)
        for (i, character) in chars.enumerated() {
            let value = crockford.firstIndex(of: character)!
            for b in 0..<5 where (value >> (4 - b)) & 1 != 0 {
                let bit = 5 * i + b
                bits[bit / 8] |= UInt8(1 << (7 - bit % 8))
            }
        }
        guard bits[recoveryKeySize + 1] & 0xF0 == 0 else {
            return (nil, "check")
        }
        let read = Data(bits[0..<recoveryKeySize])
        guard recoveryCheck(read) == bits[recoveryKeySize] else {
            return (nil, "check")
        }
        return (read, nil)
    }

    // MARK: - Bytes

    /// Overwritten before it is let go.
    static func wipe(_ bytes: inout [UInt8]) {
        for i in bytes.indices {
            bytes[i] = 0
        }
    }

    private static func bigEndian(_ value: UInt32) -> [UInt8] {
        return [UInt8(value >> 24), UInt8((value >> 16) & 0xFF), UInt8((value >> 8) & 0xFF), UInt8(value & 0xFF)]
    }

    private static func readBigEndian(_ bytes: [UInt8], at: Int) -> UInt32 {
        return UInt32(bytes[at]) << 24 | UInt32(bytes[at + 1]) << 16 | UInt32(bytes[at + 2]) << 8 | UInt32(bytes[at + 3])
    }
}
