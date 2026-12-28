// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.1): the ladder of a call's video, the cases of Android's
 CallVideoLadderTest one for one. The rate the video goes at picks the short side of what is sent, 1080, 720 or 480,
 never above the camera's: below 1500 kbit/s 720, below 600 480. Down is at once; up is one rung at a time, only after
 the rate stayed at the rung's threshold and a fifth more for ten seconds, counted again after every step. A mean of more
 than 40 ms over the last 30 encodes takes one rung down for the rest of the call. The numbers are the same on every
 client.
 */
final class CallVideoLadderTests: XCTestCase {
    private let fullHd = 1080

    func testTheRateAloneGivesTheRung() {
        XCTAssertEqual(OCTCallVideoLadder.rung(forKbps: 0), 480)
        XCTAssertEqual(OCTCallVideoLadder.rung(forKbps: 599), 480)
        XCTAssertEqual(OCTCallVideoLadder.rung(forKbps: 600), 720)
        XCTAssertEqual(OCTCallVideoLadder.rung(forKbps: 1499), 720)
        XCTAssertEqual(OCTCallVideoLadder.rung(forKbps: 1500), 1080)
        XCTAssertEqual(OCTCallVideoLadder.rung(forKbps: 4000), 1080)
        // A step up waits for the threshold and a fifth more.
        XCTAssertEqual(OCTCallVideoLadder.upKbps(forRung: 1080), 1800)
        XCTAssertEqual(OCTCallVideoLadder.upKbps(forRung: 720), 720)
    }

    func testTheFirstFrameTakesTheRungOfTheRateAtOnce() {
        XCTAssertEqual(OCTCallVideoLadder().shortSide(frame: fullHd, kbps: 600, nowMs: 0), 720)
        XCTAssertEqual(OCTCallVideoLadder().shortSide(frame: fullHd, kbps: 2000, nowMs: 0), 1080)
        XCTAssertEqual(OCTCallVideoLadder().shortSide(frame: fullHd, kbps: 300, nowMs: 0), 480)
    }

    func testDownIsAtOnceAndMayTakeTwoRungs() {
        let ladder = OCTCallVideoLadder()
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 2000, nowMs: 0), 1080)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1499, nowMs: 1), 720)
        let other = OCTCallVideoLadder()
        XCTAssertEqual(other.shortSide(frame: fullHd, kbps: 2000, nowMs: 0), 1080)
        XCTAssertEqual(other.shortSide(frame: fullHd, kbps: 599, nowMs: 1), 480)
    }

    func testUpWaitsTenSecondsAtTheThresholdAndItsMargin() {
        let ladder = OCTCallVideoLadder()
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 600, nowMs: 0), 720)
        for t in stride(from: Int64(1), to: 10_001, by: 100) {
            XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1800, nowMs: t), 720, "at \(t) ms")
        }
        // The rate came to 1800 at 1 ms: ten seconds later, not before.
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1800, nowMs: 10_000), 720)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1800, nowMs: 10_001), 1080)
    }

    func testARateOverTheThresholdButUnderItsMarginNeverClimbs() {
        let ladder = OCTCallVideoLadder()
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 600, nowMs: 0), 720)
        for t in stride(from: Int64(1), through: 60_000, by: 100) {
            XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1799, nowMs: t), 720, "at \(t) ms")
        }
        let low = OCTCallVideoLadder()
        XCTAssertEqual(low.shortSide(frame: fullHd, kbps: 500, nowMs: 0), 480)
        for t in stride(from: Int64(1), through: 60_000, by: 100) {
            XCTAssertEqual(low.shortSide(frame: fullHd, kbps: 719, nowMs: t), 480, "at \(t) ms")
        }
    }

    func testADipUnderTheMarginStartsTheTenSecondsAgain() {
        let ladder = OCTCallVideoLadder()
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 600, nowMs: 0), 720)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1800, nowMs: 1), 720)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1800, nowMs: 6_000), 720)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1700, nowMs: 6_050), 720)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1800, nowMs: 6_100), 720)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1800, nowMs: 12_000), 720)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1800, nowMs: 16_099), 720)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1800, nowMs: 16_100), 1080)
    }

    func testUpIsOneRungAtATimeAndEachStepStartsTheTenSecondsAgain() {
        let ladder = OCTCallVideoLadder()
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 500, nowMs: 0), 480)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 1), 480)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 10_001), 720)
        // The rate stayed over 1800 all along: 1080 still waits ten seconds from the step.
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 10_002), 720)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 20_001), 720)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 20_002), 1080)
    }

    func testAStepDownStartsTheTenSecondsAgain() {
        let ladder = OCTCallVideoLadder()
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 2000, nowMs: 0), 1080)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1400, nowMs: 1), 720)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1900, nowMs: 2), 720)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1900, nowMs: 10_001), 720)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1900, nowMs: 10_002), 1080)
    }

    func testTheCameraIsTheTop() {
        let hd = OCTCallVideoLadder()
        for t in stride(from: Int64(0), through: 60_000, by: 100) {
            XCTAssertEqual(hd.shortSide(frame: 720, kbps: 5000, nowMs: t), 720)
        }
        let small = OCTCallVideoLadder()
        for t in stride(from: Int64(0), through: 60_000, by: 100) {
            XCTAssertEqual(small.shortSide(frame: 480, kbps: 5000, nowMs: t), 480)
            XCTAssertEqual(small.shortSide(frame: 480, kbps: 100, nowMs: t), 480)
        }
        XCTAssertEqual(OCTCallVideoLadder().shortSide(frame: 360, kbps: 100, nowMs: 0), 360)
        // A smaller camera (the other one) is its own top at once.
        let turned = OCTCallVideoLadder()
        XCTAssertEqual(turned.shortSide(frame: fullHd, kbps: 2000, nowMs: 0), 1080)
        XCTAssertEqual(turned.shortSide(frame: 720, kbps: 2000, nowMs: 1), 720)
    }

    func testACameraOfFewerLinesThanTheLadderGivesWayToALargerOneAtOnce() {
        let ladder = OCTCallVideoLadder()
        XCTAssertEqual(ladder.shortSide(frame: 360, kbps: 3000, nowMs: 0), 360)
        XCTAssertEqual(ladder.shortSide(frame: 360, kbps: 3000, nowMs: 20_000), 360)
        // The other camera has 1080 lines: the rung of the rate at once, as for a first frame.
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 20_001), 1080)
    }

    func testSlowEncodesTakeOneRungDownForTheRestOfTheCall() {
        let ladder = OCTCallVideoLadder()
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 0), 1080)
        for _ in 0..<29 {
            ladder.encoded(50)
        }
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 1), 1080, "29 encodes say nothing yet")
        ladder.encoded(50)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 2), 720)
        for t in stride(from: Int64(3), through: 120_000, by: 100) {
            XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: t), 720, "at \(t) ms")
        }
        // The 30 after the step are measured again: still slow, one rung more.
        for _ in 0..<30 {
            ladder.encoded(45)
        }
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 120_001), 480)
        // A new call starts afresh.
        ladder.reset()
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 0), 1080)
    }

    func testAMeanOf40MsIsNotSlow() {
        let ladder = OCTCallVideoLadder()
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 0), 1080)
        for i in 0..<90 {
            ladder.encoded(i % 2 == 0 ? 30 : 50)
        }
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 1), 1080)
        ladder.encoded(80)
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 2), 720, "the last 30: a mean over 40")
    }

    func testTheEncodesOfAnotherRungDoNotCount() {
        let ladder = OCTCallVideoLadder()
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 3000, nowMs: 0), 1080)
        for _ in 0..<20 {
            ladder.encoded(60)
        }
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1000, nowMs: 1), 720)
        for _ in 0..<10 {
            ladder.encoded(60)
        }
        XCTAssertEqual(ladder.shortSide(frame: fullHd, kbps: 1000, nowMs: 2), 720)
        XCTAssertEqual(climb(ladder, from: 3, kbps: 3000), 1080, "the rate takes it up again: nothing capped it")
    }

    /// The rung after the rate `kbps` held from `from` for ten seconds and a millisecond.
    private func climb(_ ladder: OCTCallVideoLadder, from: Int64, kbps: Int64) -> Int {
        _ = ladder.shortSide(frame: fullHd, kbps: kbps, nowMs: from)
        return ladder.shortSide(frame: fullHd, kbps: kbps, nowMs: from + OCTCallVideoLadder.upHoldMs + 1)
    }

    func testTheRungsKeepTheProportionsOnSidesOf16() {
        XCTAssertEqual(OCTCallVideoLadder.size(width: 1920, height: 1080, shortSide: 720), CGSize(width: 1280, height: 720))
        XCTAssertEqual(OCTCallVideoLadder.size(width: 1920, height: 1080, shortSide: 480), CGSize(width: 848, height: 480))
        XCTAssertEqual(OCTCallVideoLadder.size(width: 1080, height: 1920, shortSide: 480), CGSize(width: 480, height: 848))
        XCTAssertEqual(OCTCallVideoLadder.size(width: 1080, height: 1920, shortSide: 720), CGSize(width: 720, height: 1280))
        XCTAssertEqual(OCTCallVideoLadder.size(width: 1280, height: 720, shortSide: 480), CGSize(width: 848, height: 480))
        XCTAssertEqual(OCTCallVideoLadder.size(width: 1280, height: 720, shortSide: 720), CGSize(width: 1280, height: 720))
        XCTAssertEqual(OCTCallVideoLadder.size(width: 1920, height: 1080, shortSide: 1080),
                       CGSize(width: 1920, height: 1080))
        XCTAssertEqual(OCTCallVideoLadder.size(width: 640, height: 480, shortSide: 480), CGSize(width: 640, height: 480))
        XCTAssertEqual(OCTCallVideoLadder.upHoldMs, 10_000)
        XCTAssertEqual(OCTCallVideoLadder.slowEncodeMs, 40)
        XCTAssertEqual(OCTCallVideoLadder.encodesMeasured, 30)
        XCTAssertEqual(OCTCallVideoLadder.kbpsFor1080, 1500)
        XCTAssertEqual(OCTCallVideoLadder.kbpsFor720, 600)
        XCTAssertEqual(OCTCallVideoLadder.upMarginPercent, 20)
    }
}

/**
 KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.1): a frame of the call's camera made smaller for the ladder, as
 Android's YuvScaleTest: the camera's NV12 (luma, then Cb and Cr woven) written as the three tight planes toxav takes,
 every pixel the mean of the two by two pixels of the source around its centre.
 */
final class CallVideoScaleTests: XCTestCase {
    /// An NV12 frame of `width` by `height`, each plane one value, every row `pad` bytes longer than the picture and its
    /// padding 255.
    private struct Frame {
        var y: [UInt8]
        var cbcr: [UInt8]
        let rowBytes: Int
        let width: Int
        let height: Int

        init(_ width: Int, _ height: Int, y: UInt8, cb: UInt8, cr: UInt8, pad: Int = 0) {
            self.width = width
            self.height = height
            rowBytes = width + pad
            let padding = [UInt8](repeating: 255, count: pad)
            var lumaRow = [UInt8](repeating: y, count: width)
            lumaRow.append(contentsOf: padding)
            var wovenRow: [UInt8] = []
            wovenRow.reserveCapacity(rowBytes)
            for _ in 0..<(width / 2) {
                wovenRow.append(cb)
                wovenRow.append(cr)
            }
            wovenRow.append(contentsOf: padding)
            self.y = Array([[UInt8]](repeating: lumaRow, count: height).joined())
            cbcr = Array([[UInt8]](repeating: wovenRow, count: height / 2).joined())
        }
    }

    private struct Planes {
        var ok = false
        var y: [UInt8]
        var u: [UInt8]
        var v: [UInt8]
    }

    private func scale(_ frame: Frame, to width: Int, _ height: Int, with scaler: OCTYuvScale = OCTYuvScale()) -> Planes {
        var y = [UInt8](repeating: 0, count: width * height)
        var u = [UInt8](repeating: 0, count: width * height / 4)
        var v = [UInt8](repeating: 0, count: width * height / 4)
        let ok = scaler.scale(y: frame.y, yRowBytes: frame.rowBytes, cbcr: frame.cbcr, cbcrRowBytes: frame.rowBytes,
                              fromWidth: frame.width, fromHeight: frame.height, dstY: &y, dstU: &u, dstV: &v,
                              toWidth: width, toHeight: height)
        return Planes(ok: ok, y: y, u: u, v: v)
    }

    private func assertAll(_ plane: [UInt8], _ value: UInt8, _ name: String, line: UInt = #line) {
        XCTAssertFalse(plane.isEmpty, name, line: line)
        if let wrong = plane.firstIndex(where: { $0 != value }) {
            XCTFail("\(name): byte \(wrong) is \(plane[wrong]), not \(value)", line: line)
        }
    }

    func testEachPlaneKeepsItsOwnValue() {
        let out = scale(Frame(1920, 1080, y: 100, cb: 50, cr: 200), to: 1280, 720)
        XCTAssertTrue(out.ok)
        assertAll(out.y, 100, "Y")
        assertAll(out.u, 50, "U")
        assertAll(out.v, 200, "V")
    }

    func testEveryPixelIsTheMeanOfTheTwoByTwoAroundItsCentre() {
        // Six by four to four by two: the columns start at 0, 1, 3, 4 and the rows at 0 and 2.
        XCTAssertEqual(OCTYuvScale.starts(from: 6, to: 4)?.map { $0.intValue } ?? [], [0, 1, 3, 4])
        XCTAssertEqual(OCTYuvScale.starts(from: 4, to: 2)?.map { $0.intValue } ?? [], [0, 2])
        var frame = Frame(6, 4, y: 0, cb: 128, cr: 128)
        for row in 0..<4 {
            for column in 0..<6 {
                frame.y[row * 6 + column] = UInt8(10 * column + 40 * row)
            }
        }
        let out = scale(frame, to: 4, 2)
        XCTAssertTrue(out.ok)
        XCTAssertEqual(out.y, [25, 35, 55, 65, 105, 115, 135, 145])
        // Rounded to the nearest: 0, 1, 1 and 1 make 1.
        var odd = Frame(4, 4, y: 0, cb: 0, cr: 0)
        odd.y[1] = 1
        odd.y[4] = 1
        odd.y[5] = 1
        XCTAssertEqual(scale(odd, to: 2, 2).y.first, 1)
    }

    func testThePlanesDoNotMixAtTheirEdges() {
        let out = scale(Frame(1280, 720, y: 1, cb: 2, cr: 3), to: 848, 480)
        XCTAssertTrue(out.ok)
        XCTAssertEqual(out.y.count, 848 * 480)
        XCTAssertEqual(out.u.count, 424 * 240)
        XCTAssertEqual([out.y.first, out.y.last], [1, 1])
        XCTAssertEqual([out.u.first, out.u.last], [2, 2])
        XCTAssertEqual([out.v.first, out.v.last], [3, 3])
        assertAll(out.u, 2, "U")
        assertAll(out.v, 3, "V")
    }

    func testCbAndCrStayApart() {
        let out = scale(Frame(1920, 1080, y: 10, cb: 20, cr: 230), to: 848, 480)
        XCTAssertTrue(out.ok)
        assertAll(out.y, 10, "Y")
        assertAll(out.u, 20, "U")
        assertAll(out.v, 230, "V")
    }

    func testAFrameStandingUprightIsMadeSmallerToo() {
        let out = scale(Frame(1080, 1920, y: 7, cb: 8, cr: 9), to: 480, 848)
        XCTAssertTrue(out.ok)
        XCTAssertEqual(out.y.count, 480 * 848)
        assertAll(out.y, 7, "Y")
        assertAll(out.u, 8, "U")
        assertAll(out.v, 9, "V")
    }

    /// The camera's rows may be longer than its picture: what lies past the picture is never read. One scale takes the
    /// next size of the ladder too, and refuses a size it does not take, writing nothing.
    func testLongerRowsAnotherSizeAndSizesNotTaken() {
        let scaler = OCTYuvScale()
        let padded = Frame(1280, 720, y: 40, cb: 60, cr: 90, pad: 64)
        let first = scale(padded, to: 848, 480, with: scaler)
        XCTAssertTrue(first.ok)
        assertAll(first.y, 40, "Y")
        assertAll(first.u, 60, "U")
        assertAll(first.v, 90, "V")
        let next = scale(padded, to: 640, 360, with: scaler)
        XCTAssertTrue(next.ok)
        assertAll(next.y, 40, "Y")
        assertAll(next.v, 90, "V")
        for (width, height) in [(1920, 1080), (1281, 720), (848, 481), (0, 0)] {
            let refused = scale(padded, to: width, height, with: scaler)
            XCTAssertFalse(refused.ok, "\(width)x\(height)")
            XCTAssertFalse(refused.y.contains { $0 != 0 }, "\(width)x\(height) wrote")
        }
        XCTAssertNil(OCTYuvScale.starts(from: 1, to: 1))
        XCTAssertNil(OCTYuvScale.starts(from: 4, to: 5))
        XCTAssertNil(OCTYuvScale.starts(from: 4, to: 0))
    }
}
