// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 10, power P5): the pace of tox_iterate. In front it is toxcore's own (tox_iteration_interval). In the
 background with no call and no file transfer it is the idle one, 200 ms, until the core reports any event: from then
 on toxcore's own again, until the pace is set anew at the next wake.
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

    /// While UDP is on, no pace of the loop may sleep longer than 250 ms: the gap and the timer's leeway, a fifth of it.
    func testTheIdleGapWithTheLeewayOfTheTimerStaysWithin250Ms() {
        XCTAssertLessThanOrEqual(kOCTToxIdleIterationIntervalMs + kOCTToxIdleIterationIntervalMs / 5, 250)
    }

    func testAnEventOfTheCoreBringsToxcoresPaceBackAtOnce() {
        XCTAssertEqual(OCTToxIterationIntervalMs(50, true, true), 50)
        XCTAssertEqual(OCTToxIterationIntervalMs(1, true, true), 1)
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

    /// A real OCTTox: idle once allowed, at toxcore's pace after an event of the core, idle again when the next wake
    /// sets the pace anew, and at toxcore's pace again in front.
    func testOCTToxGoesIdleUntilAnEventAndForgetsTheEventAtTheNextWake() throws {
        let options = OCTToxOptions()
        options.udpEnabled = false
        options.ipv6Enabled = false
        options.localDiscoveryEnabled = false
        let tox = try OCTTox(options: options, savedData: nil)

        let core = tox.iterationIntervalMs()
        XCTAssertLessThan(core, kOCTToxIdleIterationIntervalMs)
        XCTAssertFalse(tox.idleIterationAllowed, "toxcore's pace until the app says otherwise")

        tox.idleIterationAllowed = true
        XCTAssertEqual(tox.iterationIntervalMs(), kOCTToxIdleIterationIntervalMs)

        tox.perform(NSSelectorFromString("noteCoreEvent"))
        XCTAssertEqual(tox.iterationIntervalMs(), core, "an event of the core")

        tox.idleIterationAllowed = true
        XCTAssertEqual(tox.iterationIntervalMs(), kOCTToxIdleIterationIntervalMs, "the next wake")

        tox.idleIterationAllowed = false
        XCTAssertEqual(tox.iterationIntervalMs(), core, "in front")
    }
}

/// Stands in for OCTTox: the pace alone.
private final class IdlePaceTox: NSObject {
    @objc var idleIterationAllowed = true
}

/// Stands in for OCTManager: no database, so no call to end.
private final class IdlePaceDataSource: NSObject {
    let tox = IdlePaceTox()

    @objc func managerGetTox() -> AnyObject {
        return tox
    }

    @objc func managerGetRealmManager() -> AnyObject? {
        return nil
    }
}
