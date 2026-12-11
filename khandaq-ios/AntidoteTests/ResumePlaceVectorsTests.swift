// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #123): where a chat opens again against the cases every client shares
/// (tools/resume-position/resume_vectors.json, docs/DESIGN-resume-position.md): the reading place, where a chat opens,
/// and the button down. Every case goes through ResumePlace.
final class ResumePlaceVectorsTests: XCTestCase {
    func testTheCapIsTheOneOfTheRule() throws {
        XCTAssertEqual(ResumePlace.countCap, (try Self.vectors()["countCap"] as? NSNumber)?.intValue)
    }

    func testEveryPlaceCase() throws {
        let cases = try XCTUnwrap(try Self.vectors()["place"] as? [[String: Any]])
        XCTAssertFalse(cases.isEmpty)
        for one in cases {
            let letter = one["letter"] as? String ?? "?"
            let rows = try XCTUnwrap(one["rows"] as? [[String: Any]]).map { row in
                ResumePlace.Row(kind: Self.kind(row["kind"] as? String), id: row["id"] as? String,
                                top: Self.number(row["top"]), bottom: Self.number(row["bottom"]))
            }
            let view = try XCTUnwrap(one["view"] as? [String: Any])
            let said = ResumePlace.place(rows: rows, viewTop: Self.number(view["top"]),
                                         viewBottom: Self.number(view["bottom"]))
            XCTAssertEqual(Self.placeText(said), Self.expectedPlace(try XCTUnwrap(one["expect"] as? [String: Any])),
                           letter)
        }
    }

    func testEveryOpenCase() throws {
        let cases = try XCTUnwrap(try Self.vectors()["open"] as? [[String: Any]])
        XCTAssertFalse(cases.isEmpty)
        for one in cases {
            let letter = one["letter"] as? String ?? "?"
            let rowObject = one["row"] as? [String: Any] ?? [:]
            let row = ResumePlace.RowFacts(unread: (rowObject["unread"] as? NSNumber)?.intValue ?? 0,
                                           mentionTarget: rowObject["mentionTarget"] as? String,
                                           reactionTarget: rowObject["reactionTarget"] as? String)
            var kept: ResumePlace.Place?
            if let object = one["kept"] as? [String: Any] {
                kept = (object["at"] as? String) == "end"
                    ? ResumePlace.Place.end
                    : ResumePlace.Place.at(object["anchor"] as? String ?? "", offset: Self.number(object["offset"]),
                                           time: Self.number(object["time"]))
            }
            let messages = try XCTUnwrap(one["messages"] as? [[String: Any]]).map { held in
                ResumePlace.Held(id: held["id"] as? String ?? "", time: Self.number(held["time"]))
            }
            let said = ResumePlace.openAt(row: row, kept: kept, messages: messages,
                                          cleared: (one["cleared"] as? Bool) ?? false)
            XCTAssertEqual(Self.openText(said), Self.expectedOpen(try XCTUnwrap(one["expect"] as? [String: Any])),
                           letter)
        }
    }

    func testEveryCountCase() throws {
        let cases = try XCTUnwrap(try Self.vectors()["count"] as? [[String: Any]])
        XCTAssertFalse(cases.isEmpty)
        for one in cases {
            let letter = one["letter"] as? String ?? "?"
            let messages = try XCTUnwrap(one["messages"] as? [[String: Any]]).map { shown in
                ResumePlace.Shown(id: shown["id"] as? String ?? "", ours: (shown["ours"] as? Bool) ?? false,
                                  seen: (shown["seen"] as? Bool) ?? false, top: Self.number(shown["top"]),
                                  bottom: Self.number(shown["bottom"]))
            }
            let view = try XCTUnwrap(one["view"] as? [String: Any])
            let said = ResumePlace.button(messages: messages, viewTop: Self.number(view["top"]),
                                          viewBottom: Self.number(view["bottom"]),
                                          hidden: (one["hidden"] as? Bool) ?? false)
            let expect = try XCTUnwrap(one["expect"] as? [String: Any])
            XCTAssertEqual(said.shown, (expect["shown"] as? Bool) ?? false, letter)
            XCTAssertEqual(said.count, (expect["count"] as? NSNumber)?.intValue, letter)
            XCTAssertEqual(said.text, expect["text"] as? String, letter)
        }
    }

    // MARK: - The cases

    static func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/resume-position/resume_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private static func number(_ value: Any?) -> Double {
        return (value as? NSNumber)?.doubleValue ?? 0
    }

    private static func kind(_ kind: String?) -> ResumePlace.Kind {
        switch kind {
        case "day"?:
            return .day
        case "service"?:
            return .service
        case "unread"?:
            return .unread
        default:
            return .message
        }
    }

    private static func placeText(_ place: ResumePlace.Place) -> String {
        return place.atEnd ? "end" : "\(place.anchor ?? "") \(place.offset)"
    }

    private static func expectedPlace(_ expect: [String: Any]) -> String {
        if (expect["at"] as? String) == "end" {
            return "end"
        }
        return "\(expect["anchor"] as? String ?? "") \(number(expect["offset"]))"
    }

    private static func openText(_ open: ResumePlace.OpenAt) -> String {
        let at: String
        switch open.at {
        case .unread:
            at = "unread"
        case .mention:
            at = "mention \(open.message ?? "")"
        case .reaction:
            at = "reaction \(open.message ?? "")"
        case .place:
            at = "place \(open.message ?? "") \(open.offset)"
        case .end:
            at = "end"
        }
        return at + (open.forget ? " forget" : "")
    }

    private static func expectedOpen(_ expect: [String: Any]) -> String {
        let at = expect["at"] as? String ?? ""
        var text = at
        if at == "mention" || at == "reaction" {
            text += " \(expect["msg"] as? String ?? "")"
        } else if at == "place" {
            text = "place \(expect["msg"] as? String ?? "") \(number(expect["offset"]))"
        }
        return text + (((expect["forget"] as? Bool) ?? false) ? " forget" : "")
    }
}
