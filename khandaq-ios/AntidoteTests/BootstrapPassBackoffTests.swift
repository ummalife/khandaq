// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 10, power P8): one backoff for every bootstrap pass while our node is offline: 3, 6, 12, 30 s after the
 pass before, then every 60 s, each with ±30 % jitter. No network, no pass. Another network, the app in front, a push
 wake, "Connect again" and our node connecting or dropping start it over. Online the passes go as before.
 */
final class BootstrapPassBackoffTests: XCTestCase {
    private var clock: TimeInterval = 0
    private var unit = 0.5

    private func makeBackoff() -> BootstrapPassBackoff {
        return BootstrapPassBackoff(clock: { [unowned self] in self.clock }, random: { [unowned self] in self.unit })
    }

    private func pace(_ backoff: BootstrapPassBackoff, restricted: RestrictedNetworkMode.Pace = .full) -> OCTBootstrapPace {
        return backoff.pace { restricted }
    }

    /// The times in [0, `until`] at which passes run when one is asked for every second.
    private func passTimes(_ backoff: BootstrapPassBackoff, until: TimeInterval) -> [TimeInterval] {
        var times = [TimeInterval]()
        for second in stride(from: 0.0, through: until, by: 1) {
            clock = second
            if pace(backoff) != .skip {
                times.append(second)
            }
        }
        return times
    }

    func testTheGapsAre3_6_12_30AndThen60Seconds() {
        XCTAssertEqual((0..<7).map { BootstrapPassBackoff.interval(afterPasses: $0) }, [3, 6, 12, 30, 60, 60, 60])
        XCTAssertEqual(BootstrapPassBackoff.interval(afterPasses: -1), 3)
    }

    func testOfflineThePassesBackOffAndEveryOtherPassIsSkipped() {
        let backoff = makeBackoff()
        XCTAssertEqual(passTimes(backoff, until: 300), [0, 3, 9, 21, 51, 111, 171, 231, 291])
        XCTAssertEqual(backoff.passCount, 9)
    }

    func testEveryGapHasItsJitter() {
        unit = 0
        let early = makeBackoff()
        XCTAssertEqual(passTimes(early, until: 100), [0, 3, 8, 17, 38, 80], "70 % of 3, 6, 12, 30, 60, rounded up")
        unit = 1
        let late = makeBackoff()
        XCTAssertEqual(passTimes(late, until: 100), [0, 4, 12, 28, 67], "130 % of 3, 6, 12, 30")
    }

    func testWithNoNetworkThereIsNoPassAndItsReturnStartsOver() {
        let backoff = makeBackoff()
        _ = passTimes(backoff, until: 60)
        backoff.noteNetwork(false)
        clock = 1_000
        XCTAssertEqual(pace(backoff), .skip, "no network, no pass")
        clock = 5_000
        XCTAssertEqual(pace(backoff), .skip)

        backoff.noteNetwork(true)
        XCTAssertEqual(pace(backoff), .full, "the network is back: a pass at once")
        clock = 5_002.5
        XCTAssertEqual(pace(backoff), .skip)
        clock = 5_003
        XCTAssertEqual(pace(backoff), .full, "and the gaps count from 3 s again")
    }

    func testStartingOverRunsAPassAtOnce() {
        let backoff = makeBackoff()
        _ = passTimes(backoff, until: 120)
        clock = 125
        XCTAssertEqual(pace(backoff), .skip)
        backoff.restart()
        XCTAssertEqual(pace(backoff), .full)
        XCTAssertEqual(backoff.passCount, 1)
    }

    func testConnectingOrDroppingStartsOverAndOnlineThePassesGoAsBefore() {
        let backoff = makeBackoff()
        _ = passTimes(backoff, until: 120)
        backoff.noteOnline(true)
        clock = 121
        XCTAssertEqual(pace(backoff), .full)
        XCTAssertEqual(pace(backoff), .full, "online the backoff holds nothing back")
        XCTAssertEqual(pace(backoff, restricted: .wait), .skip, "the restricted-network mode still paces")

        backoff.noteOnline(false)
        XCTAssertEqual(pace(backoff), .full, "a new outage begins with a pass at once")
        XCTAssertEqual(pace(backoff), .skip)
    }

    func testThePassesTheRestrictedModeHoldsBackDoNotCount() {
        let backoff = makeBackoff()
        XCTAssertEqual(pace(backoff, restricted: .wait), .skip)
        XCTAssertEqual(backoff.passCount, 0)
        XCTAssertEqual(pace(backoff, restricted: .slow), .fastOnly)
        XCTAssertEqual(backoff.passCount, 1)
    }

    /// The restricted-network mode is asked only for a pass the backoff lets through: every pass it is asked for runs,
    /// and sets when its next slow pass is due.
    func testTheRestrictedModeIsAskedOnlyForAPassThatRuns() {
        let backoff = makeBackoff()
        var asked = 0
        for second in 0..<10 {
            clock = TimeInterval(second)
            _ = backoff.pace {
                asked += 1
                return .full
            }
        }
        XCTAssertEqual(asked, 3, "passes at 0, 3 and 9 s")
    }

    func testAWakeThatStartsOverLetsThePassThroughAtOnce() {
        let backoff = makeBackoff()
        _ = passTimes(backoff, until: 120)
        clock = 125
        let bootstrap = OCTSubmanagerBootstrapMock()
        let coordinator = ReconnectBackoffCoordinator(clock: { 0 })
        XCTAssertTrue(coordinator.startOverIfOffline(.pushWake, status: .none, bootstrap: bootstrap,
                                                     restricted: RestrictedNetworkMode(clock: { 0 }),
                                                     passBackoff: backoff))
        XCTAssertEqual(pace(backoff), .full)
    }
}
