// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 27, docs/DESIGN-emoji.md): the port of tools/emoji/emoji_reference.py against every vector of
/// tools/emoji/emoji_vectors.json.
final class EmojiRulesTests: XCTestCase {
    private var vectors: [String: Any] = [:]

    override func setUpWithError() throws {
        vectors = try AppearanceCascadeTests.json("tools/emoji/emoji_vectors.json")
    }

    private func cases(_ key: String) throws -> [[String: Any]] {
        return try XCTUnwrap(vectors[key] as? [[String: Any]], key)
    }

    func testTheTablesAreTheRulesOfTheVectors() throws {
        XCTAssertEqual(EmojiRulesTables.rulesSHA256, try XCTUnwrap(vectors["rules_sha256"] as? String))
    }

    func testUnits() throws {
        let all = try cases("units")
        XCTAssertEqual(all.count, 20)
        for item in all {
            let text = try XCTUnwrap(item["text"] as? String)
            XCTAssertEqual(EmojiRules.units(of: text), try XCTUnwrap(item["units"] as? [String]), "units of \(text)")
        }
    }

    func testEveryEmojiOfEveryClass() throws {
        let classes = try XCTUnwrap(vectors["classes"] as? [String: [String]])
        var seen = 0
        for (name, items) in classes {
            let kind = try XCTUnwrap(EmojiRules.Kind(rawValue: name))
            for item in items {
                seen += 1
                XCTAssertEqual(EmojiRules.units(of: item).count, 1, "one unit: \(item)")
                XCTAssertEqual(EmojiRules.classify(item), kind, "class of \(item)")
                XCTAssertEqual(EmojiRules.offered(item, hidingLivingBeings: false), kind != .removed, "offered \(item)")
                XCTAssertEqual(EmojiRules.offered(item, hidingLivingBeings: true), kind == .shown, "offered on \(item)")
            }
        }
        XCTAssertEqual(seen, 4018)
    }

    func testDrawnWithTheSettingOffAndOn() throws {
        for item in try cases("drawn") {
            let text = try XCTUnwrap(item["text"] as? String)
            XCTAssertEqual(EmojiRules.drawn(text, hidingLivingBeings: false), item["off"] as? String, "off: \(text)")
            XCTAssertEqual(EmojiRules.drawn(text, hidingLivingBeings: true), item["on"] as? String, "on: \(text)")
        }
    }

    func testTyped() throws {
        for item in try cases("typed") {
            let text = try XCTUnwrap(item["text"] as? String)
            XCTAssertEqual(EmojiRules.typed(text), item["typed"] as? String, "typed: \(text)")
        }
    }

    func testTheLineEmojiHidden() throws {
        for item in try cases("hidden_note") {
            let text = try XCTUnwrap(item["text"] as? String)
            XCTAssertEqual(EmojiRules.hiddenNote(text, hidingLivingBeings: false), item["off"] as? Bool, "off: \(text)")
            XCTAssertEqual(EmojiRules.hiddenNote(text, hidingLivingBeings: true), item["on"] as? Bool, "on: \(text)")
        }
    }

    func testOffered() throws {
        for item in try cases("offered") {
            let text = try XCTUnwrap(item["item"] as? String)
            XCTAssertEqual(EmojiRules.offered(text, hidingLivingBeings: false), item["off"] as? Bool, "off: \(text)")
            XCTAssertEqual(EmojiRules.offered(text, hidingLivingBeings: true), item["on"] as? Bool, "on: \(text)")
        }
    }

    func testQuickReactions() throws {
        let quick = try XCTUnwrap(vectors["quick_reactions"] as? [String: [String]])
        XCTAssertEqual(EmojiRules.quickReactions(hidingLivingBeings: false), quick["off"])
        XCTAssertEqual(EmojiRules.quickReactions(hidingLivingBeings: true), quick["on"])
        XCTAssertEqual(ChatReactionBar.quickReactions(hidingLivingBeings: false), quick["off"])
        XCTAssertEqual(ChatReactionBar.quickReactions(hidingLivingBeings: true), quick["on"])
    }
}
