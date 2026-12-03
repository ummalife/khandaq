// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Foundation
@testable import Antidote

/**
 KHANDAQ (task 15): a throwaway Ed25519 key of CryptoKit, made for one test run and never written anywhere, that signs
 as ssh-keygen -Y sign does (SSHSIG, sha512), as Android's UpdateTestSigner.
 */
final class UpdateTestSigner {
    private let key = Curve25519.Signing.PrivateKey()

    /// The 32 bytes of the public key.
    var publicKey: [UInt8] {
        return [UInt8](key.publicKey.rawRepresentation)
    }

    /// The public key as an OpenSSH blob in base64 ("AAAAC3NzaC1lZDI1NTE5AAAAI...").
    var publicKeyBlob: String {
        return Data(SshSig.sshString(Array("ssh-ed25519".utf8)) + SshSig.sshString(publicKey)).base64EncodedString()
    }

    /// The armoured SSHSIG over message in namespace, as ssh-keygen writes it.
    func sign(_ message: Data, namespace: String) -> Data {
        let type = Array("ssh-ed25519".utf8)
        let magic = Array("SSHSIG".utf8)
        let space = Array(namespace.utf8)
        let hashName = Array("sha512".utf8)
        let digest = [UInt8](SHA512.hash(data: message))
        var signed: [UInt8] = magic
        signed += SshSig.sshString(space)
        signed += SshSig.sshString([])
        signed += SshSig.sshString(hashName)
        signed += SshSig.sshString(digest)
        // Ed25519 is deterministic; CryptoKit's signature(for:) only throws for a key it cannot use.
        let raw = [UInt8]((try? key.signature(for: Data(signed))) ?? Data())
        let signer = SshSig.sshString(type) + SshSig.sshString(publicKey)
        let signature = SshSig.sshString(type) + SshSig.sshString(raw)
        var blob: [UInt8] = magic
        blob += [0, 0, 0, 1]
        blob += SshSig.sshString(signer)
        blob += SshSig.sshString(space)
        blob += SshSig.sshString([])
        blob += SshSig.sshString(hashName)
        blob += SshSig.sshString(signature)
        let base64 = Array(Data(blob).base64EncodedString().utf8)
        var armour = Array("-----BEGIN SSH SIGNATURE-----\n".utf8)
        var at = 0
        while at < base64.count {
            let stop = min(base64.count, at + 70)
            armour += base64[at..<stop]
            armour.append(0x0A)
            at = stop
        }
        armour += Array("-----END SSH SIGNATURE-----\n".utf8)
        return Data(armour)
    }
}
