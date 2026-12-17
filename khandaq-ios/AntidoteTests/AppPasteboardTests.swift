// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import XCTest
@testable import Antidote

/// KHANDAQ (18.12.2026): watches the system's general pasteboard through the whole run of AntidoteTests (started by
/// AntidoteTestsPrincipal): its change count before and after each test, which asks the person nothing, unlike a read
/// of what it holds. A test that changed it is named in the run's log and kept for the check of AppPasteboardTests.
final class GeneralPasteboardGuard: NSObject, XCTestObservation {
    static let shared = GeneralPasteboardGuard()

    private var started = false
    private var countAtStart = 0
    private(set) var changedBy: [String] = []

    func start() {
        guard !started else {
            return
        }
        started = true
        XCTestObservationCenter.shared.addTestObserver(self)
    }

    func testCaseWillStart(_ testCase: XCTestCase) {
        countAtStart = UIPasteboard.general.changeCount
    }

    func testCaseDidFinish(_ testCase: XCTestCase) {
        guard UIPasteboard.general.changeCount != countAtStart else {
            return
        }
        changedBy.append(testCase.name)
        print("KHANDAQ: the general pasteboard changed while \(testCase.name) ran")
    }
}

/// KHANDAQ (18.12.2026): the app copies and pastes through AppPasteboard: the general pasteboard for a person, one of
/// the app's own under the tests. No test writes or reads the general pasteboard, which the simulator can share with
/// the Mac, and none meets the question to allow a paste, which held the main thread of a run nobody watched.
final class AppPasteboardTests: XCTestCase {
    func testTheTestsCopyAndPasteOnAPasteboardOfTheAppsOwn() {
        XCTAssertEqual(AppPasteboard.current.name, AppPasteboard.testsName,
                       "the test host copies to the general pasteboard")
        XCTAssertFalse(AppPasteboard.current === UIPasteboard.general)

        let general = UIPasteboard.general
        XCTAssertTrue(AppPasteboard.choose(arguments: [], environment: [:]) === general, "a person's start")
        for arguments in [[SessionAutoLogin.testHostArgument], ["UI_TESTING"], ["UI_TESTING_REAL"]] {
            XCTAssertEqual(AppPasteboard.choose(arguments: arguments, environment: [:]).name, AppPasteboard.testsName,
                           "\(arguments)")
        }
        XCTAssertEqual(AppPasteboard.choose(arguments: [], environment: ["XCTestConfigurationFilePath": "/t"]).name,
                       AppPasteboard.testsName, "the host XCTest starts")
    }

    /// Copy of the app, as a contact's ID copies, lands on the app's pasteboard; the general one does not change.
    func testACopyOfTheAppLeavesTheGeneralPasteboardAsItWas() {
        let count = UIPasteboard.general.changeCount
        let held = AppPasteboard.current.items
        defer {
            AppPasteboard.current.items = held
        }
        let label = CopyLabel()
        label.copyText = "KHANDAQ-TEST-COPY"
        label.copy(nil)
        XCTAssertEqual(AppPasteboard.current.string, "KHANDAQ-TEST-COPY")
        XCTAssertEqual(UIPasteboard.general.changeCount, count, "a copy of the app changed the general pasteboard")
    }

    /// The tests that ran in this process before this one left the general pasteboard as they found it.
    func testNoTestBeforeThisOneChangedTheGeneralPasteboard() {
        XCTAssertEqual(GeneralPasteboardGuard.shared.changedBy, [])
    }
}
