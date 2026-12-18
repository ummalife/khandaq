// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import XCTest
@testable import Antidote

/// KHANDAQ (18.12.2026): watches what this process reads from and writes to the system's general pasteboard through
/// the whole run of AntidoteTests (started by AntidoteTestsPrincipal). The methods that read or write what a
/// pasteboard holds (string, items, setString:, setItems:options:, ...; not hasStrings and the like, which read
/// nothing) pass through it unchanged; a call on the general pasteboard is noted with what called it. A call from the
/// app's or the tests' code is the test's: named in the run's log and kept for the check of AppPasteboardTests. A call
/// from the system's code (UIKit as a field takes the keyboard) is the system's: named in the log apart, with the first
/// frame of ours under it. The change count of the general pasteboard told neither apart: it moved by 4 each time a
/// field or a text view took the keyboard, with no call of ours (window c02e, 18.12.2026).
final class GeneralPasteboardGuard: NSObject, XCTestObservation {
    static let shared = GeneralPasteboardGuard()

    /// The pasteboard watched: the general one; AppPasteboardTests watches one of its own for a moment.
    var watchedName: UIPasteboard.Name {
        get {
            lock.lock()
            defer {
                lock.unlock()
            }
            return watched
        }
        set {
            lock.lock()
            watched = newValue
            lock.unlock()
        }
    }

    private let lock = NSLock()
    private var watched = UIPasteboard.Name.general
    /// The mark of a touch of a pasteboard other than the general one.
    fileprivate static let otherMark = "[watched]"

    private var started = false
    private var running: String?
    /// The frames of the watch itself at the top of a stack, measured once (calibrate).
    private var ownFrames = 0
    private var calibrating = false
    private var calibrationStack: [String] = []
    private var testsTouches: [String] = []
    private var systemTouches: [String] = []
    /// The tests whose own code read or wrote the watched pasteboard.
    private(set) var touchedBy: [String] = []

    func start() {
        guard !started else {
            return
        }
        started = true
        install()
        calibrate()
        XCTestObservationCenter.shared.addTestObserver(self)
    }

    func testCaseWillStart(_ testCase: XCTestCase) {
        lock.lock()
        running = testCase.name
        testsTouches = []
        systemTouches = []
        lock.unlock()
    }

    func testCaseDidFinish(_ testCase: XCTestCase) {
        lock.lock()
        let ours = testsTouches.filter { !$0.hasPrefix(GeneralPasteboardGuard.otherMark) }
        let system = systemTouches.filter { !$0.hasPrefix(GeneralPasteboardGuard.otherMark) }
        running = nil
        lock.unlock()
        if !ours.isEmpty {
            touchedBy.append(testCase.name)
            print("KHANDAQ: \(testCase.name) touched the general pasteboard: "
                + ours.prefix(5).joined(separator: " | "))
        }
        if !system.isEmpty {
            print("KHANDAQ: the system touched the general pasteboard while \(testCase.name) ran (not the test's): "
                + system.prefix(5).joined(separator: " | "))
        }
    }

    /// The touches the guard noted since the last start of a test, as AppPasteboardTests reads them.
    func touchesSoFar() -> (ours: [String], system: [String]) {
        lock.lock()
        defer {
            lock.unlock()
        }
        return (testsTouches, systemTouches)
    }

    // MARK: - The watch

    fileprivate func note(_ access: String, on pasteboard: AnyObject) {
        lock.lock()
        let measuring = calibrating
        let name = watched
        lock.unlock()
        // Only the pasteboard watched costs a stack; the others pass at once.
        guard measuring || (pasteboard as? UIPasteboard)?.name == name else {
            return
        }
        let stack = Thread.callStackSymbols
        lock.lock()
        defer {
            lock.unlock()
        }
        if measuring {
            calibrationStack = stack
            return
        }
        let callers = Array(stack.dropFirst(ownFrames))
        let caller = callers.first.map(GeneralPasteboardGuard.frameWords) ?? "?"
        // A pasteboard other than the general one is watched only by AppPasteboardTests' check of the guard.
        let label = name == .general ? access : "\(GeneralPasteboardGuard.otherMark) \(access)"
        if let first = callers.first, GeneralPasteboardGuard.isOurs(first) {
            testsTouches.append("\(label) from \(caller)")
        }
        else {
            let under = callers.first(where: GeneralPasteboardGuard.isOurs).map(GeneralPasteboardGuard.frameWords)
            systemTouches.append("\(label) from \(caller)" + (under.map { ", under \($0)" } ?? ""))
        }
    }

    /// A frame of the app (the Khandaq image) or of the tests (AntidoteTests).
    private static func isOurs(_ frame: String) -> Bool {
        let image = frame.split(separator: " ", omittingEmptySubsequences: true).dropFirst().first ?? ""
        return image == "Khandaq" || image == "AntidoteTests"
    }

    private static func frameWords(_ frame: String) -> String {
        return frame.split(separator: " ", omittingEmptySubsequences: true).dropFirst().prefix(4)
            .joined(separator: " ")
    }

    /// How many frames of the watch stand above its caller: a read of a pasteboard of the guard's own, from a function
    /// whose name is known.
    private func calibrate() {
        guard let probe = UIPasteboard(name: UIPasteboard.Name("khandaq.tests.guard.\(UUID().uuidString)"),
                                       create: true) else {
            return
        }
        lock.lock()
        calibrating = true
        lock.unlock()
        GeneralPasteboardGuard.calibrationCaller(probe)
        lock.lock()
        calibrating = false
        ownFrames = calibrationStack.firstIndex { $0.contains("calibrationCaller") } ?? 2
        lock.unlock()
        UIPasteboard.remove(withName: probe.name)
    }

    @inline(never)
    private static func calibrationCaller(_ pasteboard: UIPasteboard) {
        _ = pasteboard.string
    }

    private func install() {
        let pasteboardClass: AnyClass = object_getClass(UIPasteboard.general) ?? UIPasteboard.self
        typealias Getter = @convention(c) (AnyObject, Selector) -> AnyObject?
        typealias GetterOne = @convention(c) (AnyObject, Selector, AnyObject?) -> AnyObject?
        typealias SetterOne = @convention(c) (AnyObject, Selector, AnyObject?) -> Void
        typealias SetterTwo = @convention(c) (AnyObject, Selector, AnyObject?, AnyObject?) -> Void
        typealias SetterFlag = @convention(c) (AnyObject, Selector, AnyObject?, Bool, AnyObject?) -> Void
        for name in ["string", "strings", "URL", "URLs", "image", "images", "color", "colors", "items",
                     "itemProviders"] {
            let selector = NSSelectorFromString(name)
            guard let method = class_getInstanceMethod(pasteboardClass, selector) else {
                continue
            }
            let original = unsafeBitCast(method_getImplementation(method), to: Getter.self)
            let block: @convention(block) (AnyObject) -> AnyObject? = { pasteboard in
                GeneralPasteboardGuard.shared.note("read \(name)", on: pasteboard)
                return original(pasteboard, selector)
            }
            method_setImplementation(method, imp_implementationWithBlock(block))
        }
        for name in ["dataForPasteboardType:", "valueForPasteboardType:"] {
            let selector = NSSelectorFromString(name)
            guard let method = class_getInstanceMethod(pasteboardClass, selector) else {
                continue
            }
            let original = unsafeBitCast(method_getImplementation(method), to: GetterOne.self)
            let block: @convention(block) (AnyObject, AnyObject?) -> AnyObject? = { pasteboard, type in
                GeneralPasteboardGuard.shared.note("read \(name)", on: pasteboard)
                return original(pasteboard, selector, type)
            }
            method_setImplementation(method, imp_implementationWithBlock(block))
        }
        for name in ["setString:", "setStrings:", "setURL:", "setURLs:", "setImage:", "setImages:", "setColor:",
                     "setColors:", "setItems:", "addItems:", "setItemProviders:", "setObjects:"] {
            let selector = NSSelectorFromString(name)
            guard let method = class_getInstanceMethod(pasteboardClass, selector) else {
                continue
            }
            let original = unsafeBitCast(method_getImplementation(method), to: SetterOne.self)
            let block: @convention(block) (AnyObject, AnyObject?) -> Void = { pasteboard, value in
                GeneralPasteboardGuard.shared.note("write \(name)", on: pasteboard)
                original(pasteboard, selector, value)
            }
            method_setImplementation(method, imp_implementationWithBlock(block))
        }
        for name in ["setItems:options:", "setData:forPasteboardType:", "setValue:forPasteboardType:"] {
            let selector = NSSelectorFromString(name)
            guard let method = class_getInstanceMethod(pasteboardClass, selector) else {
                continue
            }
            let original = unsafeBitCast(method_getImplementation(method), to: SetterTwo.self)
            let block: @convention(block) (AnyObject, AnyObject?, AnyObject?) -> Void = { pasteboard, first, second in
                GeneralPasteboardGuard.shared.note("write \(name)", on: pasteboard)
                original(pasteboard, selector, first, second)
            }
            method_setImplementation(method, imp_implementationWithBlock(block))
        }
        for name in ["setItemProviders:localOnly:expirationDate:", "setObjects:localOnly:expirationDate:"] {
            let selector = NSSelectorFromString(name)
            guard let method = class_getInstanceMethod(pasteboardClass, selector) else {
                continue
            }
            let original = unsafeBitCast(method_getImplementation(method), to: SetterFlag.self)
            let block: @convention(block) (AnyObject, AnyObject?, Bool, AnyObject?) -> Void = {
                pasteboard, value, localOnly, expiry in
                GeneralPasteboardGuard.shared.note("write \(name)", on: pasteboard)
                original(pasteboard, selector, value, localOnly, expiry)
            }
            method_setImplementation(method, imp_implementationWithBlock(block))
        }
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

    /// The guard sees a read and a write of the code of a test: watched on a pasteboard of this test's own, for a
    /// moment, as it watches the general one.
    func testTheGuardSeesAReadAndAWriteOfATest() throws {
        let guardian = GeneralPasteboardGuard.shared
        let own = try XCTUnwrap(UIPasteboard(name: UIPasteboard.Name("khandaq.tests.guard-check.\(UUID().uuidString)"),
                                             create: true))
        let watched = guardian.watchedName
        guardian.watchedName = own.name
        defer {
            guardian.watchedName = watched
            UIPasteboard.remove(withName: own.name)
        }
        let before = guardian.touchesSoFar().ours.count
        own.string = "KHANDAQ-GUARD"
        _ = own.string
        let ours = guardian.touchesSoFar().ours.dropFirst(before)
        XCTAssertTrue(ours.contains { $0.contains("write setString:") }, "the guard saw no write: \(Array(ours))")
        XCTAssertTrue(ours.contains { $0.contains("read string") }, "the guard saw no read: \(Array(ours))")
        XCTAssertTrue(ours.allSatisfy { $0.contains("AntidoteTests") }, "not the test's own frame: \(Array(ours))")
    }

    /// Copy of the app, as a contact's ID copies, lands on the app's pasteboard; the general one is neither read nor
    /// written.
    func testACopyOfTheAppLeavesTheGeneralPasteboardAlone() {
        let held = AppPasteboard.current.items
        defer {
            AppPasteboard.current.items = held
        }
        let before = GeneralPasteboardGuard.shared.touchesSoFar().ours.count
        let label = CopyLabel()
        label.copyText = "KHANDAQ-TEST-COPY"
        label.copy(nil)
        XCTAssertEqual(AppPasteboard.current.string, "KHANDAQ-TEST-COPY")
        XCTAssertEqual(GeneralPasteboardGuard.shared.touchesSoFar().ours.count, before,
                       "a copy of the app touched the general pasteboard")
    }

    /// The tests that ran in this process before this one neither read nor wrote the general pasteboard.
    func testNoTestBeforeThisOneTouchedTheGeneralPasteboard() {
        XCTAssertEqual(GeneralPasteboardGuard.shared.touchedBy, [])
    }
}
