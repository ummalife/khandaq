// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 10, power P3): the app's timers go by events. Delivery retries back off from 5 s to 60 s and start over
 whenever something new of ours is written, the first retry 5 s later at the latest. The offline watchdog looks when
 told something changed and, while our node is offline with a network, when its clock is due, every 15 s at the latest.
 */
final class BackgroundTimersTests: XCTestCase {
    func testDeliveryRetriesBackOffFromFiveSecondsToAMinute() {
        let gaps = (0..<7).map { MessageDeliveryWatchdog.interval(afterRetries: $0) }
        XCTAssertEqual(gaps, [5, 10, 20, 40, 60, 60, 60])
        XCTAssertEqual(MessageDeliveryWatchdog.interval(afterRetries: -1), 5)
    }

    func testSomethingNewOfOursBringsTheNextRetryWithinFiveSecondsAndNeverPushesItBack() {
        let now = Date(timeIntervalSince1970: 1_000)
        XCTAssertEqual(MessageDeliveryWatchdog.nextRetry(scheduled: nil, now: now), now.addingTimeInterval(5))
        XCTAssertEqual(MessageDeliveryWatchdog.nextRetry(scheduled: now.addingTimeInterval(60), now: now),
                       now.addingTimeInterval(5), "a backed-off retry comes 5 s from now instead")
        XCTAssertEqual(MessageDeliveryWatchdog.nextRetry(scheduled: now.addingTimeInterval(2), now: now),
                       now.addingTimeInterval(2), "a run of new messages does not push the retry back")
    }

    private final class Node {
        var online = false
        var reachable = true
        var pending = false
    }

    private func watchdog(_ node: Node) -> OfflineReconnectWatchdog {
        return OfflineReconnectWatchdog(isOnline: { node.online },
                                        isReachable: { node.reachable },
                                        isReconnectPending: { node.pending },
                                        requestReconnect: {},
                                        nextInterval: { 15 })
    }

    func testOnlineOrWithNoNetworkTheWatchdogWaitsToBeTold() {
        let node = Node()
        let dog = watchdog(node)
        let start = Date(timeIntervalSince1970: 1_000)

        node.online = true
        dog.check(now: start)
        XCTAssertNil(dog.nextLookDelay(now: start), "online: no look until our node's status changes")

        node.online = false
        node.reachable = false
        dog.check(now: start)
        XCTAssertNil(dog.nextLookDelay(now: start), "no network: no look until it comes back")
    }

    func testOfflineWithANetworkTheWatchdogLooksWhenItsClockIsDue() {
        let node = Node()
        let dog = watchdog(node)
        let start = Date(timeIntervalSince1970: 1_000)

        XCTAssertEqual(dog.nextLookDelay(now: start), OfflineReconnectWatchdog.offlineLook, "no clock yet")
        dog.check(now: start)
        XCTAssertEqual(dog.nextLookDelay(now: start), 15)
        XCTAssertEqual(dog.nextLookDelay(now: start.addingTimeInterval(14)) ?? 0, 1, accuracy: 0.0001)

        node.pending = true
        XCTAssertFalse(dog.check(now: start.addingTimeInterval(15)))
        XCTAssertEqual(dog.nextLookDelay(now: start.addingTimeInterval(15)), OfflineReconnectWatchdog.tick,
                       "due, with a reconnect pending: again in a second")
        node.pending = false
        XCTAssertTrue(dog.check(now: start.addingTimeInterval(16)))
        XCTAssertEqual(dog.nextLookDelay(now: start.addingTimeInterval(16)), 15, "the clock started again")
    }

    func testTheWatchdogNeverGoesMoreThanFifteenSecondsWithoutALookWhileOffline() {
        XCTAssertEqual(OfflineReconnectWatchdog.offlineLook, 15)
        XCTAssertLessThan(OfflineReconnectWatchdog.offlineLook, RestrictedNetworkMode.unwatchedTime,
                          "the restricted-network mode takes looks further apart for a suspension")
        let node = Node()
        let longer = OfflineReconnectWatchdog(isOnline: { node.online }, isReachable: { node.reachable },
                                              isReconnectPending: { false }, requestReconnect: {},
                                              nextInterval: { 19.5 })
        let start = Date(timeIntervalSince1970: 1_000)
        longer.check(now: start)
        XCTAssertEqual(longer.nextLookDelay(now: start), 15)
    }

    /// KHANDAQ (task 10, power P9): a hands-free recording pauses at 15 minutes of sound; the paused stretches do not
    /// count.
    func testAHandsFreeRecordingReachesItsCapAfterFifteenMinutesOfSound() {
        let start = Date(timeIntervalSince1970: 1_000)
        var clock = VoiceRecordingClock()
        XCTAssertFalse(clock.reachedHandsFreeCap(at: start), "not started")
        clock.start(at: start)
        clock.pause(at: start.addingTimeInterval(600))
        clock.resume(at: start.addingTimeInterval(1_800))
        XCTAssertFalse(clock.reachedHandsFreeCap(at: start.addingTimeInterval(2_099)), "14:59 of sound")
        XCTAssertTrue(clock.reachedHandsFreeCap(at: start.addingTimeInterval(2_100)), "15:00 of sound")
        XCTAssertEqual(VoiceRecordingClock.handsFreeCap, 900)
    }
}
