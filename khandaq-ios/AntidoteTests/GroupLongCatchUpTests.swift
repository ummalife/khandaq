// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (docs/NETWORK.md C6, GRP-32): the long catch-up of a public group's history, case by case as the shared vectors
 write it (ngc_histsync_vectors.py, catchup-*), against its rules apart from the packets and the profile
 (OCTNgcHistoryCatchUp). GroupLiveSignatureTests and GroupFileRecordClientTests run the rows of the take cases through
 the history sync of the groups submanager.
 */
final class GroupLongCatchUpTests: XCTestCase {
    private static let minute: UInt64 = 60
    private static let hour: UInt64 = 60 * minute
    private static let day: UInt64 = 24 * hour
    private static let now: UInt64 = 1_798_027_200

    /// catchup-take: whether its author's signature proves the row, its age in seconds (below 0 ahead of the clock),
    /// and what comes of it.
    private static let take: [(name: String, proved: Bool, age: Int64, want: String)] = [
        ("catchup-take-fresh", false, Int64(130 * minute), "take"),
        ("catchup-take-200-minutes", false, Int64(200 * minute), "take, silent"),
        ("catchup-take-201-minutes", false, Int64(200 * minute + 1), "drop"),
        ("catchup-take-proved", true, Int64(200 * minute + 1), "take, silent"),
        ("catchup-take-proved-day", true, Int64(day + 5 * minute), "take, silent"),
        ("catchup-take-proved-past", true, Int64(day + 5 * minute + 1), "drop"),
        ("catchup-take-record-proved", true, Int64(23 * hour), "take, silent"),
        ("catchup-take-record-unproved", false, Int64(200 * minute + 1), "drop"),
        ("catchup-take-ahead", true, -Int64(5 * minute), "take"),
        ("catchup-take-further-ahead", true, -Int64(5 * minute) - 1, "drop"),
    ]

    /// The cases here are the vectors' own, by name.
    func testTheCasesAreThoseOfTheSharedVectors() throws {
        let vectors = try GroupFileVectors.vectorsFile()
        for c in Self.take {
            XCTAssertTrue(vectors.contains("\"\(c.name)\""), "\(c.name) is not in ngc_histsync_vectors.py")
        }
    }

    /// A row of the history is taken by its age as the take cases say: up to 200 minutes, and older up to a day and 5
    /// minutes when its author's signature proves it; never more than 5 minutes ahead of the clock. A row older than
    /// 130 minutes never notifies, and on iOS no row of the history does.
    func testARowIsTakenByItsAgeAsTheTakeCasesSay() {
        for c in Self.take {
            let at = c.age >= 0 ? Self.now - UInt64(c.age) : Self.now + UInt64(-c.age)
            let age = OCTNgcHistoryCatchUp.age(ofRowAt: at, now: Self.now)
            let taken = age == .taken || (age == .proved && c.proved)
            let got = !taken ? "drop" : (c.age > Int64(130 * Self.minute) ? "take, silent" : "take")
            XCTAssertEqual(got, c.want, c.name)
        }
        // A time of 8 bytes with its top bit set is far ahead, not before 1970.
        XCTAssertEqual(OCTNgcHistoryCatchUp.age(ofRowAt: UInt64(1) << 63 | 5, now: Self.now), .dropped)
        XCTAssertEqual(OCTNgcHistoryCatchUp.age(ofRowAt: 0, now: Self.now), .dropped)
    }
}
