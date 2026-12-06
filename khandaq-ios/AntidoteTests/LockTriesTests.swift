// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I3; docs/DESIGN-spaces.md 6, 13.1): the wrong tries, the running clock and auto-lock against the
 cases every client reads (tools/spaces/spaces_vectors.json: "delay", "clocks", "autolock"), as the desktop's
 locktries_test and Android's LockTriesTest do; then the record of section 6 and its copy.
 */
final class LockTriesTests: XCTestCase {
    func testTheWaitsAndTheBudgetAreTheVectors() throws {
        for c in try Self.cases("delay") {
            var tries = LockTries.Tries(eraseOn: c["erase_on"] as! Bool)
            for (step, want) in (c["tries"] as! [[String: Any]]).enumerated() {
                let got = tries.attempt(at: Self.int64(want["at"]), right: want["right"] as! Bool)
                Self.assertAttempt("\(c["name"]!) #\(step)", want, got)
            }
        }
    }

    func testTheRunningClockIsTheVectors() throws {
        for c in try Self.cases("clocks") {
            var lock = LockTries.Lock(eraseOn: c["erase_on"] as! Bool)
            for (step, want) in (c["steps"] as! [[String: Any]]).enumerated() {
                let name = "\(c["name"]!) #\(step)"
                let boot = want["boot"] as! String, mono = Self.int64(want["mono"]), wall = Self.int64(want["wall"])
                if want["do"] as! String == "show" {
                    XCTAssertEqual(lock.show(boot: boot, mono: mono, wall: wall), Self.int64(want["left"]), name)
                    XCTAssertEqual(lock.clock.written, Self.int64(want["running"]), name)
                } else {
                    let got = lock.attempt(boot: boot, mono: mono, wall: wall, right: want["do"] as! String == "right")
                    Self.assertAttempt(name, want, got)
                    XCTAssertEqual(got.running, Self.int64(want["running"]), name)
                }
            }
        }
    }

    func testAutoLockIsDueAsTheVectorsSay() throws {
        for c in try Self.cases("autolock") {
            let due = LockTries.autolockDue(interval: c["interval"] as! Int, leftWall: Self.int64(c["left_wall"]),
                                            leftMono: (c["left_mono"] as? Int).map(Int64.init),
                                            nowWall: Self.int64(c["now_wall"]),
                                            nowMono: (c["now_mono"] as? Int).map(Int64.init),
                                            screenOff: c["screen_off"] as! Bool,
                                            lockAtScreenOff: c["lock_at_screen_off"] as! Bool)
            XCTAssertEqual(due, c["due"] as! Bool, "\(c)")
        }
        // An interval the settings do not offer locks at once.
        XCTAssertTrue(LockTries.autolockDue(interval: 45, leftWall: 0, leftMono: 0, nowWall: 1, nowMono: 1,
                                            screenOff: false, lockAtScreenOff: false))
    }

    /// Section 6: the record reads back as itself under its key, and under another key or changed it is no record.
    func testTheRecordReadsBackOnlyUnderItsKey() throws {
        var lock = LockTries.Lock(eraseOn: true)
        for i in 0..<6 {
            _ = lock.attempt(boot: "boot-a", mono: Int64(1000 + 40 * i), wall: 0, right: false)
        }
        _ = lock.show(boot: "boot-a", mono: 1400, wall: 0)
        let record = try XCTUnwrap(LockTries.serialize(lock, signer: Self.signer(1)))

        let read = try XCTUnwrap(LockTries.deserialize(record, signer: Self.signer(1), eraseOn: true))
        XCTAssertEqual(read.tries.n, lock.tries.n)
        XCTAssertEqual(read.tries.until, lock.tries.until)
        XCTAssertEqual(read.tries.wrongTimes, lock.tries.wrongTimes)
        XCTAssertEqual(read.clock.boot, lock.clock.boot)
        XCTAssertEqual(read.clock.monoBase, lock.clock.monoBase)
        XCTAssertEqual(read.clock.base, lock.clock.base)
        XCTAssertEqual(read.clock.written, lock.clock.written)

        XCTAssertNil(LockTries.deserialize(record, signer: Self.signer(2), eraseOn: true), "another key")
        var changed = record
        changed[12] ^= 1
        XCTAssertNil(LockTries.deserialize(changed, signer: Self.signer(1), eraseOn: true), "a changed byte")
        XCTAssertNil(LockTries.deserialize(Data(count: 40), signer: Self.signer(1), eraseOn: true), "no record")
        XCTAssertNil(LockTries.serialize(lock, signer: { _ in nil }), "a key that refuses writes nothing")
        XCTAssertEqual(LockTries.failedRecord(eraseOn: true).tries.n, LockTries.failedN)
    }

    /// Section 6: the copy keeps n and the wait from going back, and the running time from going forward.
    func testTheCopyTakesTheLargerCountAndWaitAndTheSmallerTime() {
        var copied = LockTries.Lock(eraseOn: false)
        copied.tries.n = 7
        copied.tries.until = 5000
        copied.clock.written = 4000
        let copy = LockTries.copyBytes(copied)

        // A record set back (n and the wait lowered, the running time raised): the copy wins on all three.
        var record = LockTries.Lock(eraseOn: false)
        record.tries.n = 2
        record.tries.until = 100
        record.clock.written = 9000
        XCTAssertTrue(LockTries.takeCopy(copy, into: &record, recordRead: true))
        XCTAssertEqual(record.tries.n, 7)
        XCTAssertEqual(record.tries.until, 5000)
        XCTAssertEqual(record.clock.written, 4000)

        // No record to read: the copy's running time as it is.
        var failed = LockTries.failedRecord(eraseOn: false)
        XCTAssertTrue(LockTries.takeCopy(copy, into: &failed, recordRead: false))
        XCTAssertEqual(failed.tries.n, 7)
        XCTAssertEqual(failed.clock.written, 4000)

        var untouched = LockTries.Lock(eraseOn: false)
        XCTAssertFalse(LockTries.takeCopy(Data(count: 27), into: &untouched, recordRead: true))
        XCTAssertEqual(LockTries.copyBytes(record), copy)
    }

    // MARK: - Helpers

    static func signer(_ b: UInt8) -> (Data) -> Data? {
        return { body in
            Data(HMAC<SHA256>.authenticationCode(for: body, using: SymmetricKey(data: Data([b, b, b, b]))))
        }
    }

    private static func assertAttempt(_ name: String, _ want: [String: Any], _ got: LockTries.Attempt) {
        XCTAssertEqual(got.accepted, want["accepted"] as! Bool, name)
        XCTAssertEqual(got.n, want["n"] as! Int, name)
        XCTAssertEqual(got.wait, int64(want["wait"]), name)
        XCTAssertEqual(got.erase, want["erase"] as! Bool, name)
        XCTAssertEqual(got.remaining, (want["remaining"] as? Int) ?? -1, name)
    }

    private static func int64(_ value: Any?) -> Int64 {
        return Int64(value as! Int)
    }

    /// tools/spaces/spaces_vectors.json in the checkout the tests were built from.
    private static func cases(_ name: String) throws -> [[String: Any]] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/spaces/spaces_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        let vectors = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        let found = try XCTUnwrap(vectors[name] as? [[String: Any]], name)
        XCTAssertFalse(found.isEmpty, name)
        return found
    }
}
