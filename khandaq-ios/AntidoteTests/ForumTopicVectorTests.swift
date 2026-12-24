// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 to 12.4 and 12.8): OCTForumTopicRules against
/// tools/topics/topic_vectors.json, the vectors its reference writes: "blocks" read and written, "events" read and
/// written in the writer's language, "fileIds" read in a group and outside one, and "where" a message stands. The
/// constants are the vectors' own, and a text is read by its code points as the reference reads it. Foundation and the
/// rules alone, so the same file runs with macOS xctest.
final class ForumTopicVectorTests: XCTestCase {
    private static var loaded: [String: Any]?

    private func vectors() throws -> [String: Any] {
        if let loaded = ForumTopicVectorTests.loaded {
            return loaded
        }
        let read = try AppearanceCascadeTests.json("tools/topics/topic_vectors.json")
        ForumTopicVectorTests.loaded = read
        return read
    }

    private func constants() throws -> [String: Any] {
        return try XCTUnwrap(try vectors()["constants"] as? [String: Any])
    }

    private func family(_ name: String) throws -> [[String: Any]] {
        let cases = try XCTUnwrap(try vectors()[name] as? [[String: Any]], name)
        XCTAssertFalse(cases.isEmpty, "\(name) has cases")
        return cases
    }

    /// A string of the vectors; nil for null and for no key.
    private func string(_ object: [String: Any], _ key: String) -> String? {
        return object[key] as? String
    }

    private func bytes(_ hex: String) -> Data {
        var out = Data()
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            out.append(UInt8(hex[index..<next], radix: 16) ?? 0)
            index = next
        }
        return out
    }

    private func hex(_ data: Data) -> String {
        return data.map { String(format: "%02X", $0) }.joined()
    }

    private func utf8(_ hex: String?) -> String? {
        return hex.map { String(decoding: bytes($0), as: UTF8.self) }
    }

    func testTheConstantsAreThoseOfTheVectors() throws {
        let constants = try self.constants()
        XCTAssertEqual(kOCTForumTopicBlockPrefix, constants["blockPrefix"] as? String)
        XCTAssertEqual(kOCTForumTopicEventPrefix, constants["eventPrefix"] as? String)
        XCTAssertEqual(Int(kOCTForumTopicTitleMaxBytes), constants["titleMaxBytes"] as? Int)
        XCTAssertEqual(Int(kOCTForumTopicIconMaxBytes), constants["iconMaxBytes"] as? Int)
        XCTAssertEqual(Int(kOCTForumTopicAtMaxDigits), constants["atMaxDigits"] as? Int)
        XCTAssertEqual(Int(kOCTForumTopicIdDigits), 16)
        XCTAssertEqual([kOCTForumTopicOpNew, kOCTForumTopicOpEdit, kOCTForumTopicOpClose, kOCTForumTopicOpOpen],
                       constants["ops"] as? [String])
        // The block of rule 1: 24 bytes of ASCII with its line feed.
        let block = OCTForumTopicRules.writeBlock(topic: "91afa260d5159acd", text: "")
        XCTAssertEqual(block.map { $0.utf8.count }, constants["blockBytes"] as? Int)
        XCTAssertEqual((constants["tags"] as? [String: String])?["topic"], "4B515401")
    }

    func testTheBlocksReadAndWriteAsTheReferenceDoes() throws {
        let cases = try family("blocks")
        for one in cases {
            let id = try XCTUnwrap(string(one, "id"))
            let text = try XCTUnwrap(string(one, "text"), id)
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            let block = OCTForumTopicRules.readBlock(text)
            let topic = string(expect, "topic")
            XCTAssertEqual(block.topic, topic, "\(id): the topic")
            if topic != nil {
                XCTAssertNil(block.reason, id)
                XCTAssertEqual(block.rest, string(expect, "rest"), "\(id): the rest")
                XCTAssertEqual(OCTForumTopicRules.withoutBlock(text), string(expect, "rest"), id)
            }
            else {
                XCTAssertEqual(block.reason, string(expect, "reason"), "\(id): why")
                XCTAssertEqual(block.rest, text, "\(id): read whole")
                XCTAssertEqual(OCTForumTopicRules.withoutBlock(text), text, id)
            }
            if let write = one["write"] as? [String: Any] {
                XCTAssertEqual(OCTForumTopicRules.writeBlock(topic: try XCTUnwrap(string(write, "topic"), id),
                                                             text: try XCTUnwrap(string(write, "words"), id)),
                               text, "\(id): written")
            }
        }
    }

    /// What the reference counts in code points, a text counts so here: a digit of two UTF-16 units is one.
    func testABlockIsReadByItsCodePoints() {
        let smile = "\u{1F642}"
        let sixteen = String(repeating: smile, count: 16)
        XCTAssertEqual(OCTForumTopicRules.readBlock("[KQ|t|\(sixteen)]\nHi").reason, "hex")
        XCTAssertEqual(OCTForumTopicRules.readBlock("[KQ|t|91afa260d5159ac\(smile)]\nHi").reason, "hex")
        XCTAssertEqual(OCTForumTopicRules.readBlock("[KQ|t|91afa260d5159ac\(smile)d]\nHi").reason, "length")
        XCTAssertEqual(OCTForumTopicRules.readBlock("[KQ|t|").reason, "length")
        XCTAssertEqual(OCTForumTopicRules.readBlock(nil).reason, "prefix")
        XCTAssertEqual(OCTForumTopicRules.readBlock(nil).rest, "")
        XCTAssertNil(OCTForumTopicRules.withoutBlock(nil))
        // A character of two code points is two: the block reads by the scalars, not by what Swift calls a character.
        XCTAssertEqual(OCTForumTopicRules.readBlock("[KQ|t|91afa260d5159ac\u{0064}\u{0301}]\nHi").reason, "length")
        XCTAssertFalse(OCTForumTopicRules.isTopicId("91AFA260D5159ACD"))
        XCTAssertFalse(OCTForumTopicRules.isTopicId("0000000000000000"))
        XCTAssertFalse(OCTForumTopicRules.isTopicId(kOCTForumTopicGeneral))
        XCTAssertFalse(OCTForumTopicRules.isTopicId(nil))
        XCTAssertTrue(OCTForumTopicRules.isTopicId("91afa260d5159acd"))
        XCTAssertNil(OCTForumTopicRules.writeBlock(topic: "91AFA260D5159ACD", text: "Hello"))
    }

    /// Rule 5: a search finds a text of a topic by what follows its block, never by the block alone.
    func testASearchNeverFindsATextByItsBlockAlone() {
        let text = "[KQ|t|91afa260d5159acd]\nHello"
        XCTAssertTrue(OCTForumTopicRules.findsOutsideBlock(text, needle: "hello"))
        XCTAssertTrue(OCTForumTopicRules.findsOutsideBlock(text, needle: "ELL"))
        XCTAssertFalse(OCTForumTopicRules.findsOutsideBlock(text, needle: "91afa"))
        XCTAssertFalse(OCTForumTopicRules.findsOutsideBlock(text, needle: "kq|t"))
        XCTAssertFalse(OCTForumTopicRules.findsOutsideBlock(text, needle: "]\nH"))
        // A text with no block is found as it was, by any of its words, markup too.
        XCTAssertTrue(OCTForumTopicRules.findsOutsideBlock("[KQ|t|91AFA260D5159ACD]\nHi", needle: "91afa"))
        XCTAssertTrue(OCTForumTopicRules.findsOutsideBlock("Hello", needle: "hello"))
    }

    private func wireLanguage(_ language: String, constants: [String: Any]) -> String {
        let languages = constants["wireLanguages"] as? [String] ?? []
        return languages.contains(language) ? language : "en"
    }

    func testTheEventsReadAndWriteAsTheReferenceDoes() throws {
        let constants = try self.constants()
        let sentences = try XCTUnwrap(constants["sentences"] as? [String: [String: String]])
        let unnamed = try XCTUnwrap(constants["unnamed"] as? [String: String])
        var written = 0
        for one in try family("events") {
            let id = try XCTUnwrap(string(one, "id"))
            let text = try XCTUnwrap(string(one, "text"), id)
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            let read = OCTForumTopicRules.readEvent(text)
            guard let event = expect["event"] as? [String: Any] else {
                XCTAssertNil(read.event, "\(id): no event")
                XCTAssertEqual(read.reason, string(expect, "reason"), "\(id): why")
                continue
            }
            guard let got = read.event else {
                XCTFail("\(id): an event, not \(read.reason ?? "nil")")
                continue
            }
            XCTAssertNil(read.reason, id)
            XCTAssertEqual(got.topic, string(event, "topic"), id)
            XCTAssertEqual(got.op, string(event, "op"), id)
            // Up to 2^64 - 1: the number as the vectors write it.
            XCTAssertEqual(String(got.at), (event["at"] as? NSNumber)?.stringValue, id)
            XCTAssertEqual(got.icon, string(event, "icon"), id)
            if let titleHex = string(event, "titleHex") {
                XCTAssertEqual(got.title.map { hex(Data($0.utf8)) }, titleHex, id)
                XCTAssertEqual(got.title, string(event, "title"), id)
            }
            else {
                XCTAssertNil(got.title, id)
            }
            if let write = one["write"] as? [String: Any] {
                let op = try XCTUnwrap(string(write, "op"), id)
                let language = wireLanguage(try XCTUnwrap(string(write, "language"), id), constants: constants)
                let at = try XCTUnwrap((write["at"] as? NSNumber)?.uint64Value, id)
                XCTAssertEqual(OCTForumTopicRules.writeEvent(topic: try XCTUnwrap(string(write, "topic"), id),
                                                             op: op,
                                                             at: at,
                                                             icon: try XCTUnwrap(string(write, "icon"), id),
                                                             title: utf8(string(write, "titleHex")),
                                                             sentence: try XCTUnwrap(sentences[language]?[op], id),
                                                             unnamed: try XCTUnwrap(unnamed[language], id),
                                                             heldTitle: utf8(string(write, "heldTitleHex"))),
                               text, "\(id): written")
                written += 1
            }
        }
        XCTAssertGreaterThan(written, 0)
    }

    /// An event is a text of its own: a block before it makes it a text of that topic, never an event.
    func testAnEventNeverReadsBehindABlockAndATextWithoutItsPrefixIsNone() {
        XCTAssertEqual(OCTForumTopicRules.readEvent(nil).reason, "prefix")
        XCTAssertEqual(OCTForumTopicRules.readEvent("Hello").reason, "prefix")
        let behind = OCTForumTopicRules.writeBlock(topic: "5e36ec6f20716a9c",
                                                   text: "[KQ|tc|91afa260d5159acd|close|1798106400||]\nx")
        XCTAssertNotNil(behind)
        XCTAssertEqual(OCTForumTopicRules.readEvent(behind).reason, "prefix")
        // The strict reading of UTF-8 takes 4 bytes but nothing past U+10FFFF, no surrogate, no overlong form.
        XCTAssertTrue(OCTForumTopicRules.validUtf8(Data([0xF4, 0x8F, 0xBF, 0xBF])))
        XCTAssertFalse(OCTForumTopicRules.validUtf8(Data([0xF4, 0x90, 0x80, 0x80])))
        XCTAssertFalse(OCTForumTopicRules.validUtf8(Data([0xE2, 0x82])))
        XCTAssertFalse(OCTForumTopicRules.validUtf8(Data([0xC0, 0x80])))
        XCTAssertFalse(OCTForumTopicRules.validUtf8(Data([0xED, 0xA0, 0x80])))
        XCTAssertTrue(OCTForumTopicRules.validUtf8(Data([0xED, 0x9F, 0xBF])))
        XCTAssertTrue(OCTForumTopicRules.iconOk("\u{1F4DA}"))
        XCTAssertTrue(OCTForumTopicRules.iconOk(""))
        XCTAssertTrue(OCTForumTopicRules.iconOk("#\u{FE0F}\u{20E3}"))
        XCTAssertFalse(OCTForumTopicRules.iconOk("#"))
        // A title is canonical base64url of 1 to 128 bytes, read back to the same characters.
        XCTAssertEqual(OCTForumTopicRules.base64url(Data("Lessons".utf8)), "TGVzc29ucw")
        XCTAssertEqual(OCTForumTopicRules.data(ofBase64url: "TGVzc29ucw"), Data("Lessons".utf8))
        XCTAssertNil(OCTForumTopicRules.data(ofBase64url: "TGVzc29ucx"))
        XCTAssertNil(OCTForumTopicRules.data(ofBase64url: "TGVzc29ucw=="))
        XCTAssertEqual(OCTForumTopicRules.title(ofBytes: Data("Lessons".utf8)), "Lessons")
        XCTAssertNil(OCTForumTopicRules.title(ofBytes: Data()))
        XCTAssertNil(OCTForumTopicRules.title(ofBytes: Data(repeating: 0x61, count: 129)))
        XCTAssertEqual(OCTForumTopicRules.title(ofBytes: Data(repeating: 0x61, count: 128))?.utf8.count, 128)
        XCTAssertTrue(OCTForumTopicRules.opNames(kOCTForumTopicOpNew))
        XCTAssertTrue(OCTForumTopicRules.opNames(kOCTForumTopicOpEdit))
        XCTAssertFalse(OCTForumTopicRules.opNames(kOCTForumTopicOpClose))
        XCTAssertFalse(OCTForumTopicRules.opNames(kOCTForumTopicOpOpen))
        XCTAssertEqual(OCTForumTopicRules.sentence("Topic closed: «%1»", title: "News[KQ/end]", unnamed: "Unnamed topic"),
                       "Topic closed: «News»")
        XCTAssertEqual(OCTForumTopicRules.sentence("Topic closed: «%1»", title: "[KQ/[KQ/end]end]", unnamed: "Unnamed topic"),
                       "Topic closed: «»")
        XCTAssertEqual(OCTForumTopicRules.sentence("Topic closed: «%1»", title: nil, unnamed: "Unnamed topic"),
                       "Topic closed: «Unnamed topic»")
    }

    /// A title is read code point by code point, as the reference decodes its bytes: a U+FEFF that opens them stays
    /// in it, where the decoding of a string would drop it.
    func testATitleKeepsEveryCodePointOfItsBytes() {
        func scalars(_ bytes: [UInt8]) -> [UInt32]? {
            return OCTForumTopicRules.title(ofBytes: Data(bytes))?.unicodeScalars.map { $0.value }
        }
        XCTAssertEqual(scalars([0xEF, 0xBB, 0xBF, 0x4E, 0x65, 0x77, 0x73]), [0xFEFF, 0x4E, 0x65, 0x77, 0x73])
        XCTAssertEqual(scalars([0xEF, 0xBB, 0xBF]), [0xFEFF])
        XCTAssertEqual(scalars([0x4E, 0xEF, 0xBB, 0xBF]), [0x4E, 0xFEFF])
        XCTAssertEqual(scalars([0xC3, 0xA9, 0xE2, 0x82, 0xAC, 0xF0, 0x9F, 0x93, 0x9A]), [0xE9, 0x20AC, 0x1F4DA])
        XCTAssertEqual(scalars([0xF4, 0x8F, 0xBF, 0xBF]), [0x10FFFF])
        XCTAssertNil(scalars([0xE2, 0x82]))
        XCTAssertNil(scalars([0x4E, 0x01]))
    }

    func testAFileIdNamesItsTopicInAGroupAndNowhereElse() throws {
        for one in try family("fileIds") {
            let id = try XCTUnwrap(string(one, "id"))
            let hex = try XCTUnwrap(string(one, "hex"), id)
            let group = string(one, "chat") == "group"
            let topic = string(try XCTUnwrap(one["expect"] as? [String: Any], id), "topic")
            XCTAssertEqual(OCTForumTopicRules.fileTopic(ofId: hex, inGroup: group), topic, id)
            XCTAssertEqual(OCTForumTopicRules.fileTopic(ofId: hex.lowercased(), inGroup: group), topic,
                           "\(id): in small letters too")
            XCTAssertNil(OCTForumTopicRules.fileTopic(ofId: hex, inGroup: false), "\(id): outside a group")
        }
        XCTAssertNil(OCTForumTopicRules.fileTopic(ofId: nil, inGroup: true))
        XCTAssertNil(OCTForumTopicRules.fileTopic(ofId: "4B51540191AFA260D5159ACD", inGroup: true))
        XCTAssertNil(OCTForumTopicRules.fileTopic(ofId: "not hex", inGroup: true))
    }

    private func kind(_ name: String?) throws -> OCTForumTopicKind {
        switch name {
            case "text"?:
                return .text
            case "file"?:
                return .file
            case "caption"?:
                return .caption
            case "forwardLine"?:
                return .forwardLine
            case "edit"?:
                return .edit
            case "reaction"?:
                return .reaction
            case "deletion"?:
                return .deletion
            default:
                throw NSError(domain: "ForumTopicVectorTests", code: 1,
                              userInfo: [NSLocalizedDescriptionKey: "a kind this test does not know: \(name ?? "nil")"])
        }
    }

    func testAMessageStandsWhereTheReferencePutsIt() throws {
        let cases = try family("where")
        var seen = 0
        for one in cases {
            let id = try XCTUnwrap(string(one, "id"))
            let held = Set(try XCTUnwrap(one["held"] as? [String], id))
            let m = try XCTUnwrap(one["message"] as? [String: Any], id)
            let message = OCTForumTopicMessage()
            message.kind = try kind(string(m, "kind"))
            message.text = string(m, "text")
            message.fileId = string(m, "fileId")
            message.isPrivate = (m["private"] as? Bool) ?? false
            message.targetStandsIn = string(m, "targetStandsIn")
            if let quoted = m["quoted"] as? [String: Any] {
                message.quotedStandsIn = (quoted["here"] as? Bool) == true ? string(quoted, "standsIn") : nil
            }
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            let standsIn = OCTForumTopicRules.standsIn(message)
            XCTAssertEqual(standsIn, string(expect, "standsIn"), id)
            if let isHeld = expect["held"] as? Bool {
                XCTAssertTrue(OCTForumTopicRules.isTopicId(standsIn), id)
                XCTAssertEqual(held.contains(standsIn), isHeld, "\(id): held")
            }
            else {
                XCTAssertFalse(OCTForumTopicRules.isTopicId(standsIn), "\(id): General or none")
            }
            seen += 1
        }
        XCTAssertEqual(seen, cases.count)
    }
}
