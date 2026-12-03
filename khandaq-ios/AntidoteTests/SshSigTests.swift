// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 15): the iPhone verifies the signature of the update manifest as the desktop and Android do, against
 tools/updates/sshsig_vectors.json (25 cases of one throwaway key), and trusts the release key published on
 khandaq.org, which is not the key of the vectors. The test bundle carries a copy of the vectors; it must be the
 repository's file byte for byte.
 */
final class SshSigTests: XCTestCase {
    private static let repositoryRoot = URL(fileURLWithPath: #file)
        .deletingLastPathComponent()
        .appendingPathComponent("../..")
        .standardized

    private var vectors: [String: Any] = [:]

    override func setUpWithError() throws {
        try super.setUpWithError()
        let url = try XCTUnwrap(Bundle(for: SshSigTests.self).url(forResource: "sshsig_vectors", withExtension: "json"),
                                "sshsig_vectors.json is not a resource of the tests")
        let object = try JSONSerialization.jsonObject(with: Data(contentsOf: url), options: [])
        vectors = try XCTUnwrap(object as? [String: Any])
    }

    private func cases() throws -> [[String: Any]] {
        return try XCTUnwrap(vectors["cases"] as? [[String: Any]])
    }

    private func verify(_ item: [String: Any], key: [UInt8]) throws -> Bool {
        let message = try XCTUnwrap(Data(base64Encoded: try XCTUnwrap(item["message"] as? String)))
        let signature = Data(try XCTUnwrap(item["signature"] as? String).utf8)
        let namespace = try XCTUnwrap(item["namespace"] as? String)
        return SshSig.verify(message, armoured: signature, publicKey: key, namespace: namespace)
    }

    func testTheCopyInTheTestsIsTheRepositorysFile() throws {
        let bundled = try XCTUnwrap(Bundle(for: SshSigTests.self).url(forResource: "sshsig_vectors", withExtension: "json"))
        let source = URL(fileURLWithPath: #file).deletingLastPathComponent().appendingPathComponent("sshsig_vectors.json")
        let repository = SshSigTests.repositoryRoot.appendingPathComponent("tools/updates/sshsig_vectors.json")
        guard FileManager.default.fileExists(atPath: repository.path) else {
            throw XCTSkip("the repository is not reachable from here: \(repository.path)")
        }
        let expected = try UpdateVectorsTests.sha256(of: repository)
        XCTAssertEqual(try UpdateVectorsTests.sha256(of: bundled), expected,
                       "the bundled vectors differ from tools/updates/sshsig_vectors.json")
        XCTAssertEqual(try UpdateVectorsTests.sha256(of: source), expected,
                       "AntidoteTests/sshsig_vectors.json differs from tools/updates/sshsig_vectors.json")
    }

    func testVerifiesAsTheVectorsSay() throws {
        let key = try XCTUnwrap(SshSig.ed25519Key(vectors["publicKey"] as? String))
        let all = try cases()
        XCTAssertEqual(all.count, 25)
        var wrong: [String] = []
        var valid = 0
        for item in all {
            let want = try XCTUnwrap(item["valid"] as? Bool)
            let got = try verify(item, key: key)
            if got != want {
                wrong.append("\(item["name"] as? String ?? "?"): \(got)")
            }
            valid += want ? 1 : 0
        }
        XCTAssertEqual(wrong.joined(separator: "\n"), "")
        XCTAssertTrue(valid > 0 && valid < all.count, "valid and invalid cases both")
    }

    func testTakesTheKeyOfTheSignatureIntoAccount() throws {
        // The other key verifies the one case it signed, and nothing signed by the key of the vectors.
        let other = try XCTUnwrap(SshSig.ed25519Key(vectors["otherKey"] as? String))
        var byOther = 0
        for item in try cases() {
            let name = try XCTUnwrap(item["name"] as? String)
            let got = try verify(item, key: other)
            XCTAssertEqual(got, name == "signed by another key", name)
            byOther += got ? 1 : 0
        }
        XCTAssertEqual(byOther, 1)
    }

    func testVerifiesWhatTheThrowawaySignerSigns() {
        let signer = UpdateTestSigner()
        let message = Data("{\"schema\": \"khandaq-update/2\"}\n".utf8)
        let signature = signer.sign(message, namespace: UpdatePolicy.namespace)
        XCTAssertTrue(SshSig.verify(message, armoured: signature, publicKey: signer.publicKey,
                                    namespace: UpdatePolicy.namespace))
        XCTAssertFalse(SshSig.verify(message, armoured: signature, publicKey: signer.publicKey,
                                     namespace: "khandaq-desktop-update"))
        XCTAssertFalse(SshSig.verify(message, armoured: signature, publicKey: UpdateTestSigner().publicKey,
                                     namespace: UpdatePolicy.namespace))
        var changed = [UInt8](message)
        changed[3] ^= 1
        XCTAssertFalse(SshSig.verify(Data(changed), armoured: signature, publicKey: signer.publicKey,
                                     namespace: UpdatePolicy.namespace))
        XCTAssertFalse(SshSig.verify(message, armoured: Data(), publicKey: signer.publicKey,
                                     namespace: UpdatePolicy.namespace))
        // The key the signer gives as a blob reads back as its 32 bytes.
        XCTAssertEqual(SshSig.ed25519Key(signer.publicKeyBlob), signer.publicKey)
    }

    func testTrustsThePublishedReleaseKeyAlone() throws {
        let published = SshSigTests.repositoryRoot.appendingPathComponent("web/downloads/KHANDAQ-RELEASE-SIGNING.pub")
        guard FileManager.default.fileExists(atPath: published.path) else {
            throw XCTSkip("the repository is not reachable from here: \(published.path)")
        }
        let text = try XCTUnwrap(String(data: try Data(contentsOf: published), encoding: .ascii))
        let fields = text.trimmingCharacters(in: .whitespacesAndNewlines)
            .components(separatedBy: .whitespaces).filter { !$0.isEmpty }
        XCTAssertGreaterThanOrEqual(fields.count, 2)
        XCTAssertEqual(fields.first, "ssh-ed25519")
        XCTAssertEqual(fields.count > 1 ? fields[1] : nil, UpdateCheck.releaseKey)
        let release = try XCTUnwrap(SshSig.ed25519Key(UpdateCheck.releaseKey))
        XCTAssertEqual(release.count, 32)
        XCTAssertNotEqual(UpdateCheck.releaseKey, vectors["publicKey"] as? String,
                          "the vectors are signed by a throwaway key")
        let first = try XCTUnwrap(try cases().first)
        XCTAssertFalse(try verify(first, key: release))
        // The app trusts the release key and no other.
        XCTAssertEqual(UpdateFlow.appSetup().keys, [release])
    }

    func testReadsOnlyAnEd25519KeyBlob() throws {
        XCTAssertNil(SshSig.ed25519Key(nil))
        XCTAssertNil(SshSig.ed25519Key(""))
        let release = UpdateCheck.releaseKey
        XCTAssertNil(SshSig.ed25519Key(String(release.dropLast(4))))
        XCTAssertNil(SshSig.ed25519Key(release + "AAAA"))
        let key = try XCTUnwrap(SshSig.ed25519Key(release))
        let blob = SshSig.sshString(Array("ssh-ed25519".utf8)) + SshSig.sshString(key)
        XCTAssertEqual(SshSig.ed25519Key(Data(blob).base64EncodedString()), key)
        let rsa = SshSig.sshString(Array("ssh-rsa".utf8)) + SshSig.sshString(key)
        XCTAssertNil(SshSig.ed25519Key(Data(rsa).base64EncodedString()))
    }
}
