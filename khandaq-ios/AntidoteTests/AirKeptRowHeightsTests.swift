// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 48): the heights a log keeps for its rows (AirKeptRowHeights). One above zero is kept as it is and
/// given back as the guess of its row; 0, -0 and one under zero are neither kept nor given back, and the row is guessed
/// by its words; a row that stands no height any more keeps none of before. With no UIKit: these run on macOS as well.
final class AirKeptRowHeightsTests: XCTestCase {
    func testAHeightAboveZeroIsKeptAsItIs() {
        var kept = AirKeptRowHeights()
        kept.keep(48, of: "text-of-amina")
        kept.keep(452.333, of: "photo-of-yusuf")
        XCTAssertEqual(kept.height(of: "text-of-amina"), 48)
        XCTAssertEqual(kept.height(of: "photo-of-yusuf"), 452.333)
        XCTAssertEqual(kept.count, 2)
    }

    func testARowThatStandsNoHeightKeepsNone() {
        let heights: [CGFloat] = [0, -0.0, -12]
        XCTAssertEqual(heights[1].sign, .minus, "the second height is not -0")
        for height in heights {
            var kept = AirKeptRowHeights()
            kept.keep(height, of: "caption-of-karim")
            XCTAssertNil(kept.height(of: "caption-of-karim"), "\(height) is given back as the guess of its row")
            XCTAssertEqual(kept.count, 0, "\(height) is kept")
        }
    }

    func testARowThatStandsNoHeightAnyMoreKeepsNoneOfBefore() {
        var kept = AirKeptRowHeights()
        kept.keep(82, of: "caption-of-karim")
        kept.keep(0, of: "caption-of-karim")
        XCTAssertNil(kept.height(of: "caption-of-karim"), "the row keeps the height it stood at before")
    }
}
