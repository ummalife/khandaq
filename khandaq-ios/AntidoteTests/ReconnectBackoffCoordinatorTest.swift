// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 A failed reconnect attempt is reported twice, by "rebootstrap completed" and by the 4 s check after
 the attempt. Each report used to count as an attempt and schedule a retry of its own, so the backoff
 gave up after half its attempts.
 */
class ReconnectBackoffCoordinatorTest: XCTestCase {
    private let coordinator = ReconnectBackoffCoordinator.shared

    override func setUp() {
        super.setUp()
        coordinator.onConnectionRestored()
    }

    override func tearDown() {
        coordinator.onConnectionRestored()
        super.tearDown()
    }

    func testTwoReportsOfOneFailedAttemptCountOnce() {
        coordinator.scheduleRetryIfStillOffline(reason: .offlinePeriodic)
        coordinator.scheduleRetryIfStillOffline(reason: .offlinePeriodic)

        XCTAssertEqual(coordinator.attempt, 1)
    }

    func testTheNextFailureCountsOnceTheRetryHasRun() {
        coordinator.scheduleRetryIfStillOffline(reason: .offlinePeriodic)

        // The first retry waits about 2 s: the 1 s base doubled, with ±30 % jitter (1.4 to 2.6 s).
        let ran = expectation(description: "the retry ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.8) {
            ran.fulfill()
        }
        wait(for: [ran], timeout: 5.0)

        coordinator.scheduleRetryIfStillOffline(reason: .offlinePeriodic)

        XCTAssertEqual(coordinator.attempt, 2)
    }

    /// docs/NETWORK.md rule 13: the app in front, a push wake or a background fetch while our node is offline start
    /// over at full speed, however short the time away: no relay rests, the backoff counts from its first attempt
    /// (it had given up after twelve), and the restricted-network mode's passes go at full speed. They used to wait for
    /// a network change or "Connect again".
    func testComingBackWhileOfflineStartsOverAtFullSpeed() {
        coordinator.scheduleRetryIfStillOffline(reason: .offlinePeriodic)
        XCTAssertEqual(coordinator.attempt, 1)
        XCTAssertTrue(coordinator.isReconnectPending)

        var clock: TimeInterval = 0
        let restricted = RestrictedNetworkMode(clock: { clock }, random: { 0.5 })
        for second in stride(from: 0, through: RestrictedNetworkMode.triggerTime, by: 5) {
            clock = second
            restricted.update(network: true, reached: false)
        }
        XCTAssertTrue(restricted.isSlow)

        let bootstrap = OCTSubmanagerBootstrapMock()
        XCTAssertTrue(coordinator.startOverIfOffline(.foreground, status: .none, bootstrap: bootstrap, restricted: restricted))
        XCTAssertEqual(bootstrap.forgetCount, 1, "the relays kept their rests")
        XCTAssertEqual(bootstrap.rebootstrapCount, 1, "no pass now")
        XCTAssertEqual(coordinator.attempt, 0, "the backoff went on from where it was")
        XCTAssertFalse(coordinator.isReconnectPending, "the pass now takes the waiting retry's place")
        XCTAssertFalse(restricted.isSlow)

        let online = OCTSubmanagerBootstrapMock()
        XCTAssertFalse(coordinator.startOverIfOffline(.foreground, status: .UDP, bootstrap: online, restricted: restricted))
        XCTAssertEqual(online.forgetCount + online.rebootstrapCount, 0, "online, the caller goes its own way")
    }
}
