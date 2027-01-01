// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): the rule of a row from a push in objcTox
 (OCTPushRows) against the cases the clients share, read from the repository (tools/push-rows/push_rows_vectors.json),
 never from a copy: when a preview's text is cut, the time of its row and whether it is stale, whether a text that came
 over Tox takes a row by its words, and one person's chat run through pushes, texts over Tox, texts of ours, deletes for
 everyone, reads and sweeps. The chat of these tests is the reference's: every decision in it is asked of OCTPushRows,
 with the keys the profile took in a dictionary (PushRowsTests holds the chats submanager to the same rule in a
 profile).
 */
final class PushRowsVectorsTests: XCTestCase {
    func testTheNumbersAreThoseOfTheClient() throws {
        let vectors = try PushRowsVectors.load()
        XCTAssertEqual(try PushRowsVectors.int(vectors["version"]), 1)
        XCTAssertEqual(try PushRowsVectors.int(vectors["characters"]), Int64(kOCTPushRowCharacters))
        XCTAssertEqual(try PushRowsVectors.int(vectors["cutBytes"]), Int64(kOCTPushRowCutBytes))
        XCTAssertEqual(try PushRowsVectors.int(vectors["staleMs"]), kOCTPushRowStaleMs)
        XCTAssertEqual(try PushRowsVectors.int(vectors["markMs"]), kOCTPushRowMarkMs)
        XCTAssertEqual(try PushRowsVectors.int(vectors["orphanMs"]), kOCTPushRowOrphanMs)
        XCTAssertEqual(try PushRowsVectors.int(vectors["maxKept"]), Int64(kOCTPushRowMaxKept))
        // What the push extension keeps is what the rule says.
        XCTAssertEqual(PushRowStore.capacity, Int(kOCTPushRowMaxKept))
        XCTAssertEqual(PushRowStore.maxAgeMs, kOCTPushRowMarkMs)
        XCTAssertTrue((vectors["clients"] as? [String] ?? []).contains("ios"))
    }

    func testAPreviewIsCutAtItsCharactersOrItsBytes() throws {
        let cases = try PushRowsVectors.cases("cut")
        XCTAssertFalse(cases.isEmpty)
        for entry in cases {
            let name = try PushRowsVectors.string(entry["name"])
            let body = try PushRowsVectors.string(entry["b"])
            let bytes = try PushRowsVectors.int(entry["bytes"])
            let cut = try PushRowsVectors.bool(entry["cut"])
            XCTAssertEqual(OCTPushRows.isCut(body: body, plaintextBytes: UInt(bytes)), cut, name)
        }
    }

    func testARowStandsAtItsTimeNeverLaterThanItCame() throws {
        let cases = try PushRowsVectors.cases("time")
        XCTAssertFalse(cases.isEmpty)
        for entry in cases {
            let name = try PushRowsVectors.string(entry["name"])
            let ts = try PushRowsVectors.int(entry["ts"])
            let came = try PushRowsVectors.int(entry["came"])
            XCTAssertEqual(OCTPushRows.rowTimeMs(ts: ts, cameMs: came), try PushRowsVectors.int(entry["time"]), name)
            XCTAssertEqual(OCTPushRows.isStale(ts: ts, cameMs: came), try PushRowsVectors.bool(entry["stale"]), name)
        }
    }

    func testATextTakesARowByItsWordsAsItCameOrAsTheChatShowsIt() throws {
        let cases = try PushRowsVectors.cases("words")
        XCTAssertFalse(cases.isEmpty)
        for entry in cases {
            let name = try PushRowsVectors.string(entry["name"])
            let takes = OCTPushRows.isRow(body: try PushRowsVectors.string(entry["b"]),
                                          cut: try PushRowsVectors.bool(entry["cut"]),
                                          takenBy: try PushRowsVectors.string(entry["text"]),
                                          shown: PushRowsVectors.optionalString(entry["shown"]))
            XCTAssertEqual(takes, try PushRowsVectors.bool(entry["takes"]), name)
        }
    }

    func testEveryEventOfAChatDoesWhatTheReferenceSays() throws {
        let cases = try PushRowsVectors.cases("events")
        XCTAssertFalse(cases.isEmpty)
        for entry in cases {
            let name = try PushRowsVectors.string(entry["name"])
            let chat = PushRowsChat(sender: try PushRowsVectors.string(entry["sender"]))
            let steps = try XCTUnwrap(entry["steps"] as? [[String: Any]], "no steps in \(name)")
            XCTAssertFalse(steps.isEmpty, name)
            for (index, step) in steps.enumerated() {
                let kind = try PushRowsVectors.string(step["do"])
                let place = "\(name), step \(index + 1) (\(kind))"
                let got = try chat.run(step, kind: kind)
                XCTAssertEqual(got, PushRowsVectors.optionalString(step["outcome"]), place)
                let rows = try XCTUnwrap(step["rows"] as? [[String: Any]], "no rows in \(place)")
                XCTAssertEqual(chat.shown(), try rows.map(PushRowsVectors.describe), place)
                XCTAssertEqual(chat.anchor(), PushRowsVectors.optionalString(step["anchor"]), place)
            }
        }
    }

    /// The key a text of theirs and a delete for everyone leave counts 49 hours, the key of a preview without h too,
    /// and a preview saying what a text that came said is put in once more only after that text's mark is used up.
    func testTheKeysOfTheRuleAreThoseOfTheirKind() {
        let sender = String(repeating: "5E", count: 32)
        let hash = String(repeating: "1a", count: 32)
        XCTAssertEqual(OCTPushRows.key(hash: hash), "t:" + hash.uppercased())
        XCTAssertEqual(OCTPushRows.key(pid: "0F0F0F0F0F0F0F0F0F0F0F0F0F0F0F0F"), "p:0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f")
        XCTAssertEqual(OCTPushRows.hash(eventKey: "t:" + hash), hash.uppercased())
        XCTAssertNil(OCTPushRows.hash(eventKey: nil))
        XCTAssertNil(OCTPushRows.hash(eventKey: "t:ABCD"))
        XCTAssertNil(OCTPushRows.hash(eventKey: "gt:0000ABCD:" + sender))
        XCTAssertNil(OCTPushRows.hash(eventKey: "t:" + String(repeating: "zz", count: 32)))
        // What a text said is kept by a digest of it, never in words.
        let wordKey = OCTPushRows.key(sender: sender, said: "See you at six")
        XCTAssertTrue(wordKey.hasPrefix("w:"))
        XCTAssertEqual(wordKey.count, 2 + 32)
        XCTAssertFalse(wordKey.contains("six"))
        XCTAssertEqual(wordKey, OCTPushRows.key(sender: sender.lowercased(), said: "See you at six"))
        XCTAssertNotEqual(wordKey, OCTPushRows.key(sender: sender, said: "See you at seven"))
        XCTAssertNotEqual(wordKey, OCTPushRows.key(sender: String(repeating: "6F", count: 32), said: "See you at six"))
        XCTAssertEqual(Set(OCTPushRows.keys(hashHex: hash, text: "See you at six", shown: nil, senderKey: sender)),
                       ["t:" + hash.uppercased(), wordKey])
        XCTAssertEqual(OCTPushRows.keys(hashHex: nil, text: " \n ", shown: nil, senderKey: sender), [])
        XCTAssertTrue(OCTPushRows.keepsMark(takenAtMs: 1000, nowMs: 1000 + kOCTPushRowMarkMs - 1))
        XCTAssertFalse(OCTPushRows.keepsMark(takenAtMs: 1000, nowMs: 1000 + kOCTPushRowMarkMs))
        XCTAssertTrue(OCTPushRows.isOrphan(rowTimeMs: 1000, textTimeMs: 2000, textArrivalMs: 5000,
                                           nowMs: 5000 + kOCTPushRowOrphanMs))
        XCTAssertFalse(OCTPushRows.isOrphan(rowTimeMs: 1000, textTimeMs: 2000, textArrivalMs: 5000,
                                            nowMs: 5000 + kOCTPushRowOrphanMs - 1))
        XCTAssertFalse(OCTPushRows.isOrphan(rowTimeMs: 2000, textTimeMs: 2000, textArrivalMs: 5000, nowMs: 1_000_000))
    }
}

/// The keys one chat's profile took, as the rule sees them: key to when it was taken, in ms.
private final class DictionaryMarks: NSObject, OCTPushRowMarks {
    private(set) var taken: [String: Int64] = [:]

    func takenAt(key: String) -> NSNumber? {
        return taken[key].map { NSNumber(value: $0) }
    }

    func setTakenAt(_ atMs: Int64, key: String) {
        taken[key] = atMs
    }

    func forget(key: String) {
        taken[key] = nil
    }
}

/// One person's chat as the reference's Chat keeps it: its rows in the order they were put in, each a row from a push,
/// a text of theirs that came over Tox or a text of ours, and the keys its profile took. What the rows become is the
/// chat's; every decision of the rule is asked of OCTPushRows.
private final class PushRowsChat {
    private struct Row {
        let order: Int
        var who: String
        var text: String
        var hash: String?
        var cut: Bool
        var timeMs: Int64
        var arrivalMs: Int64
        var unread: Bool
    }

    private let sender: String
    private var rows: [Row] = []
    private var nextOrder = 0
    private let marks = DictionaryMarks()

    init(sender: String) {
        self.sender = sender
    }

    /// What the step did: the outcome the vectors name, nil for a step that names none.
    func run(_ step: [String: Any], kind: String) throws -> String? {
        switch kind {
            case "push":
                return push(pid: try PushRowsVectors.string(step["pid"]),
                            eventKey: PushRowsVectors.optionalString(step["h"]),
                            body: PushRowsVectors.optionalString(step["b"]),
                            ts: try PushRowsVectors.int(step["ts"]),
                            bytes: try PushRowsVectors.int(step["bytes"]),
                            at: try PushRowsVectors.int(step["at"]))
            case "text":
                return text(hash: PushRowsVectors.optionalString(step["hash"]),
                            text: try PushRowsVectors.string(step["text"]),
                            shown: PushRowsVectors.optionalString(step["shown"]),
                            second: try PushRowsVectors.int(step["second"]),
                            at: try PushRowsVectors.int(step["at"]))
            case "own":
                add(who: "own", text: try PushRowsVectors.string(step["text"]),
                    hash: PushRowsVectors.optionalString(step["hash"]), cut: false,
                    timeMs: try PushRowsVectors.int(step["second"]) * 1000,
                    arrivalMs: try PushRowsVectors.int(step["at"]), unread: false)
                return nil
            case "delete":
                return delete(hash: try PushRowsVectors.string(step["hash"]), at: try PushRowsVectors.int(step["at"]))
            case "read":
                for index in rows.indices {
                    rows[index].unread = false
                }
                return nil
            case "sweep":
                sweep(at: try PushRowsVectors.int(step["at"]))
                return nil
            case "repeat":
                return nil
            default:
                XCTFail("no step \(kind)")
                return nil
        }
    }

    /// The rows in the chat's order: by time, then by when they came, then as they were put in.
    func shown() -> [String] {
        return ordered().map { row in
            PushRowsVectors.describe(who: row.who, text: row.text, hash: row.hash, unread: row.unread,
                                     cut: row.who == "push" ? row.cut : nil)
        }
    }

    /// The hash a read receipt of the chat may name: the newest text of theirs that came over Tox, never a row from
    /// a push.
    func anchor() -> String? {
        return ordered().last(where: { $0.who == "tox" && $0.hash != nil })?.hash
    }

    private func ordered() -> [Row] {
        return rows.sorted { ($0.timeMs, $0.arrivalMs, $0.order) < ($1.timeMs, $1.arrivalMs, $1.order) }
    }

    private func add(who: String, text: String, hash: String?, cut: Bool, timeMs: Int64, arrivalMs: Int64,
                     unread: Bool) {
        rows.append(Row(order: nextOrder, who: who, text: text, hash: hash, cut: cut, timeMs: timeMs,
                        arrivalMs: arrivalMs, unread: unread))
        nextOrder += 1
    }

    private func push(pid: String, eventKey: String?, body: String?, ts: Int64, bytes: Int64, at: Int64) -> String {
        let hash = OCTPushRows.hash(eventKey: eventKey)
        let holds = hash.map { hash in rows.contains { $0.hash == hash } } ?? false
        let outcome = OCTPushRows.put(pid: pid, hashHex: hash, body: body, ts: ts, cameMs: at, senderKey: sender,
                                      chatHoldsHash: holds, marks: marks)
        if outcome == kOCTPushRowPutRow, let body = body {
            add(who: "push", text: body, hash: hash, cut: OCTPushRows.isCut(body: body, plaintextBytes: UInt(bytes)),
                timeMs: OCTPushRows.rowTimeMs(ts: ts, cameMs: at), arrivalMs: at, unread: true)
        }
        return outcome
    }

    private func text(hash: String?, text: String, shown: String?, second: Int64, at: Int64) -> String {
        // The copy of a text already here is dropped before the rule is asked (OCTSubmanagerChatsImpl).
        if let hash = hash, rows.contains(where: { $0.hash == hash && $0.who != "push" }) {
            return "copy"
        }
        let waiting = rows.filter { $0.who == "push" }.map {
            OCTPushRowCandidate(identifier: String($0.order), text: $0.text, hashHex: $0.hash, cut: $0.cut,
                                timeMs: $0.timeMs, arrivalMs: $0.arrivalMs)
        }
        var how = "new"
        if let take = OCTPushRows.take(hashHex: hash, text: text, shown: shown, among: waiting) {
            guard let index = rows.firstIndex(where: { String($0.order) == take.row.identifier }) else {
                XCTFail("the rule took a row the chat does not hold: \(take.row.identifier)")
                return "none"
            }
            // It keeps whether it was read; it stands as if it had just come.
            rows[index].who = "tox"
            rows[index].text = text
            rows[index].hash = hash
            rows[index].cut = false
            rows[index].timeMs = second * 1000
            rows[index].arrivalMs = at
            how = take.how
        }
        else {
            add(who: "tox", text: text, hash: hash, cut: false, timeMs: second * 1000, arrivalMs: at, unread: true)
        }
        for key in OCTPushRows.keys(hashHex: hash, text: text, shown: shown, senderKey: sender) {
            marks.setTakenAt(at, key: key)
        }
        return how
    }

    /// A delete for everyone from the sender (packet 187): what holds its hash goes, and its key counts as taken,
    /// found or not.
    private func delete(hash: String, at: Int64) -> String {
        let before = rows.count
        rows.removeAll { $0.who != "own" && $0.hash == hash }
        marks.setTakenAt(at, key: OCTPushRows.key(hash: hash))
        return rows.count < before ? "gone" : "none"
    }

    private func sweep(at: Int64) {
        let came = rows.filter { $0.who == "tox" }
        rows.removeAll { row in
            row.who == "push" && came.contains {
                OCTPushRows.isOrphan(rowTimeMs: row.timeMs, textTimeMs: $0.timeMs, textArrivalMs: $0.arrivalMs,
                                     nowMs: at)
            }
        }
        for (key, taken) in marks.taken where !OCTPushRows.keepsMark(takenAtMs: taken, nowMs: at) {
            marks.forget(key: key)
        }
    }
}

/// Reads tools/push-rows/push_rows_vectors.json of the checkout the tests were built from.
enum PushRowsVectors {
    static func load() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/push-rows/push_rows_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    static func cases(_ kind: String) throws -> [[String: Any]] {
        let cases = try XCTUnwrap(try load()["cases"] as? [String: Any], "no cases")
        return try XCTUnwrap(cases[kind] as? [[String: Any]], "no cases \(kind)")
    }

    static func string(_ value: Any?) throws -> String {
        return try XCTUnwrap(value as? String, "not a string: \(String(describing: value))")
    }

    /// Nil for a key that is not there and for null.
    static func optionalString(_ value: Any?) -> String? {
        return value as? String
    }

    static func int(_ value: Any?) throws -> Int64 {
        return try XCTUnwrap((value as? NSNumber)?.int64Value, "not a number: \(String(describing: value))")
    }

    static func bool(_ value: Any?) throws -> Bool {
        return try XCTUnwrap((value as? NSNumber)?.boolValue, "not a truth value: \(String(describing: value))")
    }

    /// A row of the vectors as the chat of these tests describes its own.
    static func describe(_ row: [String: Any]) throws -> String {
        let who = try string(row["who"])
        return describe(who: who, text: try string(row["text"]), hash: optionalString(row["hash"]),
                        unread: try bool(row["unread"]), cut: who == "push" ? try bool(row["cut"]) : nil)
    }

    static func describe(who: String, text: String, hash: String?, unread: Bool, cut: Bool?) -> String {
        var line = "\(who) \(text.debugDescription) \(hash ?? "-") \(unread ? "unread" : "read")"
        if let cut = cut {
            line += cut ? " cut" : " whole"
        }
        return line
    }
}
