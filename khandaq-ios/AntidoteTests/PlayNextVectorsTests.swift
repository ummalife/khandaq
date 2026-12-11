// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 29, docs/PLAY-NEXT.md): every vector every client runs, tools/play-next/play_next_vectors.json, read
/// from the checkout the tests were built from, against PlayNext: when the next one is looked for, which one follows, the
/// wait for its bytes, the log that follows it and the speed of each.
final class PlayNextVectorsTests: XCTestCase {
    func testTheConstantsAreTheContracts() throws {
        let constants = try XCTUnwrap(try vectors()["constants"] as? [String: Any])
        XCTAssertEqual((constants["wait-ms"] as? NSNumber)?.intValue, PlayNext.waitMs)
        XCTAssertEqual((constants["hand-seek-tail-ms"] as? NSNumber)?.intValue, PlayNext.handSeekTailMs)
        XCTAssertEqual((constants["circle-speed"] as? NSNumber)?.floatValue, PlayNext.circleSpeed)
    }

    func testEveryEndCase() throws {
        for item in try cases("ends") {
            let how = try XCTUnwrap(PlayNext.How(rawValue: item["how"] as? String ?? ""), letter(item))
            let expect = try XCTUnwrap(item["expect"] as? [String: Any])
            XCTAssertEqual(PlayNext.goesOn(how: how, seekLeftMs: (item["seekLeftMs"] as? NSNumber)?.intValue,
                                           stayedOpen: try XCTUnwrap(item["stayedOpen"] as? Bool, letter(item))),
                           expect["goesOn"] as? Bool, letter(item))
        }
    }

    func testEveryNextCase() throws {
        for item in try cases("next") {
            var log: [PlayNext.Row] = []
            for one in try XCTUnwrap(item["log"] as? [[String: Any]], letter(item)) {
                var row = PlayNext.Row(id: one["id"] as? String ?? "",
                                       kind: try XCTUnwrap(PlayNext.Kind(rawValue: one["kind"] as? String ?? ""), letter(item)),
                                       ours: one["ours"] as? Bool ?? false,
                                       bytes: try XCTUnwrap(PlayNext.Bytes(rawValue: one["bytes"] as? String ?? ""), letter(item)))
                row.hidden = one["hidden"] as? Bool ?? false
                row.deleted = one["deleted"] as? Bool ?? false
                log.append(row)
            }
            let expect = try XCTUnwrap(item["expect"] as? [String: Any])
            let id = expect["msg"] as? String
            let wanted: PlayNext.Step
            switch expect["step"] as? String {
                case "play":
                    wanted = .play(try XCTUnwrap(id, letter(item)))
                case "wait":
                    wanted = .wait(try XCTUnwrap(id, letter(item)))
                default:
                    wanted = .end(id)
            }
            XCTAssertEqual(PlayNext.nextStep(log: log, ended: item["ended"] as? String ?? ""), wanted, letter(item))
        }
    }

    func testEveryWaitCase() throws {
        for item in try cases("wait") {
            let event = (item["event"] as? [String: Any]).flatMap { ($0["atMs"] as? NSNumber)?.intValue }
            let result = PlayNext.afterWait(wholeAtMs: (item["wholeAtMs"] as? NSNumber)?.intValue,
                                            stoppedAtMs: (item["stoppedAtMs"] as? NSNumber)?.intValue, eventAtMs: event)
            let expect = try XCTUnwrap(item["expect"] as? [String: Any])
            XCTAssertEqual(result.plays, expect["step"] as? String == "play", letter(item))
            XCTAssertEqual(result.atMs, (expect["atMs"] as? NSNumber)?.intValue, letter(item))
        }
    }

    func testEveryFollowCase() throws {
        for item in try cases("follow") {
            let kind = try XCTUnwrap(PlayNext.Kind(rawValue: item["kind"] as? String ?? ""), letter(item))
            let result = PlayNext.follow(view: try span(item["view"], letter(item)),
                                         ended: try span(item["ended"], letter(item)),
                                         next: try span(item["next"], letter(item)),
                                         kind: kind, byHand: item["byHand"] as? Bool ?? false,
                                         reduceMotion: item["reduceMotion"] as? Bool ?? false)
            let expect = try XCTUnwrap(item["expect"] as? [String: Any])
            let top = (expect["top"] as? NSNumber).map { CGFloat($0.doubleValue) }
            XCTAssertEqual(result, PlayNext.Follow(move: expect["move"] as? Bool ?? false, top: top,
                                                   animate: expect["animate"] as? Bool ?? false,
                                                   plays: expect["plays"] as? Bool ?? false), letter(item))
        }
    }

    func testEverySpeedCase() throws {
        for item in try cases("speed") {
            let kinds = try (item["kinds"] as? [String] ?? []).map { try XCTUnwrap(PlayNext.Kind(rawValue: $0), letter(item)) }
            let changes = (item["changes"] as? [[NSNumber]] ?? []).map { (index: $0[0].intValue, speed: $0[1].floatValue) }
            let result = PlayNext.speeds(kinds: kinds, first: (item["first"] as? NSNumber)?.floatValue ?? -1, changes: changes)
            let expect = try XCTUnwrap(item["expect"] as? [String: Any])
            XCTAssertEqual(result, (expect["speeds"] as? [NSNumber] ?? []).map { $0.floatValue }, letter(item))
        }
    }

    // MARK: - Helpers

    private func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/play-next/play_next_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func cases(_ name: String) throws -> [[String: Any]] {
        let all = try XCTUnwrap(try vectors()[name] as? [[String: Any]], name)
        XCTAssertFalse(all.isEmpty, name)
        return all
    }

    private func letter(_ item: [String: Any]) -> String {
        return "\(item["letter"] as? String ?? "?"): \(item["says"] as? String ?? "")"
    }

    private func span(_ value: Any?, _ letter: String) throws -> PlayNext.Span {
        let object = try XCTUnwrap(value as? [String: Any], letter)
        return PlayNext.Span(top: CGFloat((object["top"] as? NSNumber)?.doubleValue ?? 0),
                             bottom: CGFloat((object["bottom"] as? NSNumber)?.doubleValue ?? 0))
    }
}
