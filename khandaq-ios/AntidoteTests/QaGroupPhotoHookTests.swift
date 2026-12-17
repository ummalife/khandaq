// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import XCTest
@testable import Antidote

/// KHANDAQ (GRP-25): the QA hooks of a group's photo and of the roles of its members (QaCommandHandler, Debug builds)
/// read their arguments strictly, as Android's QaGroupBroadcastReceiver does, and change only a group of a walk: each
/// hook that changes something finds its chat through walkGroupChat before it acts.
final class QaGroupPhotoHookTests: XCTestCase {
    func testAColourIsSixAsciiHexDigits() throws {
        let red = try XCTUnwrap(QaCommandHandler.groupPhotoColor("ff0000"))
        var r: CGFloat = 0
        var g: CGFloat = 0
        var b: CGFloat = 0
        red.getRed(&r, green: &g, blue: &b, alpha: nil)
        XCTAssertEqual([r, g, b], [1, 0, 0])
        XCTAssertNotNil(QaCommandHandler.groupPhotoColor("12Ab9f"))
        for refused in ["", "ff000", "ff00000", "#ff000", "gg0000", "+fffff", "\u{0661}\u{0662}\u{0663}\u{0664}\u{0665}\u{0666}",
                        "\u{FF10}\u{FF10}\u{FF10}\u{FF10}\u{FF10}\u{FF10}"] {
            XCTAssertNil(QaCommandHandler.groupPhotoColor(refused), refused)
        }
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

    func testTheDrawnPhotoIsASquareOfItsSideAndEachColourGivesItsOwn() throws {
        let red = try XCTUnwrap(QaCommandHandler.drawnGroupPhoto(color: "ff0000", side: 300))
        let blue = try XCTUnwrap(QaCommandHandler.drawnGroupPhoto(color: "0000ff", side: 300))
        let image = try XCTUnwrap(UIImage(data: red))
        XCTAssertEqual(image.size.width * image.scale, 300)
        XCTAssertEqual(image.size.height * image.scale, 300)
        XCTAssertNotEqual(red, blue)
        XCTAssertNil(QaCommandHandler.drawnGroupPhoto(color: "ff0000", side: 0))
        XCTAssertNil(QaCommandHandler.drawnGroupPhoto(color: "ff0000", side: QaCommandHandler.groupPhotoSideMax + 1))
        XCTAssertNil(QaCommandHandler.drawnGroupPhoto(color: "red", side: 300))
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
