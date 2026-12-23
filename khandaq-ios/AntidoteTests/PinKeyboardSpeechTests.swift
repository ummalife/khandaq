// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (SEC-01; docs/DESIGN-spaces.md 7.4): the PIN screens with a hardware keyboard and a screen reader. Every digit
 LockVault reads, from the number row and the numeric keypad, and Delete type as the keypad does while the keys work; a
 lock's PIN screen takes them through the app, its window never made the key window. Each step takes the reader to its
 title once as it appears, then says what came meanwhile; a wait is said once and its end with the title. Nothing said
 depends on a second space, and nothing said holds a digit that was typed.

 Every vault, folder and lock is one of the test's own, with a software binding and clocks the test moves; what the
 screens tell a screen reader is heard through EnterPinController.post. Keys are sent as UIKit sends a key command: the
 command a responder offers, to the target its chain gives.
 */
final class PinKeyboardSpeechTests: XCTestCase {
    private final class MemoryCopy: LockCopyStore {
        var data: Data?
        func read() -> Data? { return data }
        func write(_ data: Data) { self.data = data }
        func delete() { data = nil }
    }

    private final class TestClock: LockSessionClock {
        var boot = "boot-1"
        var monotonic: Int64 = 1000
        var wall: Int64 = 1_800_000_000
    }

    private final class TestBinding: LockSessionBinding {
        var key: P256.KeyAgreement.PrivateKey?

        var binder: LockVaultBinder {
            return LockEnclaveBinding(agree: { [self] point in
                guard let key = key else {
                    return nil
                }
                return (try? key.sharedSecretFromKeyAgreement(with: point)).map { $0.withUnsafeBytes { Data($0) } }
            })
        }

        func ensureKey() -> Bool {
            if key == nil {
                key = P256.KeyAgreement.PrivateKey()
            }
            return true
        }

        func deleteKey() {
            key = nil
        }
    }

    /// The clock the lock counts its wait down by on the screen.
    private final class Uptime {
        var now: TimeInterval = 5000
    }

    /// A lock of the test's own, with the clocks it runs on.
    private struct LockUnderTest {
        let coordinator: PinAuthorizationCoordinator
        let clock: TestClock
        let uptime: Uptime
    }

    /// What a PIN screen gave its delegate.
    private final class Typed: EnterPinControllerDelegate {
        var pins = [String]()

        func enterPinController(_ controller: EnterPinController, successWithPin pin: String) {
            pins.append(pin)
        }

        func enterPinControllerFailure(_ controller: EnterPinController) {
        }

        func enterPinController(_ controller: EnterPinController, entered: String) {
            pins.append(entered)
        }
    }

    /// One thing a screen reader was told, as it would take it.
    private struct Heard: Equatable {
        let kind: String
        let words: String
    }

    /// What the PIN screens told a screen reader, in order.
    private final class Listener {
        private(set) var heard = [Heard]()
        /// The elements screen changes took the reader to.
        private(set) var screens = [AnyObject]()

        func hear(_ notification: UIAccessibilityNotifications, _ argument: Any?) {
            if notification == UIAccessibilityScreenChangedNotification {
                if let title = argument as? UILabel {
                    screens.append(title)
                    heard.append(Heard(kind: "screen", words: title.text ?? ""))
                } else if let words = argument as? String {
                    heard.append(Heard(kind: "screen as words", words: words))
                } else {
                    heard.append(Heard(kind: "screen", words: String(describing: argument)))
                }
            } else if notification == UIAccessibilityAnnouncementNotification {
                if let words = argument as? NSAttributedString {
                    let queued = words.isEqual(to: TheirVideosAskedFor.queued(words.string))
                    heard.append(Heard(kind: queued ? "queued" : "attributed", words: words.string))
                } else {
                    heard.append(Heard(kind: "words", words: (argument as? String) ?? String(describing: argument)))
                }
            } else {
                heard.append(Heard(kind: "notification \(notification)", words: String(describing: argument)))
            }
        }

        func clear() {
            heard = []
            screens = []
        }
    }

    private let mainPin = "246813"
    private let secondPin = "135792"
    /// A wrong PIN none of whose digits is in the words of the lock ("Too many tries. Try again in 0:30.").
    private let wrongPin = "787878"
    private var folder: URL!
    private var listener: Listener!
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var spacesBefore = LockSession.spacesOn
    private var targetBefore: Any?
    private var windows: [UIWindow] = []
    private var previousKey: UIWindow?
    private var held: [AnyObject] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("pin-keys-\(UUID().uuidString)",
                                                                                isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        spacesBefore = LockSession.spacesOn
        LockSession.spacesOn = true
        targetBefore = UserDefaults.standard.object(forKey: SpaceBiometrics.targetKey)
        let listener = Listener()
        self.listener = listener
        postBefore = EnterPinController.post
        EnterPinController.post = { notification, argument in
            listener.hear(notification, argument)
        }
        XCTAssertNil(PinAuthorizationCoordinator.askingPin, "a lock of another test still asks for its PIN")
    }

    override func tearDown() {
        for window in windows {
            window.rootViewController?.dismiss(animated: false)
            window.isHidden = true
            window.rootViewController = nil
        }
        windows = []
        previousKey?.makeKey()
        previousKey = nil
        if let post = postBefore {
            EnterPinController.post = post
        }
        LockSession.spacesOn = spacesBefore
        if let target = targetBefore {
            UserDefaults.standard.set(target, forKey: SpaceBiometrics.targetKey)
        } else {
            UserDefaults.standard.removeObject(forKey: SpaceBiometrics.targetKey)
        }
        held = []
        try? FileManager.default.removeItem(at: folder)
        super.tearDown()
    }

    // MARK: - The lock says the same with one space or two

    /// Five wrong tries typed on a keyboard and the wait after them say the same, in the same order, whether the vault
    /// holds one space or two (7.4, "never a space"; 8): the title as the lock appears, each refusal, the wait once
    /// with the fifth, the title when the wait ends. No words hold a digit of the PIN typed, in any kind of digits.
    func testTheLockSaysTheSameWithOneSpaceOrTwo() throws {
        let one = try heardAtTheLock("one", secondSpace: false)
        let two = try heardAtTheLock("two", secondSpace: true)
        XCTAssertEqual(one, two, "the lock said otherwise with a second space")

        let title = String(localized: "pin_enter_to_unlock")
        let wrong = PinAuthorizationCoordinator.wrongWords(password: false, remaining: -1)
        let expected = [Heard(kind: "screen", words: title)]
            + Array(repeating: Heard(kind: "words", words: wrong), count: 5)
            + [Heard(kind: "queued", words: PinAuthorizationCoordinator.waitWords(30)),
               Heard(kind: "queued", words: title)]
        XCTAssertEqual(one, expected)

        let typed = Set(wrongPin.unicodeScalars.compactMap { LockVault.digitOf($0) })
        for heard in one + two {
            let said = Set(heard.words.unicodeScalars.compactMap { LockVault.digitOf($0) })
            XCTAssertTrue(said.isDisjoint(with: typed), "a digit of the PIN typed was said (\(heard.kind))")
        }
    }

    /// What a lock said for five wrong tries typed on a keyboard, through the app as the keys reach it, and the wait
    /// after them, run to its end on the lock's clocks.
    private func heardAtTheLock(_ name: String, secondSpace: Bool) throws -> [Heard] {
        let lock = try makeLock(name, secondSpace: secondSpace)
        defer {
            lock.coordinator.window.isHidden = true
            lock.coordinator.window.rootViewController = nil
        }
        listener.clear()
        lock.coordinator.lockNow()
        let controller = try XCTUnwrap(lock.coordinator.window.rootViewController as? EnterPinController, "no lock")
        waitUntil("the lock appeared") { !self.listener.heard.isEmpty }
        XCTAssertTrue(PinAuthorizationCoordinator.askingPin === controller)

        // "Too many tries. Try again in" of the wait, whatever its time.
        let waitHead = try XCTUnwrap(String(localized: "air_lock_wait", "\u{1}").components(separatedBy: "\u{1}").first)
        for attempt in 1...5 {
            try type(wrongPin, from: AppDelegate.shared)
            if attempt < 5 {
                waitUntil("wrong try \(attempt) answered") { controller.inputEnabled }
            } else {
                waitUntil("the wait") { (controller.descriptionText ?? "").hasPrefix(waitHead) }
            }
        }
        lock.clock.monotonic += 31
        lock.uptime.now += 31
        waitUntil("the wait over") { controller.inputEnabled && (controller.descriptionText ?? "").isEmpty }
        return listener.heard
    }

    // MARK: - Each step says its title once

    /// Set a PIN in the settings, through the sheet's own stack (KhandaqNavigationController): each step takes the
    /// reader to its title once as it appears, by the title's element and never by its words; a repetition that
    /// differs asks for the new PIN again under its own title, and says the mismatch after it.
    func testEachStepSaysItsTitleOnceAndTheMismatchAfterIt() throws {
        let root = folder.appendingPathComponent("settings", isDirectory: true)
        let objects = try self.objects(in: root)
        let session = sessionMaker(root, clock: TestClock())
        let screen = AirLockSettingsController(objects: objects, makeSession: { _ in session() })
        let navigation = KhandaqNavigationController(rootViewController: screen)
        let flow = AirLockSettingsFlow(theme: ThemeAppearance.resolvedTheme(), objects: objects,
                                       navigationController: navigation, makeSession: { _ in session() })
        held.append(flow)
        screen.delegate = flow
        try show(navigation)
        waitUntil("the Lock screen shown") { screen.viewIfLoaded?.window != nil }

        flow.airLockSettingsSetPin(screen)
        waitUntil("the sheet") {
            (navigation.presentedViewController as? UINavigationController)?.viewControllers.first is EnterPinController
        }
        let sheet = try XCTUnwrap(navigation.presentedViewController as? UINavigationController)
        XCTAssertTrue(sheet is KhandaqNavigationController)
        let first = try XCTUnwrap(sheet.viewControllers.first as? EnterPinController)
        waitUntil("the first step said its title") { self.listener.heard.count == 1 }
        XCTAssertTrue(first.isFirstResponder, "the keys of a keyboard do not come to the sheet's PIN")

        try type("258137", from: first)
        waitUntil("the repetition") {
            sheet.viewControllers.first !== first && self.listener.heard.count == 2
        }
        let repeated = try XCTUnwrap(sheet.viewControllers.first as? EnterPinController)
        XCTAssertTrue(repeated.isFirstResponder)

        try type("258731", from: repeated)
        waitUntil("the new PIN asked again") {
            sheet.viewControllers.first !== repeated && self.listener.heard.count == 4
        }
        let again = try XCTUnwrap(sheet.viewControllers.first as? EnterPinController)

        let format = LockVault.formatSix
        let mismatch = EnterPinController.mismatchWords(format: format)
        XCTAssertEqual(listener.heard, [
            Heard(kind: "screen", words: String(localized: "pin_set")),
            Heard(kind: "screen", words: EnterPinController.repeatTitle(format: format)),
            Heard(kind: "screen", words: String(localized: "pin_set")),
            Heard(kind: "queued", words: mismatch),
        ])
        // Each screen change took the reader to the title of the step that appeared.
        let titles = [first, repeated, again].map { title(of: $0) }
        XCTAssertEqual(listener.screens.count, titles.count)
        for (index, (element, title)) in zip(listener.screens, titles).enumerated() {
            XCTAssertTrue(element === title, "step \(index + 1): the reader was not taken to its title")
        }
        XCTAssertEqual(again.topText, String(localized: "pin_set"), "the mismatch took the title's place")
        XCTAssertEqual(again.descriptionText, mismatch)
    }

    // MARK: - The keys

    /// The keys a PIN screen takes: every digit LockVault reads (5.2), from the number row, with Shift and from the
    /// numeric keypad, and Delete; no others, each before the system's own use of the key and without a title (none
    /// shows in the list of shortcuts). They type as the keypad does, in every kind of digits, and nothing while the
    /// keys are off, under what the screen presents, or for a password.
    func testAHardwareKeyboardTypesThePinAsTheKeypadDoes() throws {
        var digits = Set<String>()
        for value in UInt32(0)...UInt32(0x10FFFF) {
            if let scalar = Unicode.Scalar(value), LockVault.digitOf(scalar) != nil {
                digits.insert(String(Character(scalar)))
            }
        }
        XCTAssertEqual(digits.count, 40, "the kinds of digits LockVault reads changed")

        let pin = EnterPinController(theme: ThemeAppearance.resolvedTheme(), state: .setPin,
                                     format: LockVault.formatSix)
        let typed = Typed()
        pin.delegate = typed
        pin.loadViewIfNeeded()
        let keys = try XCTUnwrap(pin.keyCommands, "a PIN takes no keys")
        let flags: [UIKeyModifierFlags] = [[], .shift, .numericPad]
        let digitKeys = keys.filter { key in key.input.map { digits.contains($0) } ?? false }
        XCTAssertEqual(Set(digitKeys.map { "\($0.input ?? "") \($0.modifierFlags.rawValue)" }),
                       Set(digits.flatMap { digit in flags.map { "\(digit) \($0.rawValue)" } }))
        XCTAssertEqual(digitKeys.count, digits.count * flags.count, "a key twice")
        let deleteKeys = keys.filter { key in [UIKeyCommand.inputDelete, "\u{8}"].contains(key.input ?? "") }
        XCTAssertTrue(deleteKeys.contains { $0.input == UIKeyCommand.inputDelete && $0.modifierFlags == [] },
                      "no Delete")
        XCTAssertEqual(keys.count, digitKeys.count + deleteKeys.count, "a key that is neither a digit nor Delete")
        for key in keys {
            XCTAssertTrue(key.wantsPriorityOverSystemBehavior, "a key the system's own use of it takes first")
            XCTAssertFalse(key.allowsAutomaticLocalization, "a key the system may move to another")
            XCTAssertEqual(key.title, "", "a key in the list of shortcuts")
            XCTAssertNil(key.discoverabilityTitle, "a key in the list of shortcuts")
        }
        XCTAssertEqual(Set(digitKeys.compactMap { $0.action }).count, 1)
        XCTAssertEqual(Set(deleteKeys.compactMap { $0.action }).count, 1)
        let digitAction = try XCTUnwrap(digitKeys.first?.action)

        // Every kind of digits, from the number row, with Shift and from the keypad, types the ASCII PIN.
        for zero in [0x30, 0x0660, 0x06F0, 0xFF10] as [UInt32] {
            for flag in flags {
                pin.resetEnteredPin()
                for digit in "258137".unicodeScalars {
                    let scalar = try XCTUnwrap(Unicode.Scalar(zero + digit.value - 0x30))
                    try press(String(Character(scalar)), flags: flag, from: pin)
                }
            }
        }
        XCTAssertEqual(typed.pins, Array(repeating: "258137", count: 12))

        // Delete takes the last digit back.
        typed.pins = []
        pin.resetEnteredPin()
        try type("259", from: pin)
        try press(UIKeyCommand.inputDelete, from: pin)
        try type("8137", from: pin)
        XCTAssertEqual(typed.pins, ["258137"])

        // With the keys off neither a digit nor Delete does anything.
        typed.pins = []
        pin.resetEnteredPin()
        try type("25813", from: pin)
        pin.inputEnabled = false
        try press(UIKeyCommand.inputDelete, from: pin)
        try type("9", from: pin)
        pin.inputEnabled = true
        try type("7", from: pin)
        XCTAssertEqual(typed.pins, ["258137"], "the keys typed or deleted while they were off")

        // A password is typed in its field.
        let password = EnterPinController(theme: ThemeAppearance.resolvedTheme(), state: .setPin,
                                          format: LockVault.formatPassword)
        XCTAssertNil(password.keyCommands)
        XCTAssertFalse(password.canBecomeFirstResponder)

        // In the key window the screen takes the keys as it appears; under what it presents it takes none.
        let shown = EnterPinController(theme: ThemeAppearance.resolvedTheme(), state: .setPin,
                                       format: LockVault.formatFour)
        let navigation = PortraitNavigationController(rootViewController: shown)
        navigation.isNavigationBarHidden = true
        listener.clear()
        try show(navigation)
        waitUntil("the step appeared") { self.listener.screens.count == 1 }
        XCTAssertTrue(listener.screens.first === title(of: shown))
        XCTAssertTrue(shown.isFirstResponder, "the keys of a keyboard do not come to the PIN")
        let over = UIViewController()
        shown.present(over, animated: false)
        waitUntil("presented") { shown.presentedViewController != nil }
        XCTAssertNil(shown.keyCommands, "keys under what the PIN screen presents")
        XCTAssertFalse(shown.canPerformAction(digitAction, withSender: nil))
        over.dismiss(animated: false)
        waitUntil("dismissed") { shown.presentedViewController == nil }
        XCTAssertNotNil(shown.keyCommands)
        XCTAssertTrue(shown.canPerformAction(digitAction, withSender: nil))
    }

    /// A lock asks for its PIN over a sheet's PIN screen in the key window: the lock's window does not become the key
    /// window (a toast or an alert of the app would show over the lock), and the keys reach the lock's PIN screen
    /// through the app, at the end of the key window's chain of responders, whichever of them starts it; the sheet's
    /// screen takes none of them until the lock opens, and then takes them again.
    func testTheLockTakesTheKeysWithoutTakingTheKeyWindow() throws {
        let sheetPin = EnterPinController(theme: ThemeAppearance.resolvedTheme(), state: .setPin,
                                          format: LockVault.formatSix)
        let typed = Typed()
        sheetPin.delegate = typed
        let navigation = PortraitNavigationController(rootViewController: sheetPin)
        navigation.isNavigationBarHidden = true
        let window = try show(navigation)
        waitUntil("the sheet's PIN appeared") { self.listener.screens.count == 1 }
        XCTAssertTrue(sheetPin.isFirstResponder)
        let sheetKeys = try XCTUnwrap(sheetPin.keyCommands)
        let digitAction = try XCTUnwrap(sheetKeys.first { $0.input == "0" && $0.modifierFlags == [] }?.action)

        let lock = try makeLock("lock", secondSpace: false)
        defer {
            lock.coordinator.window.isHidden = true
            lock.coordinator.window.rootViewController = nil
        }
        lock.coordinator.lockNow()
        let lockPin = try XCTUnwrap(lock.coordinator.window.rootViewController as? EnterPinController, "no lock")
        waitUntil("the lock appeared") { self.listener.screens.count == 2 }
        XCTAssertTrue(PinAuthorizationCoordinator.askingPin === lockPin)
        XCTAssertFalse(lock.coordinator.window.isKeyWindow, "the lock's window became the key window")
        XCTAssertTrue(window.isKeyWindow)
        XCTAssertFalse(lockPin.isFirstResponder)
        XCTAssertNil(sheetPin.keyCommands, "the sheet's PIN takes keys under the lock")
        XCTAssertFalse(sheetPin.canPerformAction(digitAction, withSender: nil))
        let appKeys = try XCTUnwrap(AppDelegate.shared.keyCommands, "the app offers no keys for the lock")
        let lockKeys = try XCTUnwrap(lockPin.keyCommands)
        XCTAssertEqual(appKeys.count, lockKeys.count)
        XCTAssertTrue(zip(appKeys, lockKeys).allSatisfy { $0 === $1 }, "the app offers other keys than the lock's")
        XCTAssertTrue((AppDelegate.shared.target(forAction: digitAction, withSender: nil) as? EnterPinController)
                          === lockPin)
        XCTAssertTrue((sheetPin.target(forAction: digitAction, withSender: nil) as? EnterPinController) === lockPin,
                      "the chain from the sheet's PIN does not reach the lock's PIN")
        XCTAssertTrue((window.target(forAction: digitAction, withSender: nil) as? EnterPinController) === lockPin,
                      "the chain from the key window does not reach the lock's PIN")

        // The PIN, each key sent to the target the key window's chain gives: the lock opens.
        for digit in mainPin {
            let command = try XCTUnwrap(appKeys.first { $0.input == String(digit) && $0.modifierFlags == [] })
            let action = try XCTUnwrap(command.action)
            let target = try XCTUnwrap(window.target(forAction: action, withSender: command))
            XCTAssertTrue(UIApplication.shared.sendAction(action, to: target, from: command, for: nil))
        }
        waitUntil("the lock opened") { lock.coordinator.window.isHidden }
        XCTAssertNil(PinAuthorizationCoordinator.askingPin)
        XCTAssertNil(AppDelegate.shared.keyCommands)
        XCTAssertEqual(typed.pins, [], "the sheet's PIN took digits typed for the lock")
        waitUntil("the sheet's PIN takes the keys again") { sheetPin.isFirstResponder }
        XCTAssertNotNil(sheetPin.keyCommands)
        XCTAssertTrue((sheetPin.target(forAction: digitAction, withSender: nil) as? EnterPinController) === sheetPin)
    }

    // MARK: - Helpers

    /// The lock of `root`: the vault on, a small KDF, the test's binding and clock, erasing off.
    private func sessionMaker(_ root: URL, clock: TestClock) -> () -> LockSession {
        let binding = TestBinding()
        let copy = MemoryCopy()
        return {
            let state = LockStateStore(recordURL: root.appendingPathComponent("support/lock/state"), copy: copy,
                                       signer: LockTriesTests.signer(7), eraseOn: false)
            return LockSession(vaultURL: root.appendingPathComponent("support/lock/vault.bin"), state: state,
                               primitives: SodiumLockPrimitives(), binding: binding, clock: clock,
                               oldPin: LockNoOldPin(), vaultOn: true, passes: 1, memoryKiB: 64)
        }
    }

    /// A profile's objects in `root`, held here: the lock and the settings keep them weakly.
    private func objects(in root: URL) throws -> OCTSubmanagerObjects {
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        let realmManager = try XCTUnwrap(unsafeBitCast(realmManagerClass, to: OCTRealmManager.Type.self)
            .init(databaseFileURL: root.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        held.append(realmManager)
        held.append(objects)
        return objects
    }

    /// A lock in a folder of its own: the main space's vault, and the second space with its folder when asked for.
    private func makeLock(_ name: String, secondSpace: Bool) throws -> LockUnderTest {
        let root = folder.appendingPathComponent(name, isDirectory: true)
        let objects = try self.objects(in: root)
        let clock = TestClock()
        let session = sessionMaker(root, clock: clock)
        let folders = SpaceFolders(support: root.appendingPathComponent("support", isDirectory: true),
                                   temporary: root.appendingPathComponent("tmp", isDirectory: true))
        let vault = session()
        _ = try XCTUnwrap(vault.make(mainPin, format: LockVault.formatSix), "no vault")
        if secondSpace {
            _ = try XCTUnwrap(SpaceCreation.make(secondPin, session: vault, folders: folders), "no second space")
        }
        XCTAssertEqual(folders.ids().count, secondSpace ? 1 : 0)

        let coordinator = PinAuthorizationCoordinator(submanagerObjects: objects, lockOnStartup: false)
        coordinator.makeSession = { _ in session() }
        coordinator.biometricsUsable = { false }
        coordinator.spaceFolders = folders
        let uptime = Uptime()
        coordinator.uptime = { uptime.now }
        held.append(coordinator)
        windows.append(coordinator.window)
        return LockUnderTest(coordinator: coordinator, clock: clock, uptime: uptime)
    }

    /// `controller` at the root of a key window of the test's own; the key window before is key again at the end.
    @discardableResult
    private func show(_ controller: UIViewController) throws -> UIWindow {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        if previousKey == nil {
            previousKey = scene.windows.first { $0.isKeyWindow }
        }
        let window = UIWindow(windowScene: scene)
        window.frame = scene.coordinateSpace.bounds
        window.rootViewController = controller
        window.makeKeyAndVisible()
        windows.append(window)
        return window
    }

    /// `digits` typed on the number row of a keyboard, the keys sent to the PIN screen `responder` leads to.
    private func type(_ digits: String, from responder: UIResponder, file: StaticString = #filePath,
                      line: UInt = #line) throws {
        for digit in digits {
            try press(String(digit), from: responder, file: file, line: line)
        }
    }

    /// A key of a keyboard as UIKit sends it: the command `responder` offers for it, to the target its chain gives.
    private func press(_ input: String, flags: UIKeyModifierFlags = [], from responder: UIResponder,
                       file: StaticString = #filePath, line: UInt = #line) throws {
        let keys = try XCTUnwrap(responder.keyCommands, "no keys", file: file, line: line)
        let code = String(input.unicodeScalars.first?.value ?? 0, radix: 16, uppercase: true)
        let key = try XCTUnwrap(keys.first { $0.input == input && $0.modifierFlags == flags },
                                "no key for U+\(code) with the flags \(flags.rawValue)", file: file, line: line)
        let action = try XCTUnwrap(key.action, file: file, line: line)
        let target = try XCTUnwrap(responder.target(forAction: action, withSender: key), "nothing takes the key",
                                   file: file, line: line)
        XCTAssertTrue(UIApplication.shared.sendAction(action, to: target, from: key, for: nil), file: file, line: line)
    }

    /// The title of a PIN step, where a screen change takes the reader.
    private func title(of controller: EnterPinController) -> UIView? {
        func find(_ view: UIView) -> UIView? {
            if view.accessibilityIdentifier == "air.pin.title" {
                return view
            }
            for subview in view.subviews {
                if let found = find(subview) {
                    return found
                }
            }
            return nil
        }
        return controller.viewIfLoaded.flatMap { find($0) }
    }

    private func waitUntil(_ what: String, timeout: TimeInterval = 20, _ condition: @escaping () -> Bool) {
        let done = expectation(description: what)
        var over = false
        func poll() {
            guard !over else {
                return
            }
            if condition() {
                over = true
                done.fulfill()
            } else {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.05, execute: poll)
            }
        }
        poll()
        wait(for: [done], timeout: timeout)
        over = true
    }
}
