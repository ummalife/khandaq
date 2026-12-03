// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Foundation

/**
 KHANDAQ (task 15): an OpenSSH signature (PROTOCOL.sshsig) over the update manifest, checked as the desktop's
 SshSig::verify and the reference (tools/updates/update_reference.py, verify_sshsig) check it, run against
 tools/updates/sshsig_vectors.json by SshSigTests: the armour, the SSHSIG magic, version 1, this ssh-ed25519 key, this
 namespace, an empty reserved field, sha512 and a 64-byte ssh-ed25519 signature with nothing after any of it; then
 Ed25519 (CryptoKit) over what the key signed. Nothing of the message is read before that.
 */
enum SshSig {
    private static let begin = Array("-----BEGIN SSH SIGNATURE-----".utf8)
    private static let end = Array("-----END SSH SIGNATURE-----".utf8)
    private static let keyType = Array("ssh-ed25519".utf8)
    private static let hashName = Array("sha512".utf8)
    private static let magic = Array("SSHSIG".utf8)
    private static let keySize = 32
    private static let signatureSize = 64
    static let armourLimit = 16 * 1024

    /// Reads the SSH wire format: big-endian lengths, each string within what is left.
    private struct Reader {
        private let data: [UInt8]
        private var at = 0

        init(_ data: [UInt8]) {
            self.data = data
        }

        var atEnd: Bool {
            return at == data.count
        }

        mutating func raw(_ count: Int) -> [UInt8]? {
            guard count >= 0, count <= data.count - at else {
                return nil
            }
            let out = Array(data[at..<(at + count)])
            at += count
            return out
        }

        mutating func u32() -> UInt32? {
            guard data.count - at >= 4 else {
                return nil
            }
            var value: UInt32 = 0
            for _ in 0..<4 {
                value = value << 8 | UInt32(data[at])
                at += 1
            }
            return value
        }

        mutating func string() -> [UInt8]? {
            guard let length = u32(), UInt64(length) <= UInt64(data.count - at) else {
                return nil
            }
            return raw(Int(length))
        }
    }

    static func sshString(_ value: [UInt8]) -> [UInt8] {
        let length = UInt32(value.count)
        return [UInt8(truncatingIfNeeded: length >> 24), UInt8(truncatingIfNeeded: length >> 16),
                UInt8(truncatingIfNeeded: length >> 8), UInt8(truncatingIfNeeded: length)] + value
    }

    /// A-Z, a-z, 0-9, "+", "/" and "=".
    private static func base64Character(_ c: UInt8) -> Bool {
        switch c {
            case 0x41...0x5A, 0x61...0x7A, 0x30...0x39, 0x2B, 0x2F, 0x3D:
                return true
            default:
                return false
        }
    }

    /// Base64 decoded only when encoding the result again gives the same text; else nil.
    static func decodeCanonical(_ base64: [UInt8]) -> [UInt8]? {
        guard !base64.isEmpty, base64.count % 4 == 0, !base64.contains(where: { !base64Character($0) }) else {
            return nil
        }
        let text = String(decoding: base64, as: UTF8.self)
        guard let decoded = Data(base64Encoded: text), decoded.base64EncodedString() == text else {
            return nil
        }
        return [UInt8](decoded)
    }

    /// What Python's bytes.strip() takes away: space, tab, LF, VT, FF and CR.
    private static func whitespace(_ c: UInt8) -> Bool {
        switch c {
            case 0x20, 0x09...0x0D:
                return true
            default:
                return false
        }
    }

    /// The SSHSIG blob of an armoured signature, or nil (the rules of update_reference.dearmor).
    static func dearmor(_ armoured: [UInt8]) -> [UInt8]? {
        guard armoured.count <= armourLimit else {
            return nil
        }
        var start = 0
        var stop = armoured.count
        while start < stop && whitespace(armoured[start]) {
            start += 1
        }
        while stop > start && whitespace(armoured[stop - 1]) {
            stop -= 1
        }
        guard stop - start >= begin.count + end.count,
              Array(armoured[start..<(start + begin.count)]) == begin,
              Array(armoured[(stop - end.count)..<stop]) == end else {
            return nil
        }
        let bodyStart = start + begin.count
        let bodyEnd = stop - end.count
        // The armour lines stand on lines of their own.
        let lineFeedFirst = bodyEnd - bodyStart >= 1 && armoured[bodyStart] == 0x0A
        let crlfFirst = bodyEnd - bodyStart >= 2 && armoured[bodyStart] == 0x0D && armoured[bodyStart + 1] == 0x0A
        let opens = lineFeedFirst || crlfFirst
        guard opens, armoured[bodyEnd - 1] == 0x0A else {
            return nil
        }
        var base64: [UInt8] = []
        base64.reserveCapacity(bodyEnd - bodyStart)
        for c in armoured[bodyStart..<bodyEnd] where c != 0x0A && c != 0x0D {
            guard base64Character(c) else {
                return nil
            }
            base64.append(c)
        }
        return decodeCanonical(base64)
    }

    /// The 32 bytes of an Ed25519 key from the base64 blob of an OpenSSH public key line; nil when it is not one.
    static func ed25519Key(_ base64Blob: String?) -> [UInt8]? {
        guard let base64Blob = base64Blob, let blob = decodeCanonical(Array(base64Blob.utf8)) else {
            return nil
        }
        var reader = Reader(blob)
        guard let type = reader.string(), type == keyType, let key = reader.string(), key.count == keySize,
              reader.atEnd else {
            return nil
        }
        return key
    }

    /// What the key signs (PROTOCOL.sshsig): the magic, then the namespace, the empty reserved field, the hash name
    /// and the SHA-512 of the message, each as an SSH string.
    static func signedData(_ message: Data, namespace: String) -> [UInt8] {
        let digest = Array(SHA512.hash(data: message))
        var out = magic
        out += sshString(Array(namespace.utf8))
        out += sshString([])
        out += sshString(hashName)
        out += sshString(digest)
        return out
    }

    /// Whether armoured is a signature over message by publicKey (32 bytes) in namespace.
    static func verify(_ message: Data, armoured: Data, publicKey: [UInt8], namespace: String) -> Bool {
        guard publicKey.count == keySize, !namespace.isEmpty, let blob = dearmor([UInt8](armoured)) else {
            return false
        }
        var reader = Reader(blob)
        guard let head = reader.raw(magic.count), head == magic, reader.u32() == 1,
              let signer = reader.string(),
              let signedNamespace = reader.string(),
              let reserved = reader.string(),
              let hash = reader.string(),
              let signature = reader.string(),
              reader.atEnd else {
            return false
        }
        guard signer == sshString(keyType) + sshString(publicKey), signedNamespace == Array(namespace.utf8),
              reserved.isEmpty, hash == hashName else {
            return false
        }
        var inner = Reader(signature)
        guard let type = inner.string(), type == keyType, let raw = inner.string(), raw.count == signatureSize,
              inner.atEnd else {
            return false
        }
        guard let key = try? Curve25519.Signing.PublicKey(rawRepresentation: publicKey) else {
            return false
        }
        return key.isValidSignature(Data(raw), for: Data(signedData(message, namespace: namespace)))
    }
}
