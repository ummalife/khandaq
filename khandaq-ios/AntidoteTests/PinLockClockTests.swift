// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Darwin
import XCTest
@testable import Antidote

/**
 KHANDAQ (security, 05.12.2026): the auto-lock interval of the PIN, counted by the clocks it is given
 (PinLockMoment). It was measured with CACurrentMediaTime, which stops while the phone sleeps: a phone whose screen
 was off for an hour counted the minutes it was awake, and with an interval of 5 minutes it opened without the PIN. The
 lock comes once the clock that counts the sleep or the wall clock says the interval passed.
 */
final class PinLockClockTests: XCTestCase {
    /// When the app left the screen.
    private let left = PinLockMoment(continuous: 1_000, wall: 1_800_000_000)

    /// An hour with the screen off and an interval of 5 minutes: a clock that stopped while the phone slept counted a
    /// minute, as CACurrentMediaTime did; the wall clock counted the hour, and the app locks.
    func testAnHourAsleepLocksThoughAClockThatStoppedCountedAMinute() {
        let back = PinLockMoment(continuous: left.continuous + 60, wall: left.wall + 3_600)
        XCTAssertTrue(PinLockMoment.hasIntervalPassed(.Minute5, since: left, now: back),
                      "an hour asleep opened without the PIN")
    }

    /// The clock that counts the sleep says the hour though the wall clock was set back meanwhile: the app locks. A
    /// wall clock set back with a few seconds gone opens nothing early, and locks nothing either.
    func testAWallClockSetBackDoesNotOpenTheAppEarly() {
        let hourLater = PinLockMoment(continuous: left.continuous + 3_600, wall: left.wall - 7_200)
        XCTAssertTrue(PinLockMoment.hasIntervalPassed(.Minute5, since: left, now: hourLater),
                      "a wall clock set back opened the app before its interval")
        let secondsLater = PinLockMoment(continuous: left.continuous + 10, wall: left.wall - 7_200)
        XCTAssertFalse(PinLockMoment.hasIntervalPassed(.Minute5, since: left, now: secondsLater))
    }

    /// Each interval as before: not at its end, a second past it by either clock; "immediately" always.
    func testEachIntervalIsCountedAsBefore() {
        // KHANDAQ (task 18, I4): the list of every client; 30 seconds and 2 minutes are read as the next shorter one.
        let intervals: [(ProfileSettings.LockTimeout, TimeInterval)] = [(.Minute1, 60), (.Minute5, 300),
                                                                         (.Minute15, 900), (.Minute30, 1_800),
                                                                         (.Hour1, 3_600)]
        for (timeout, seconds) in intervals {
            let atItsEnd = PinLockMoment(continuous: left.continuous + seconds, wall: left.wall + seconds)
            XCTAssertFalse(PinLockMoment.hasIntervalPassed(timeout, since: left, now: atItsEnd), "\(seconds) s")
            let pastByTheSleep = PinLockMoment(continuous: left.continuous + seconds + 1, wall: left.wall)
            XCTAssertTrue(PinLockMoment.hasIntervalPassed(timeout, since: left, now: pastByTheSleep), "\(seconds) s")
            let pastByTheWall = PinLockMoment(continuous: left.continuous, wall: left.wall + seconds + 1)
            XCTAssertTrue(PinLockMoment.hasIntervalPassed(timeout, since: left, now: pastByTheWall), "\(seconds) s")
        }
        XCTAssertTrue(PinLockMoment.hasIntervalPassed(.Immediately, since: left, now: left))
        XCTAssertTrue(PinLockMoment.hasIntervalPassed(.Hour1, since: .longAgo, now: left),
                      "a lock at the start of the app waited for its interval")
    }

    /// The lock asks the clock it is given, with the profile's interval.
    func testTheLockReadsItsClock() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("pin-lock-clock-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        addTeardownBlock {
            try? FileManager.default.removeItem(at: directory)
        }
        let realmManagerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        let realmManager = try XCTUnwrap(unsafeBitCast(realmManagerClass, to: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        let settings = ProfileSettings()
        settings.lockTimeout = .Minute5
        objects.saveProfileSettings(settings)

        let lock = PinAuthorizationCoordinator(submanagerObjects: objects, lockOnStartup: false)
        var now = left
        lock.clock = { now }
        now = PinLockMoment(continuous: left.continuous + 60, wall: left.wall + 3_600)
        XCTAssertTrue(lock.isPinDateExpired(left), "an hour by the wall clock did not lock")
        now = PinLockMoment(continuous: left.continuous + 3_600, wall: left.wall + 60)
        XCTAssertTrue(lock.isPinDateExpired(left), "an hour by the clock that counts the sleep did not lock")
        now = PinLockMoment(continuous: left.continuous + 60, wall: left.wall + 60)
        XCTAssertFalse(lock.isPinDateExpired(left), "a minute locked an interval of 5")
    }

    /// The clock that counts the sleep is Darwin's continuous one: never behind the uptime, which stops while the phone
    /// sleeps, and in seconds, going as CLOCK_MONOTONIC goes (which counts the sleep on Darwin; CLOCK_UPTIME_RAW does
    /// not). The two start from points of their own, so their steps are compared.
    func testTheClockThatCountsTheSleepIsTheContinuousOne() {
        let uptime = ProcessInfo.processInfo.systemUptime
        let continuousBefore = PinLockMoment.continuousSeconds()
        let monotonicBefore = Double(clock_gettime_nsec_np(CLOCK_MONOTONIC)) / 1_000_000_000
        XCTAssertGreaterThanOrEqual(continuousBefore + 0.5, uptime)
        Thread.sleep(forTimeInterval: 0.3)
        let continuousStep = PinLockMoment.continuousSeconds() - continuousBefore
        let monotonicStep = Double(clock_gettime_nsec_np(CLOCK_MONOTONIC)) / 1_000_000_000 - monotonicBefore
        XCTAssertEqual(continuousStep, monotonicStep, accuracy: 0.05)
        XCTAssertGreaterThanOrEqual(continuousStep, 0.29)
    }
}
