// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import XCTest
@testable import Antidote

/// KHANDAQ (GRP-25): the QA hooks of a group's photo and of the roles of its members (QaCommandHandler, Debug builds)
/// read their arguments strictly, as Android's QaGroupBroadcastReceiver does, draw a picture of its own for each seed
/// from the tones and tokens (no colour literal, the appearance ratchet), and change only a group of a walk: each hook
/// that changes something finds its chat through walkGroupChat before it acts.
final class QaGroupPhotoHookTests: XCTestCase {
    func testASeedIs1To32AsciiLettersDigitsDashesOrUnderscores() {
        for seed in ["p1", "a-21_B", "abcdefghijklmnopqrstuvwxyz012345"] {
            XCTAssertTrue(QaCommandHandler.isGroupPhotoSeed(seed), seed)
        }
        for refused in ["", "abcdefghijklmnopqrstuvwxyz0123456", "p 1", "p1&x=2", "\u{0661}", "\u{00E9}", "\u{FF10}"] {
            XCTAssertFalse(QaCommandHandler.isGroupPhotoSeed(refused), refused)
        }
    }

    /// The walk's seeds (21 changes from each phone and those of the main walk) draw 50 figures, no two the same.
    func testTheSeedsOfAWalkDrawFiguresNoTwoTheSameInsideTheSquare() {
        var seeds = (1...21).flatMap { [String(format: "a%02d", $0), String(format: "i%02d", $0)] }
        seeds += (1...8).map { "p\($0)" }
        var seen = Set<String>()
        for seed in seeds {
            let figure = QaCommandHandler.groupPhotoFigure(seed: seed, side: 512)
            XCTAssertTrue(seen.insert("\(figure)").inserted, seed)
            XCTAssertTrue((32..<160).contains(figure[0]), seed)
            XCTAssertTrue((128..<384).contains(figure[1]) && (128..<384).contains(figure[2]), seed)
            XCTAssertTrue((51..<115).contains(figure[3]), seed)
        }
        XCTAssertEqual(seen.count, 50)
    }

    func testAMemberKeyIs64AsciiHexDigits() {
        XCTAssertTrue(QaCommandHandler.isHexKey(String(repeating: "aB", count: 32)))
        XCTAssertFalse(QaCommandHandler.isHexKey(String(repeating: "a", count: 63)))
        XCTAssertFalse(QaCommandHandler.isHexKey(String(repeating: "a", count: 65)))
        XCTAssertFalse(QaCommandHandler.isHexKey(String(repeating: "a", count: 63) + "g"))
        XCTAssertFalse(QaCommandHandler.isHexKey(String(repeating: "a", count: 63) + "\u{FF10}"))
        XCTAssertFalse(QaCommandHandler.isHexKey(""))
    }

    func testARoleIsModeratorUserOrObserverNeverFounder() {
        XCTAssertEqual(QaCommandHandler.groupRole(named: "moderator"), .moderator)
        XCTAssertEqual(QaCommandHandler.groupRole(named: "user"), .user)
        XCTAssertEqual(QaCommandHandler.groupRole(named: "observer"), .observer)
        for refused in ["founder", "Moderator", ""] {
            XCTAssertNil(QaCommandHandler.groupRole(named: refused), refused)
        }
    }

    func testOnlyAGroupNamedForTheWalkIsOne() {
        XCTAssertTrue(QaCommandHandler.isWalkGroupName("GRP25 walk w1"))
        XCTAssertTrue(QaCommandHandler.isWalkGroupName("GRP25 walk"))
        for refused: String? in [nil, "", "Khandaq Community", "Demo Group", "grp25 walk", " GRP25 walk"] {
            XCTAssertFalse(QaCommandHandler.isWalkGroupName(refused), refused ?? "nil")
        }
    }

    func testTheDrawnPhotoIsASquareOfItsSideAndEachSeedGivesItsOwn() throws {
        let first = try XCTUnwrap(QaCommandHandler.drawnGroupPhoto(seed: "p1", side: 300))
        let second = try XCTUnwrap(QaCommandHandler.drawnGroupPhoto(seed: "p2", side: 300))
        let image = try XCTUnwrap(UIImage(data: first))
        XCTAssertEqual(image.size.width * image.scale, 300)
        XCTAssertEqual(image.size.height * image.scale, 300)
        XCTAssertNotEqual(first, second)
        XCTAssertNil(QaCommandHandler.drawnGroupPhoto(seed: "p1", side: 0))
        XCTAssertNil(QaCommandHandler.drawnGroupPhoto(seed: "p1", side: QaCommandHandler.groupPhotoSideMax + 1))
        XCTAssertNil(QaCommandHandler.drawnGroupPhoto(seed: "p 1", side: 300))
    }

    func testEveryResultHasTheNameAndroidLogs() {
        XCTAssertEqual(QaCommandHandler.groupPhotoResultName(.done), "DONE")
        XCTAssertEqual(QaCommandHandler.groupPhotoResultName(.notAllowed), "NOT_ALLOWED")
        XCTAssertEqual(QaCommandHandler.groupPhotoResultName(.notConnected), "NOT_CONNECTED")
        XCTAssertEqual(QaCommandHandler.groupPhotoResultName(.tooSmall), "TOO_SMALL")
        XCTAssertEqual(QaCommandHandler.groupPhotoResultName(.unusable), "UNUSABLE")
        XCTAssertEqual(QaCommandHandler.groupPhotoResultName(.failed), "FAILED")
    }

    func testEveryHookThatChangesAGroupFindsItThroughWalkGroupChatFirst() throws {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .appendingPathComponent("Antidote/QaCommandHandler.swift")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        let source = try XCTUnwrap(String(data: data, encoding: .utf8))
        let hooks = [
            ("case \"set_group_photo\":", "toxManager.groups.setGroupPhoto("),
            ("case \"remove_group_photo\":", "toxManager.groups.removeGroupPhoto("),
            ("case \"set_group_role\":", "toxManager.groups.setPeerRole("),
        ]
        for (label, change) in hooks {
            let start = try XCTUnwrap(source.range(of: label), label)
            // The hook ends where the next case of the switch, or its default, begins.
            let rest = start.upperBound..<source.endIndex
            let ends = ["\n        case ", "\n        default:"].compactMap { source.range(of: $0, range: rest)?.lowerBound }
            let end = try XCTUnwrap(ends.min(), label)
            let body = String(source[start.lowerBound..<end])
            let guardAt = try XCTUnwrap(body.range(of: "guard let chat = walkGroupChat("), "\(label) has no walkGroupChat")
            let changeAt = try XCTUnwrap(body.range(of: change), "\(label) changes nothing")
            XCTAssertLessThan(guardAt.lowerBound, changeAt.lowerBound, "\(label) acts before walkGroupChat")
        }
    }
}
