// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (iOS return to the network, docs/NETWORK.md rule 66): the returns of the app to the screen. The first of a run
 is cold; the time away and asleep comes from the clocks of the leave before, the wall clock alone once the device
 started again; a return takes what toxcore did until the app leaves, 3 minutes at most; the last 20 are kept.
 */
final class ReturnMeterTests: XCTestCase {
    private final class FakeWatch: ReturnWatching {
        var marks: [OCTToxConnectionStatus] = []
        var current = ReturnWatchTimes()

        func mark(selfStatus: OCTToxConnectionStatus) {
            marks.append(selfStatus)
            current = ReturnWatchTimes()
        }

        func times() -> ReturnWatchTimes {
            return current
        }
    }

    private let suite = "ReturnMeterTests"
    private var defaults: UserDefaults!
    private var watch: FakeWatch!
    private var wall = Date(timeIntervalSince1970: 1_800_000_000)
    private var sleepCounting: TimeInterval = 10_000
    private var uptime: TimeInterval = 9_000
    private var scheduled: [(delay: TimeInterval, block: () -> Void)] = []

    override func setUp() {
        super.setUp()
        UserDefaults().removePersistentDomain(forName: suite)
        defaults = UserDefaults(suiteName: suite)
        watch = FakeWatch()
        scheduled = []
    }

    override func tearDown() {
        UserDefaults().removePersistentDomain(forName: suite)
        defaults = nil
        watch = nil
        super.tearDown()
    }

    /// A meter of a new run of the app, on the clocks and the store of the test.
    private func meter() -> ReturnMeter {
        return ReturnMeter(watch: watch,
                           defaults: defaults,
                           wall: { [unowned self] in self.wall },
                           sleepCounting: { [unowned self] in self.sleepCounting },
                           uptime: { [unowned self] in self.uptime },
                           schedule: { [unowned self] delay, block in self.scheduled.append((delay, block)) })
    }

    /// `seconds` go by, `asleep` of them with the device asleep.
    private func pass(_ seconds: TimeInterval, asleep: TimeInterval = 0) {
        wall = wall.addingTimeInterval(seconds)
        sleepCounting += seconds
        uptime += seconds - asleep
    }

    func testTheFirstReturnOfARunIsColdAndTheNextOnesWarm() {
        let meter = self.meter()

        meter.cameToFront(status: .none)
        pass(40)
        meter.wentToBackground()
        pass(600, asleep: 570)
        meter.cameToFront(status: .UDP)

        let records = meter.records()
        XCTAssertEqual(records.count, 2)
        XCTAssertEqual(records[0].cold, true)
        XCTAssertNil(records[0].awaySeconds)
        XCTAssertNil(records[0].sleptSeconds)
        XCTAssertEqual(records[0].status, "none")
        XCTAssertEqual(records[0].watchedSeconds, 40)
        XCTAssertEqual(records[1].cold, false)
        XCTAssertEqual(records[1].awaySeconds, 600)
        XCTAssertEqual(records[1].sleptSeconds, 570)
        XCTAssertEqual(records[1].status, "udp")
        XCTAssertEqual(watch.marks, [.none, .UDP])
    }

    func testAReturnTakesWhatToxcoreDidUntilTheAppLeaves() {
        let meter = self.meter()
        meter.cameToFront(status: .TCP)
        pass(12)
        watch.current = ReturnWatchTimes(offlineMs: 1_200, onlineMs: 3_400, friendDropMs: 900, friendUpMs: 3_500,
                                         friendPacketMs: 3_600, udpReadErrors: 2, udpReadErrno: 9)

        XCTAssertEqual(meter.records().last?.onlineMs, 3_400, "the return watched now is in the records as it is")

        meter.wentToBackground()
        watch.current = ReturnWatchTimes()

        let record = meter.records().last
        XCTAssertEqual(record?.offlineMs, 1_200)
        XCTAssertEqual(record?.onlineMs, 3_400)
        XCTAssertEqual(record?.friendDropMs, 900)
        XCTAssertEqual(record?.friendUpMs, 3_500)
        XCTAssertEqual(record?.friendPacketMs, 3_600)
        XCTAssertEqual(record?.udpReadErrors, 2)
        XCTAssertEqual(record?.udpReadErrno, 9)
        XCTAssertEqual(record?.watchedSeconds, 12)
    }

    func testAReturnIsWatchedForThreeMinutesAtMost() {
        let meter = self.meter()
        meter.cameToFront(status: .UDP)
        XCTAssertEqual(scheduled.map { $0.delay }, [180])

        pass(180)
        watch.current.friendPacketMs = 170_000
        scheduled[0].block()
        pass(60)
        watch.current.friendPacketMs = 5

        let records = meter.records()
        XCTAssertEqual(records.count, 1)
        XCTAssertEqual(records[0].friendPacketMs, 170_000)
        XCTAssertEqual(records[0].watchedSeconds, 180)

        meter.wentToBackground()
        XCTAssertEqual(meter.records().count, 1, "a return finished does not finish again")
    }

    func testTheTimerOfAReturnThatEndedDoesNotEndTheNext() {
        let meter = self.meter()
        meter.cameToFront(status: .UDP)
        pass(10)
        meter.wentToBackground()
        pass(20)
        meter.cameToFront(status: .UDP)
        pass(5)

        scheduled[0].block()

        XCTAssertEqual(meter.records().count, 2)
        pass(5)
        XCTAssertEqual(meter.records().last?.watchedSeconds, 10, "the second return is still watched")
    }

    func testAColdReturnKnowsHowLongTheAppWasAwayInTheRunBefore() {
        let before = self.meter()
        before.cameToFront(status: .UDP)
        pass(30)
        before.wentToBackground()

        pass(3_600, asleep: 3_500)
        let meter = self.meter()
        meter.cameToFront(status: .none)

        let record = meter.records().last
        XCTAssertEqual(meter.records().count, 2, "the returns of the run before are kept")
        XCTAssertEqual(record?.cold, true)
        XCTAssertEqual(record?.awaySeconds, 3_600)
        XCTAssertEqual(record?.sleptSeconds, 3_500)
    }

    func testAfterTheDeviceStartedAgainTheTimeAwayIsTheWallClocksAndTheSleepIsNotKnown() {
        let before = self.meter()
        before.cameToFront(status: .UDP)
        before.wentToBackground()

        wall = wall.addingTimeInterval(7_200)
        sleepCounting = 300
        uptime = 290
        let meter = self.meter()
        meter.cameToFront(status: .none)

        let record = meter.records().last
        XCTAssertEqual(record?.awaySeconds, 7_200)
        XCTAssertNil(record?.sleptSeconds)
    }

    func testARunThatEndedInFrontLeavesNoTimeAwayToTheNext() {
        let before = self.meter()
        before.cameToFront(status: .UDP)
        before.wentToBackground()
        pass(100)
        before.cameToFront(status: .UDP)

        pass(1_000)
        let meter = self.meter()
        meter.cameToFront(status: .none)

        XCTAssertNil(meter.records().last?.awaySeconds)
    }

    func testTheLastTwentyReturnsAreKept() {
        let meter = self.meter()
        for _ in 0..<25 {
            meter.cameToFront(status: .UDP)
            pass(1)
            meter.wentToBackground()
            pass(1)
        }

        let records = meter.records()
        XCTAssertEqual(records.count, 20)
        XCTAssertEqual(records.first?.returnedAt, Date(timeIntervalSince1970: 1_800_000_010))
    }
}
