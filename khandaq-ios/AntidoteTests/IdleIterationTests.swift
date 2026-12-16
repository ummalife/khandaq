// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 10, power P5): the pace of tox_iterate. In front it is toxcore's own (tox_iteration_interval). In the
 background with no call and no file transfer it is the idle one, 200 ms, but toxcore's own for 30 s after any event
 the core reports (PWR-01, 16.12.2026; until the next wake before).
 */
final class IdleIterationTests: XCTestCase {
    func testInFrontTheCorePaceStands() {
        XCTAssertEqual(OCTToxIterationIntervalMs(50, false, false), 50)
        XCTAssertEqual(OCTToxIterationIntervalMs(1, false, false), 1, "a file transfer asks toxcore for 1 ms")
        XCTAssertEqual(OCTToxIterationIntervalMs(50, false, true), 50)
    }

    func testIdleInTheBackgroundTheCoreRunsEvery200Ms() {
        XCTAssertEqual(kOCTToxIdleIterationIntervalMs, 200)
        XCTAssertEqual(OCTToxIterationIntervalMs(50, true, false), 200)
        XCTAssertEqual(OCTToxIterationIntervalMs(0, true, false), 200)
    }

    /// The idle gap and the leeway the timer gives it stay below 250 ms (PWR-01, 16.12.2026): the receipt of a text
    /// read at the idle pace goes at once only then, and the onion paths through us stay short.
    func testTheIdleGapWithTheLeewayOfTheTimerStaysBelow250Ms() {
        let idleNs = UInt64(kOCTToxIdleIterationIntervalMs) * NSEC_PER_MSEC
        let gapNs = idleNs + OCTToxTimerLeewayNs(idleNs)
        XCTAssertLessThan(gapNs, 250 * NSEC_PER_MSEC,
                          "The idle gap with the timer's leeway must stay below 250 ms. toxcore acknowledges a "
                          + "packet at once only when it counts more than CRYPTO_PACKET_MIN_RATE (4 packets a second) "
                          + "over the time between two runs of tox_iterate, and one packet in 250 ms is 4.0, so the "
                          + "sender's receipt would wait up to a second; and each Khandaq node on an onion path adds "
                          + "its gap to a trip toxcore gives 4 s (ONION_PATH_FIRST_TIMEOUT). It is "
                          + "\(gapNs / NSEC_PER_MSEC) ms.")
    }

    func testTheTimerGivesTheSystemAFifthOfTheGap() {
        XCTAssertEqual(OCTToxTimerLeewayNs(200 * NSEC_PER_MSEC), 40 * NSEC_PER_MSEC)
        XCTAssertEqual(OCTToxTimerLeewayNs(50 * NSEC_PER_MSEC), 10 * NSEC_PER_MSEC)
    }

    func testAnEventOfTheCoreBringsToxcoresPaceBackAtOnce() {
        XCTAssertEqual(OCTToxIterationIntervalMs(50, true, true), 50)
        XCTAssertEqual(OCTToxIterationIntervalMs(1, true, true), 1)
    }

    /// An event of the core holds toxcore's pace 30 s, as on Android (PWR-01, 16.12.2026); 0 is no event yet.
    func testAnEventOfTheCoreHoldsToxcoresPaceThirtySeconds() {
        XCTAssertEqual(kOCTToxEventHoldMs, 30_000)
        let at: UInt64 = 1_000 * NSEC_PER_SEC
        XCTAssertFalse(OCTToxEventHolds(0, at), "no event yet")
        XCTAssertTrue(OCTToxEventHolds(at, at))
        XCTAssertTrue(OCTToxEventHolds(at, at + 30 * NSEC_PER_SEC - 1))
        XCTAssertFalse(OCTToxEventHolds(at, at + 30 * NSEC_PER_SEC))
        XCTAssertTrue(OCTToxEventHolds(at, at - 1), "a clock that went back holds")
    }

    func testALongerIntervalOfToxcoreStands() {
        XCTAssertEqual(OCTToxIterationIntervalMs(250, true, false), 250)
    }

    func testOnlyTheBackgroundWithNoCallAndNoFileTransferIsIdle() {
        XCTAssertTrue(IdleIterationPolicy.allowed(inBackground: true, callActive: false, fileTransferActive: false))
        XCTAssertFalse(IdleIterationPolicy.allowed(inBackground: false, callActive: false, fileTransferActive: false),
                       "in front")
        XCTAssertFalse(IdleIterationPolicy.allowed(inBackground: true, callActive: true, fileTransferActive: false),
                       "a call, ringing included")
        XCTAssertFalse(IdleIterationPolicy.allowed(inBackground: true, callActive: false, fileTransferActive: true),
                       "a file transfer, either way")
    }

    func testAnInactiveAppIsOnScreen() {
        XCTAssertFalse(IdleIterationPolicy.inBackground(.active))
        XCTAssertFalse(IdleIterationPolicy.inBackground(.inactive), "the notification list over the app")
        XCTAssertTrue(IdleIterationPolicy.inBackground(.background))
    }

    /// The signalling of a call (MSI) is no event of OCTTox, so the call itself takes toxcore's pace.
    func testACallThatBeginsInTheBackgroundTakesToxcoresPace() throws {
        let callsClass = try XCTUnwrap(NSClassFromString("OCTSubmanagerCallsImpl") as? NSObject.Type)
        let dataSource = IdlePaceDataSource()
        let calls = callsClass.init()
        calls.setValue(dataSource, forKey: "dataSource")
        XCTAssertTrue(dataSource.tox.idleIterationAllowed)

        calls.perform(NSSelectorFromString("startToxAVIterationIfNeeded"))

        XCTAssertFalse(dataSource.tox.idleIterationAllowed, "the call stayed at the idle pace")
    }

    /// A real OCTTox: idle once allowed, at toxcore's pace for 30 s after an event of the core whatever the app sets
    /// meanwhile, idle again once the event is older, and at toxcore's pace in front (PWR-01, 16.12.2026).
    func testOCTToxHoldsToxcoresPaceThirtySecondsAfterAnEventOfTheCore() throws {
        let tox = try Self.offlineTox()
        XCTAssertTrue(tox.responds(to: NSSelectorFromString("noteCoreEventAtNs:")))

        let core = tox.iterationIntervalMs()
        XCTAssertLessThan(core, kOCTToxIdleIterationIntervalMs)
        XCTAssertFalse(tox.idleIterationAllowed, "toxcore's pace until the app says otherwise")

        tox.idleIterationAllowed = true
        XCTAssertEqual(tox.iterationIntervalMs(), kOCTToxIdleIterationIntervalMs)

        tox.perform(NSSelectorFromString("noteCoreEvent"))
        XCTAssertEqual(tox.iterationIntervalMs(), core, "an event of the core")

        tox.idleIterationAllowed = true
        XCTAssertEqual(tox.iterationIntervalMs(), core, "the next wake keeps the hold of an event just now")

        let now = clock_gettime_nsec_np(CLOCK_MONOTONIC)
        let hold = UInt64(kOCTToxEventHoldMs) * NSEC_PER_MSEC
        (tox as AnyObject).noteCoreEventAtNs?(now - hold + 2 * NSEC_PER_SEC)
        XCTAssertEqual(tox.iterationIntervalMs(), core, "an event 28 s old")
        (tox as AnyObject).noteCoreEventAtNs?(now - hold - NSEC_PER_MSEC)
        XCTAssertEqual(tox.iterationIntervalMs(), kOCTToxIdleIterationIntervalMs, "an event over 30 s old")

        tox.idleIterationAllowed = false
        XCTAssertEqual(tox.iterationIntervalMs(), core, "in front")
    }

    /// Leaving the idle pace sets the timer again at once: the next run comes after toxcore's gap, not after what is
    /// left of the idle one (PWR-01, 16.12.2026).
    func testLeavingTheIdlePaceSetsTheTimerAgainAtOnce() throws {
        let tox = try Self.offlineTox()
        let core = UInt64(tox.iterationIntervalMs()) * NSEC_PER_MSEC
        let idle = UInt64(kOCTToxIdleIterationIntervalMs) * NSEC_PER_MSEC
        let timerGap = { (tox.value(forKey: "previousIterate") as? NSNumber)?.uint64Value }
        tox.idleIterationAllowed = true
        tox.start()
        defer { tox.stop() }
        XCTAssertTrue(Self.waits(seconds: 2) { timerGap() == idle }, "the idle gap")

        tox.idleIterationAllowed = false
        // A run on the tox queue: what the change queued there before it has run.
        tox.iterateOnce()

        XCTAssertEqual(timerGap(), core, "the timer still waited out the idle gap")
    }

    /// An OCTTox with no network.
    private static func offlineTox() throws -> OCTTox {
        let options = OCTToxOptions()
        options.udpEnabled = false
        options.ipv6Enabled = false
        options.localDiscoveryEnabled = false
        return try OCTTox(options: options, savedData: nil)
    }

    /// KHANDAQ (task 10, power P4): toxav_iterate runs from the first call to the end of the last, and again with the
    /// next call. The timer of toxav kept the interval it last set, so a timer made again for the next call with the
    /// same interval was never set and never fired: the second call of a session had no sound and no picture.
    func testToxAVIteratesAgainWithTheNextCall() throws {
        let options = OCTToxOptions()
        options.udpEnabled = false
        options.ipv6Enabled = false
        options.localDiscoveryEnabled = false
        let tox = try OCTTox(options: options, savedData: nil)
        // toxav goes before the core it is made on: tox_kill aborts while a toxav is still on it, and Swift lets go of
        // two locals in no order it promises.
        try withExtendedLifetime(tox) {
            var toxAV: OCTToxAV? = try OCTToxAV(tox: tox)
            try Self.iteratesAgainWithTheNextCall(try XCTUnwrap(toxAV))
            toxAV = nil
        }
    }

    private static func iteratesAgainWithTheNextCall(_ toxAV: OCTToxAV) throws {
        let stats = OCTCallMediaStats.shared()
        // A report empties the counters; one dated far ahead holds the next back until the test is over.
        _ = stats.takeReport(at: Date.distantFuture.timeIntervalSinceReferenceDate, droppedFrames: nil)
        let iterations = { stats.valueOf(.toxAVIterations) }

        toxAV.start()
        let atFirstCall = iterations()
        XCTAssertTrue(Self.waits(seconds: 3) { iterations() > atFirstCall }, "the first call")

        toxAV.stop()
        let afterFirstCall = iterations()
        RunLoop.current.run(until: Date().addingTimeInterval(0.6))
        XCTAssertLessThanOrEqual(iterations(), afterFirstCall + 1, "no call, no toxav_iterate")

        toxAV.start()
        let atNextCall = iterations()
        XCTAssertTrue(Self.waits(seconds: 3) { iterations() > atNextCall }, "the next call")
        toxAV.stop()
    }

    /// KHANDAQ (task 10, power P4): toxav_iterate starts with the first call, an incoming one that rings included, goes
    /// on while any call is left, and stops once the last one is gone.
    func testToxAVIteratesFromTheFirstCallToTheEndOfTheLast() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("toxav-calls-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        defer { try? FileManager.default.removeItem(at: directory) }
        let realmManagerClass = try Self.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(
            databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let friendClass = try Self.appClass("OCTFriend", as: OCTFriend.Type.self)
        let amina = friendClass.init()
        amina.friendNumber = 3
        amina.nickname = "Amina"
        amina.publicKey = String(repeating: "A", count: 64)
        amina.capabilities2 = ""
        realmManager.add(amina)
        let bilal = friendClass.init()
        bilal.friendNumber = 4
        bilal.nickname = "Bilal"
        bilal.publicKey = String(repeating: "B", count: 64)
        bilal.capabilities2 = ""
        realmManager.add(bilal)

        let callsClass = try XCTUnwrap(NSClassFromString("OCTSubmanagerCallsImpl") as? NSObject.Type)
        let dataSource = IdlePaceDataSource(realmManager: realmManager)
        let calls = callsClass.init()
        calls.setValue(dataSource, forKey: "dataSource")
        let iterating = { calls.value(forKey: "toxAVIterating") as? Bool }
        XCTAssertEqual(iterating(), false, "no call yet")

        let ringing = try XCTUnwrap(calls.createCall(with: amina, status: .ringing))
        XCTAssertEqual(iterating(), true, "an incoming call that rings")
        let dialing = try XCTUnwrap(calls.createCall(with: bilal, status: .dialing))

        realmManager.delete(ringing)
        calls.stopToxAVIterationIfNoCalls()
        XCTAssertEqual(iterating(), true, "a call is left")

        realmManager.delete(dialing)
        calls.stopToxAVIterationIfNoCalls()
        XCTAssertEqual(iterating(), false, "the last call is gone")
    }

    /// A class of objcTox in the app, as the type the tests declare for it (a cast fails across the two images).
    private static func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    /// Whether `condition` holds within `seconds`, the main run loop turning meanwhile.
    private static func waits(seconds: TimeInterval, until condition: () -> Bool) -> Bool {
        let deadline = Date().addingTimeInterval(seconds)
        while Date() < deadline {
            if condition() {
                return true
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        return condition()
    }
}

/// The hook of OCTTox that dates an event of the core (OCTTox.m, private), for the hold's end.
@objc private protocol OCTToxEventHook {
    func noteCoreEventAtNs(_ atNs: UInt64)
}

/// Stands in for OCTTox: the pace alone.
private final class IdlePaceTox: NSObject {
    @objc var idleIterationAllowed = true
}

/// Stands in for OCTManager: the pace, and the database of the calls if any (none: no call to end).
private final class IdlePaceDataSource: NSObject {
    let tox = IdlePaceTox()
    private let realmManager: AnyObject?

    init(realmManager: AnyObject? = nil) {
        self.realmManager = realmManager
    }

    @objc func managerGetTox() -> AnyObject {
        return tox
    }

    @objc func managerGetRealmManager() -> AnyObject? {
        return realmManager
    }
}
