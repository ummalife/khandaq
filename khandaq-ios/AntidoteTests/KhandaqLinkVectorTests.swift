// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (links, task 11): the link contract (docs/LINKS.md §14.1). Every case of tools/links/link_vectors.json,
 the five sections, the constants and the messages, against the Swift port. The test bundle carries a copy of the
 vectors; it must be the repository's file byte for byte, so a change of the contract cannot pass here unseen.
 `display_name` and the names in built links go through the names contract (docs/NAMES.md, KhandaqNames): no case is
 skipped.
 */
final class KhandaqLinkVectorTests: XCTestCase {
    private static let repositoryVectors = URL(fileURLWithPath: #file)
        .deletingLastPathComponent()
        .appendingPathComponent("../../tools/links/link_vectors.json")
        .standardized

    private var vectors: [String: Any] = [:]

    override func setUpWithError() throws {
        try super.setUpWithError()
        let url = try XCTUnwrap(Bundle(for: KhandaqLinkVectorTests.self).url(forResource: "link_vectors", withExtension: "json"),
                                "link_vectors.json is not a resource of the tests")
        let object = try JSONSerialization.jsonObject(with: Data(contentsOf: url), options: [])
        vectors = try XCTUnwrap(object as? [String: Any])
    }

    func testTheCopyInTheTestsIsTheRepositorysFile() throws {
        let bundled = try XCTUnwrap(Bundle(for: KhandaqLinkVectorTests.self).url(forResource: "link_vectors", withExtension: "json"))
        let source = URL(fileURLWithPath: #file).deletingLastPathComponent().appendingPathComponent("link_vectors.json")
        let repository = KhandaqLinkVectorTests.repositoryVectors
        guard FileManager.default.fileExists(atPath: repository.path) else {
            throw XCTSkip("the repository is not reachable from here: \(repository.path)")
        }
        let expected = try sha256(of: repository)
        XCTAssertEqual(try sha256(of: bundled), expected, "the bundled vectors differ from tools/links/link_vectors.json")
        XCTAssertEqual(try sha256(of: source), expected, "AntidoteTests/link_vectors.json differs from tools/links/link_vectors.json")
    }

    func testTheConstantsAreTheContracts() throws {
        XCTAssertEqual(vectors["contract_version"] as? Int, 1)
        let constants = try XCTUnwrap(vectors["constants"] as? [String: Any])
        XCTAssertEqual(constants["host"] as? String, KhandaqLink.host)
        XCTAssertEqual(constants["app_scheme"] as? String, KhandaqLink.appScheme)
        XCTAssertEqual(constants["legacy_scheme"] as? String, KhandaqLink.legacyScheme)
        XCTAssertEqual(constants["max_input_chars"] as? Int, KhandaqLink.maxInputChars)
        XCTAssertEqual(constants["check_hex_chars"] as? Int, KhandaqLink.checkHexChars)
        XCTAssertEqual((constants["pending_ttl_seconds"] as? NSNumber)?.int64Value, KhandaqLink.pendingTTLSeconds)
        XCTAssertEqual(constants["reserved_kinds"] as? [String], KhandaqLink.reservedKinds)
        let kinds = try XCTUnwrap(constants["kinds"] as? [String: [String: Int]])
        XCTAssertEqual(Set(kinds.keys), Set(KhandaqLink.kinds.keys))
        for (kind, spec) in kinds {
            let ours = try XCTUnwrap(KhandaqLink.kinds[kind])
            XCTAssertEqual(spec["max_version"], ours.maxVersion, kind)
            XCTAssertEqual(spec["id_hex"], ours.idHex, kind)
            XCTAssertEqual(spec["name_max_bytes"], ours.nameMaxBytes, kind)
        }
        // The app the site's AASA names is this one.
        XCTAssertEqual(constants["ios_app_id"] as? String, "DQRPWB97AB." + (Bundle.main.bundleIdentifier ?? ""))
    }

    func testTheMessagesAreTheContractsInEnglishAndRussian() throws {
        let messages = try XCTUnwrap(vectors["messages"] as? [String: [String: String]])
        XCTAssertEqual(Set(messages.keys), ["damaged", "update", "not_khandaq"])
        for language in ["en", "ru"] {
            let table = try strings(language)
            for (key, texts) in messages {
                XCTAssertEqual(table["link_error_" + key], texts[language], "\(language): \(key)")
            }
        }
    }

    func testEveryParseCase() throws {
        let cases = try section("parse_cases")
        XCTAssertEqual(cases.count, 157)
        for item in cases {
            let input = try XCTUnwrap(item["input"] as? String)
            try compare(KhandaqLink.parse(input), with: item, id: item["id"] as? String ?? input)
        }
    }

    func testEveryFindCase() throws {
        let cases = try section("find_cases")
        XCTAssertEqual(cases.count, 15)
        for item in cases {
            let text = try XCTUnwrap(item["text"] as? String)
            try compare(KhandaqLink.find(text), with: item, id: item["id"] as? String ?? text)
        }
    }

    func testEveryBuildCase() throws {
        let cases = try section("build_cases")
        XCTAssertEqual(cases.count, 14)
        var named = 0
        for item in cases {
            let id = item["id"] as? String ?? ""
            let kind = try XCTUnwrap(item["kind"] as? String)
            let ident = try XCTUnwrap(item["ident"] as? String)
            let name = item["name"] as? String
            let expect = try XCTUnwrap(item["expect"] as? [String: Any])
            if let error = expect["error"] as? String {
                XCTAssertThrowsError(try KhandaqLink.build(kind: kind, ident: ident, name: name), id) { thrown in
                    XCTAssertEqual((thrown as? KhandaqLink.BuildError)?.contractText, error, id)
                }
                continue
            }
            let web = try KhandaqLink.build(kind: kind, ident: ident, name: name)
            let scheme = try KhandaqLink.build(kind: kind, ident: ident, name: name, form: .scheme)
            let expectedWeb = try XCTUnwrap(expect["web"] as? String)
            let unnamedWeb = try KhandaqLink.build(kind: kind, ident: ident, name: nil)
            if expectedWeb != unnamedWeb {
                named += 1
            }
            XCTAssertEqual(web, expectedWeb, id)
            XCTAssertEqual(scheme, expect["scheme"] as? String, id)
            // What a link builds parses back to itself.
            XCTAssertEqual(KhandaqLink.parse(web).target?.canonical, web, id)
            XCTAssertEqual(KhandaqLink.parse(scheme).target?.canonical, web, id)
        }
        XCTAssertEqual(named, 7, "the build cases that put a name in the link")
    }

    func testEveryRouteCase() throws {
        let cases = try section("route_cases")
        XCTAssertEqual(cases.count, 25)
        for item in cases {
            let id = item["id"] as? String ?? ""
            let link = try XCTUnwrap(item["link"] as? String)
            let state = try XCTUnwrap(item["state"] as? [String: String])
            let app = try XCTUnwrap(KhandaqLinkRoute.AppState(rawValue: state["app"] ?? ""), id)
            let relation = try XCTUnwrap(KhandaqLinkRoute.Relation(rawValue: state["relation"] ?? ""), id)
            let expect = try XCTUnwrap(item["expect"] as? [String: Any])
            var asked = false
            let decision = KhandaqLinkRoute.route(link, app: app, selfPublicKey: state["self_public_key"] ?? "", relation: { _ in
                asked = true
                return relation
            })
            switch decision {
                case .ignore:
                    XCTAssertEqual(expect["do"] as? String, "ignore", id)
                case .storePending(let pending):
                    XCTAssertEqual(expect["do"] as? String, "store_pending", id)
                    XCTAssertEqual(expect["pending"] as? String, pending, id)
                case .showError(let message, let refusal, _):
                    XCTAssertEqual(expect["do"] as? String, "show_error", id)
                    XCTAssertEqual(expect["message"] as? String, message.rawValue, id)
                    XCTAssertEqual(expect["code"] as? String, refusal.rawValue, id)
                case .showCard(let card, _):
                    XCTAssertEqual(expect["do"] as? String, "show_card", id)
                    XCTAssertEqual(expect["card"] as? String, card.kind, id)
                    XCTAssertEqual(expect["state"] as? String, card.state.rawValue, id)
                    XCTAssertEqual(expect["actions"] as? [String], card.actions.map { $0.rawValue }, id)
                    XCTAssertEqual(expect["name_from"] as? String, card.nameFrom.rawValue, id)
                case .showAppearance:
                    // Kind `a` is not among the links of these vectors (docs/LINKS.md §2.1).
                    XCTFail("a look: \(id)")
            }
            // What the profile knows is asked only when there is a profile to ask.
            XCTAssertEqual(asked, app == .ready && KhandaqLink.parse(link).target != nil, id)
        }
    }

    func testEveryPendingCase() throws {
        let cases = try section("pending_cases")
        XCTAssertEqual(cases.count, 5)
        for item in cases {
            let id = item["id"] as? String ?? ""
            let storedAt = try XCTUnwrap(item["stored_at"] as? NSNumber).int64Value
            let now = try XCTUnwrap(item["now"] as? NSNumber).int64Value
            let due = KhandaqLink.pendingIsDue(storedAt: storedAt, now: now)
            XCTAssertEqual(due ? "deliver" : "expire", item["expect"] as? String, id)
        }
    }

    /// The identities of the vectors check out as Tox IDs where they should.
    func testTheIdentitiesOfTheVectors() throws {
        let identities = try XCTUnwrap(vectors["identities"] as? [String: String])
        XCTAssertTrue(AirToxId.checkMatches(try XCTUnwrap(identities["isa_tox_id"])))
        XCTAssertTrue(AirToxId.checkMatches(try XCTUnwrap(identities["self_tox_id"])))
        XCTAssertFalse(AirToxId.checkMatches(try XCTUnwrap(identities["isa_tox_id_bad_checksum"])))
    }

    // MARK: - Helpers

    private func section(_ name: String) throws -> [[String: Any]] {
        return try XCTUnwrap(vectors[name] as? [[String: Any]], name)
    }

    /// One parse or find case, field by field.
    private func compare(_ parsed: KhandaqLink.Parsed, with item: [String: Any], id: String) throws {
        let expect = try XCTUnwrap(item["expect"] as? [String: Any], id)
        let ok = try XCTUnwrap(expect["ok"] as? Bool, id)
        switch parsed {
            case .refused(let refusal, let damage):
                XCTAssertFalse(ok, "\(id): refused as \(refusal.rawValue)")
                XCTAssertEqual(expect["code"] as? String, refusal.rawValue, id)
                XCTAssertEqual(expect["detail"] as? String, damage?.rawValue, id)
            case .link(let target):
                XCTAssertTrue(ok, "\(id): parsed, expected \(expect["code"] ?? "")")
                guard ok else {
                    return
                }
                XCTAssertEqual(expect["kind"] as? String, target.kind, id)
                XCTAssertEqual(expect["version"] as? Int, target.version, id)
                XCTAssertEqual(expect["form"] as? String, target.form.rawValue, id)
                XCTAssertEqual(expect["canonical"] as? String, target.canonical, id)
                XCTAssertEqual(expect["label"] as? String, target.label, id)
                let fields = try XCTUnwrap(expect["target"] as? [String: Any], id)
                XCTAssertEqual(fields["name_hint"] as? String, target.nameHint, id)
                if target.kind == "u" {
                    XCTAssertEqual(fields["tox_id"] as? String, target.ident, id)
                    XCTAssertEqual(fields["public_key"] as? String, target.publicKey, id)
                    XCTAssertEqual(fields["nospam"] as? String, target.nospam, id)
                }
                else {
                    XCTAssertEqual(fields["group_key"] as? String, target.ident, id)
                    XCTAssertNil(target.nospam, id)
                }
                // What every client relies on: the canonical link parses back to the same target, and pasted alone
                // it is found as it parses.
                let again = KhandaqLink.parse(target.canonical)
                XCTAssertEqual(again.target?.kind, target.kind, id)
                XCTAssertEqual(again.target?.ident, target.ident, id)
                XCTAssertEqual(again.target?.nameHint, target.nameHint, id)
                XCTAssertEqual(again.target?.canonical, target.canonical, id)
                XCTAssertEqual(KhandaqLink.find(target.canonical), again, id)
                XCTAssertEqual(target.displayName, try XCTUnwrap(expect["display_name"] as? String, id), id)
        }
    }

    private func sha256(of url: URL) throws -> String {
        return SHA256.hash(data: try Data(contentsOf: url)).map { String(format: "%02x", $0) }.joined()
    }

    private func strings(_ language: String) throws -> [String: String] {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil, forLocalization: language),
                                 language)
        return try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String], language)
    }
}
