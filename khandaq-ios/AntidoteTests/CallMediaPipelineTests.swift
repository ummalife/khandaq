// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (calls, 30.11): toxav asked for an iteration interval of 0 whenever two video frames completed in one
 tox_iterate batch, the GCD timer of OCTToxAV then fired about 100 000 times a second, and each fire took the lock
 that toxav_audio_send_frame and toxav_video_send_frame only trylock: about half of the outgoing frames of a video
 call were given up, and only the verbose log said so.
 */
class ToxAVTimerFloorTests: XCTestCase {
    func testAnIntervalOfZeroArmsTheTimerAt5ms() {
        XCTAssertEqual(OCTToxAV.timerInterval(forIterationInterval: 0), 5)
    }

    func testAnIntervalUnder5msArmsTheTimerAt5ms() {
        for interval: UInt32 in 1...4 {
            XCTAssertEqual(OCTToxAV.timerInterval(forIterationInterval: interval), 5, "toxav asked for \(interval) ms")
        }
    }

    func testLongerIntervalsAreTheOnesToxavAsksFor() {
        XCTAssertEqual(OCTToxAV.timerInterval(forIterationInterval: 5), 5)
        XCTAssertEqual(OCTToxAV.timerInterval(forIterationInterval: 14), 14)
        XCTAssertEqual(OCTToxAV.timerInterval(forIterationInterval: 200), 200, "the interval of no call")
    }
}

class ToxAVBusyRetryTests: XCTestCase {
    func testAFrameToxavWasBusyForIsTriedAgainUntilToxavTakesIt() {
        var calls = 0
        let attempts = OCTToxAV.attemptWhileBusy({
            calls += 1
            return calls < 3
        }, maxAttempts: 4, pauseMicroseconds: 0)

        XCTAssertEqual(calls, 3, "busy twice, then taken")
        XCTAssertEqual(attempts, 3)
    }

    func testAFrameToxavTakesAtOnceIsTriedOnce() {
        var calls = 0
        let attempts = OCTToxAV.attemptWhileBusy({
            calls += 1
            return false
        }, maxAttempts: 4, pauseMicroseconds: 0)

        XCTAssertEqual(calls, 1)
        XCTAssertEqual(attempts, 1)
    }

    func testTheTriesStopAtTheLimit() {
        var calls = 0
        let attempts = OCTToxAV.attemptWhileBusy({
            calls += 1
            return true
        }, maxAttempts: 4, pauseMicroseconds: 0)

        XCTAssertEqual(calls, 4)
        XCTAssertEqual(attempts, 4)
    }

    func testTheTriesWaitBetweenThemButNotAfterTheLast() {
        var calls = 0
        let start = Date()
        _ = OCTToxAV.attemptWhileBusy({
            calls += 1
            return true
        }, maxAttempts: 3, pauseMicroseconds: 20_000)
        let elapsed = Date().timeIntervalSince(start)

        XCTAssertEqual(calls, 3)
        XCTAssertGreaterThanOrEqual(elapsed, 0.040, "two pauses of 20 ms between three tries")
    }
}

class CallMediaStatsTests: XCTestCase {
    func testThereIsNoReportBeforeAPeriodHasPassed() {
        let stats = OCTCallMediaStats(reportPeriod: 10)
        XCTAssertNil(stats.takeReport(at: 100, droppedFrames: nil), "the first call starts the period")
        stats.add(50, to: .audioSent)
        XCTAssertNil(stats.takeReport(at: 109.9, droppedFrames: nil))
        XCTAssertEqual(stats.valueOf(.audioSent), 50, "the counters wait for the report")
    }

    func testTheReportSaysWhatBecameOfTheFramesAndCountsTheDroppedOnes() {
        let stats = OCTCallMediaStats(reportPeriod: 10)
        _ = stats.takeReport(at: 100, droppedFrames: nil)
        stats.add(497, to: .audioSent)
        stats.add(3, to: .audioSentAfterBusy)
        stats.add(2, to: .audioDroppedBusy)
        stats.add(1, to: .audioFailed)
        stats.add(290, to: .videoSent)
        stats.add(4, to: .videoDroppedBusy)
        stats.add(2000, to: .toxAVIterations)

        var dropped: UInt32 = 0
        let report = stats.takeReport(at: 110, droppedFrames: &dropped)

        XCTAssertNotNil(report)
        XCTAssertEqual(dropped, 6, "2 audio and 4 video frames given up")
        XCTAssertTrue(report?.contains("over 10 s") ?? false, report ?? "")
        XCTAssertTrue(report?.contains("audio sent 497 (after busy 3), dropped busy 2, failed 1") ?? false, report ?? "")
        XCTAssertTrue(report?.contains("video sent 290 (after busy 0), dropped busy 4, failed 0") ?? false, report ?? "")
        XCTAssertTrue(report?.contains("toxav iterations 2000") ?? false, report ?? "")
    }

    func testTheCountersStartFromZeroAfterAReport() {
        let stats = OCTCallMediaStats(reportPeriod: 10)
        _ = stats.takeReport(at: 0, droppedFrames: nil)
        stats.add(5, to: .videoSent)
        XCTAssertNotNil(stats.takeReport(at: 10, droppedFrames: nil))

        XCTAssertEqual(stats.valueOf(.videoSent), 0)
        stats.add(7, to: .videoSent)
        XCTAssertNil(stats.takeReport(at: 15, droppedFrames: nil), "the next period started at the report")
        let report = stats.takeReport(at: 20, droppedFrames: nil)
        XCTAssertTrue(report?.contains("video sent 7 ") ?? false, report ?? "")
    }

    func testAPeriodWithoutAnyFrameMakesNoReport() {
        let stats = OCTCallMediaStats(reportPeriod: 10)
        _ = stats.takeReport(at: 0, droppedFrames: nil)
        stats.add(50, to: .toxAVIterations)

        var dropped: UInt32 = 9
        XCTAssertNil(stats.takeReport(at: 10, droppedFrames: &dropped), "no call: the log stays quiet")
        XCTAssertEqual(dropped, 0)
    }

    func testCountersAddUpFromManyThreads() {
        let stats = OCTCallMediaStats(reportPeriod: 10)
        DispatchQueue.concurrentPerform(iterations: 8) { _ in
            for _ in 0..<1000 {
                stats.add(1, to: .audioSent)
            }
        }
        XCTAssertEqual(stats.valueOf(.audioSent), 8000)
    }
}
