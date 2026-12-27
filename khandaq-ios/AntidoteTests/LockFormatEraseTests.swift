// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (SEC-01; docs/DESIGN-spaces.md 6, 7.1, 7.2, 11, 13.3): what iOS lacked of the lock Android and the desktop
 have. PIN or password in Settings > Privacy > Lock: another format takes the PIN in force, then a new one in it twice,
 and the vault is made again with a new salt, the same space key and level and a new recovery key. Erase after 10
 wrong tries, a setting of the device, off by default: from the seventh wrong try in a row the lock says how many are
 left, and the tenth erases at the lock, at the start of a profile at level 2 and at the PIN in force of the settings.
 A lock that takes a password says "Forgot password?".

 Folders, a software binding, a clock, a Keychain and defaults of the tests' own: nothing here reaches the app the tests
 run in, and no erase goes past its folders.
 */
final class LockFormatEraseTests: XCTestCase {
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

    private final class MemoryKeychain: KeychainManager {
        var password: String?

        override var toxPasswordForActiveAccount: String? {
            get { return password }
            set { password = newValue }
        }

        override func deviceKey(forIdentifier identifier: String) -> String? {
            return nil
        }

        override func setDeviceKey(_ key: String?, forIdentifier identifier: String) -> Bool {
            return true
        }
    }

    /// What the lock told the running session.
    private final class LockListener: PinAuthorizationCoordinatorDelegate {
        var erased = 0

        func pinAuthorizationCoordinatorDidLogout(_ coordinator: PinAuthorizationCoordinator) {
        }

        func pinAuthorizationCoordinatorEraseEverything(_ coordinator: PinAuthorizationCoordinator) {
            erased += 1
        }

        func pinAuthorizationCoordinator(_ coordinator: PinAuthorizationCoordinator, openSecond slot: LockVault.Slot,
                                         secret: Data) {
        }

        func pinAuthorizationCoordinatorCloseSecond(_ coordinator: PinAuthorizationCoordinator) {
        }
    }

    private static let pin = "246813"

    private var folder: URL!
    private var binding: TestBinding!
    private var clock: TestClock!
    private var copy: MemoryCopy!
    private var keptDefaults: UserDefaults!
    private var suiteName: String!
    private var windows: [UIWindow] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("format-erase-\(UUID().uuidString)",
                                                                                isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        binding = TestBinding()
        clock = TestClock()
        copy = MemoryCopy()
        keptDefaults = LockEraseAfterTen.defaults
        suiteName = "format-erase-\(UUID().uuidString)"
        LockEraseAfterTen.defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
    }

    override func tearDown() {
        for window in windows {
            window.rootViewController?.dismiss(animated: false)
            window.isHidden = true
            window.rootViewController = nil
        }
        windows = []
        LockEraseAfterTen.defaults.removePersistentDomain(forName: suiteName)
        LockEraseAfterTen.defaults = keptDefaults
        LockLevelTwo.drop()
        try? FileManager.default.removeItem(at: folder)
        super.tearDown()
    }

    /// The lock of the test: the vault on, lock/state with erasing as given, a small KDF.
    private func session(eraseOn: Bool = false) -> LockSession {
        let state = LockStateStore(recordURL: folder.appendingPathComponent("support/lock/state"), copy: copy,
                                   signer: LockTriesTests.signer(6), eraseOn: eraseOn)
        return LockSession(vaultURL: folder.appendingPathComponent("support/lock/vault.bin"), state: state,
                           primitives: SodiumLockPrimitives(), binding: binding, clock: clock,
                           oldPin: LockNoOldPin(), vaultOn: true, passes: 1, memoryKiB: 64)
    }

    /// An erase on the test's folders only, which never resets the push previews or the app's defaults.
    private func eraser() -> LockErase {
        return LockErase(documents: folder.appendingPathComponent("documents"),
                         support: folder.appendingPathComponent("support"),
                         caches: folder.appendingPathComponent("caches"),
                         temporary: folder.appendingPathComponent("tmp"), shared: nil, defaultsDomain: nil,
                         keychain: MemoryKeychain(), resetsPush: false)
    }

    private func objects() throws -> OCTSubmanagerObjects {
        let realmManagerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        let realmManager = try XCTUnwrap(unsafeBitCast(realmManagerClass, to: OCTRealmManager.Type.self)
            .init(databaseFileURL: folder.appendingPathComponent("profile-\(UUID().uuidString).realm"),
                  encryptionKey: nil))
        return OCTSubmanagerObjectsMock(realm: realmManager.realm)
    }

    /// `count` wrong tries in a row on the lock, the running clock past every wait between them.
    private func wrongTries(_ lock: LockSession, _ count: Int) {
        for _ in 0..<count {
            clock.monotonic += 4000
            XCTAssertFalse(lock.attempt("135792").right)
        }
        clock.monotonic += 4000
    }

    private func waitUntil(_ what: String, timeout: TimeInterval = 20, _ condition: @escaping () -> Bool) {
        let done = expectation(description: what)
        func poll() {
            if condition() {
                done.fulfill()
            } else {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.05, execute: poll)
            }
        }
        poll()
        wait(for: [done], timeout: timeout)
    }

    private func format(of lock: LockSession) -> UInt8? {
        return lock.vault().flatMap { LockVault.readHeader($0)?.format }
    }

    // MARK: PIN or password: the vault made again

    /// Another format: the new password opens the same space key at the same level, key.bin still opens, the PIN before
    /// and the recovery key before open nothing, the new key opens; the file keeps its size and gets a new salt.
    func testAnotherFormatMakesTheVaultAgainWithTheSameSpace() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make(Self.pin, format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw".utf8)))
        XCTAssertTrue(lock.setLevel(main, typed: Self.pin, level: 2))
        let leveled = try XCTUnwrap(lock.attempt(Self.pin).opened)
        let oldKey = try XCTUnwrap(lock.newRecoveryKey(leveled))
        let before = try XCTUnwrap(lock.vault())

        let newKey = try XCTUnwrap(lock.changeFormat(leveled, to: "lock password 7", format: LockVault.formatPassword))
        let after = try XCTUnwrap(lock.vault())
        XCTAssertEqual(after.count, before.count, "the vault changed its size")
        XCTAssertEqual(format(of: lock), LockVault.formatPassword)
        XCTAssertNotEqual(LockVault.readHeader(after)?.salt, LockVault.readHeader(before)?.salt, "the salt stayed")

        let opened = try XCTUnwrap(lock.attempt("lock password 7").opened, "the new password did not open")
        XCTAssertEqual(opened.sk, main.sk)
        XCTAssertEqual(opened.level, 2, "the level was lost")
        XCTAssertEqual(lock.profileSecret(opened), Data("pw".utf8), "key.bin no longer opens")
        XCTAssertFalse(lock.attempt(Self.pin).right, "the PIN before still opened")
        XCTAssertNil(lock.recover(LockVault.recoveryText(oldKey)), "the recovery key before still opened")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(newKey))?.sk, main.sk)

        // Back to digits: 4 of them.
        let password = try XCTUnwrap(lock.attempt("lock password 7").opened)
        XCTAssertNotNil(lock.changeFormat(password, to: "2581", format: LockVault.formatFour))
        XCTAssertEqual(format(of: lock), LockVault.formatFour)
        XCTAssertEqual(lock.attempt("2581").opened?.sk, main.sk)
    }

    /// A new PIN or password of another format is refused by 7.2 alone, and nothing is written for it; the second
    /// space's slot is no main slot to move.
    func testAnotherFormatRefusesWhatSevenTwoRefuses() throws {
        XCTAssertEqual(LockSession.formatRefusal("123456", format: LockVault.formatSix), "weak")
        XCTAssertEqual(LockSession.formatRefusal("1111", format: LockVault.formatFour), "weak")
        XCTAssertEqual(LockSession.formatRefusal("24681", format: LockVault.formatSix), "weak", "five digits for six")
        XCTAssertEqual(LockSession.formatRefusal("short1", format: LockVault.formatPassword), "weak")
        XCTAssertEqual(LockSession.formatRefusal("onlyletters", format: LockVault.formatPassword), "weak")
        XCTAssertNil(LockSession.formatRefusal("2581", format: LockVault.formatFour))
        XCTAssertNil(LockSession.formatRefusal("\u{0662}\u{0665}\u{0668}\u{0661}", format: LockVault.formatFour),
                     "Arabic-Indic digits are digits (5.2)")
        XCTAssertNil(LockSession.formatRefusal("lock password 7", format: LockVault.formatPassword))

        let lock = session()
        let main = try XCTUnwrap(lock.make(Self.pin, format: LockVault.formatSix))
        let before = try XCTUnwrap(lock.vault())
        XCTAssertNil(lock.changeFormat(main, to: "1234", format: LockVault.formatFour))
        let second = LockVault.Slot(index: 1, kind: LockVault.kindSecond, level: 2, spaceId: main.spaceId, sk: main.sk)
        XCTAssertNil(lock.changeFormat(second, to: "2581", format: LockVault.formatFour))
        XCTAssertEqual(lock.vault(), before, "a refused format wrote the vault")
    }

    // MARK: Settings > Privacy > Lock

    /// With a lock of the vault the Lock screen has PIN or password with the format in force and Erase after 10 wrong
    /// tries, off by default; its switch is the device's setting, which the app's lock reads. Change the PIN follows
    /// the format. Without a lock neither row shows.
    func testTheLockScreenHasTheFormatAndEraseAfterTen() throws {
        let objects = try self.objects()
        let lock = session()
        let screen = AirLockSettingsController(objects: objects, makeSession: { [unowned self] _ in self.session() })
        screen.loadViewIfNeeded()
        XCTAssertTrue(screen.formatRow.isHidden, "PIN or password without a lock")
        XCTAssertTrue(screen.eraseAfterTenRow.isHidden, "Erase after 10 wrong tries without a lock")

        let main = try XCTUnwrap(lock.make(Self.pin, format: LockVault.formatSix))
        screen.refresh()
        XCTAssertFalse(screen.formatRow.isHidden)
        XCTAssertEqual(screen.formatRow.titleLabel.text, String(localized: "air_lock_format_row"))
        XCTAssertEqual(screen.formatRow.valueLabel.text, String(localized: "air_lock_format_six", 6))
        XCTAssertEqual(AirLockFormatText.name(LockVault.formatFour), String(localized: "air_lock_format_four", 4))
        XCTAssertFalse(screen.eraseAfterTenRow.isHidden)
        XCTAssertEqual(screen.eraseAfterTenRow.titleLabel.text, String(localized: "air_lock_erase_after_ten", 10))
        let toggle = try XCTUnwrap(screen.view.formatEraseViews.compactMap { $0 as? UISwitch }
                                       .first { $0.accessibilityIdentifier == "air.security.erase_after_ten" })
        XCTAssertFalse(toggle.isOn, "erasing after ten is on by default")
        XCTAssertFalse(LockSession.app(oldPin: LockNoOldPin()).state.eraseOn)
        toggle.setOn(true, animated: false)
        toggle.sendActions(for: .valueChanged)
        XCTAssertTrue(LockEraseAfterTen.isOn)
        XCTAssertTrue(LockSession.app(oldPin: LockNoOldPin()).state.eraseOn, "the app's lock does not read the setting")
        XCTAssertEqual(screen.changePinRow.titleLabel.text, String(localized: "air_lock_change_pin"))

        XCTAssertNotNil(lock.changeFormat(main, to: "lock password 7", format: LockVault.formatPassword))
        screen.refresh()
        XCTAssertEqual(screen.formatRow.valueLabel.text, String(localized: "air_lock_format_password"))
        XCTAssertEqual(screen.changePinRow.titleLabel.text, String(localized: "air_lock_change_password"))
        XCTAssertTrue(toggle.isOn)
    }

    /// The Lock screen in the order of the contract (DESIGN-spaces.md 13.2): no heading over the first group; App lock
    /// with its sentence, Lock timeout, PIN or password, Change; then New recovery key with Erase after 10 wrong tries;
    /// Erase everything in a group of its own, last. A group whose rows are all hidden goes with them.
    func testTheLockScreenFollowsTheOrderOfTheContract() throws {
        let objects = try self.objects()
        let lock = session()
        _ = try XCTUnwrap(lock.make(Self.pin, format: LockVault.formatSix))
        let screen = AirLockSettingsController(objects: objects, makeSession: { [unowned self] _ in self.session() })
        screen.loadViewIfNeeded()
        let tree = screen.view.formatEraseViews
        let order = [screen.pinRow, screen.timeoutRow, screen.formatRow, screen.changePinRow, screen.levelTwoRow,
                     screen.recoveryRow, screen.eraseAfterTenRow, screen.eraseRow].map { row in
            tree.firstIndex { $0 === row } ?? -1
        }
        XCTAssertFalse(order.contains(-1), "a row is not on the screen: \(order)")
        XCTAssertEqual(order, order.sorted(), "the rows are out of the contract's order: \(order)")
        XCTAssertEqual(screen.pinRow.titleLabel.text, String(localized: "air_security_pin"))
        XCTAssertEqual(screen.pinRow.detailLabel.text, String(localized: "air_security_pin_note"))
        XCTAssertFalse(screen.switcherNote.isHidden)
        let sections = screen.groups.map { $0.section }
        XCTAssertEqual(screen.groups.map { $0.rows.count }, [2, 2, 1])
        // Never an index past the groups there are: a failing check, not a crash of the app the tests run in.
        guard screen.groups.count == 3 else {
            return
        }
        XCTAssertTrue(screen.groups[0].rows.first === screen.recoveryRow)
        XCTAssertTrue(screen.groups[2].rows.first === screen.eraseRow)
        XCTAssertFalse(sections[0].isHidden)
        XCTAssertTrue(sections[1].isHidden, "the second space's group stood empty with spaces off")
        XCTAssertFalse(sections[2].isHidden)
        // Nothing is a heading over the first group: the first view of the column is its plate.
        let headings = tree.compactMap { $0 as? UILabel }.filter { label in
            label.accessibilityTraits & UIAccessibilityTraitHeader != 0
        }
        XCTAssertTrue(headings.isEmpty, "a heading on the Lock screen: \(headings.map { $0.text ?? "" })")

        lock.remove()
        screen.refresh()
        XCTAssertTrue(sections[0].isHidden, "New recovery key and Erase after 10 without a lock")
        XCTAssertTrue(screen.switcherNote.isHidden, "the note on the app switcher without a lock")
        XCTAssertFalse(sections[2].isHidden, "Erase everything needs no lock")
    }

    /// The words of the contract in English (DESIGN-spaces.md 7.1, 7.3, 13.2), so that every language takes them from
    /// the translation memory: App lock, its sentence, Immediately, Enter your PIN, Wrong PIN.; the heading PIN is gone.
    func testTheLockWordsAreTheContracts() throws {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                                  forLocalization: "en"))
        let table = try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String])
        let words = [
            "air_security_pin": "App lock",
            "air_security_pin_note": "Khandaq asks for a PIN or a password when it opens, when you lock it and after "
                + "the time below.",
            "air_security_lock_now": "Immediately",
            "pin_enter_to_unlock": "Enter your PIN",
            "pin_incorrect": "Wrong PIN.",
            "air_lock_wrong_password": "Wrong password.",
            "air_lock_format_row": "PIN or password",
            "air_lock_change_password": "Change the lock password",
            "air_lock_erase_after_ten": "Erase after %ld wrong tries",
            "air_lock_erase_after_ten_detail": "After ten wrong tries in a row, everything Khandaq keeps on this device "
                + "is erased.",
            "air_lock_remaining": "Tries left before everything on this device is erased: %ld.",
            "air_lock_forgot_password": "Forgot password?",
        ]
        for (key, english) in words {
            XCTAssertEqual(table[key], english, key)
        }
        XCTAssertNil(table["air_security_pin_section"], "the heading PIN is still there")
    }

    /// The formats in the order every client offers them, the one in force chosen; the one in force asks nothing,
    /// another one asks what it brings, with Change as its verb.
    func testTheChoiceOfFormatsAsksBeforeAnotherOne() throws {
        let choice = AirLockFormatController(current: LockVault.formatSix)
        choice.loadViewIfNeeded()
        XCTAssertEqual(choice.rows.map { $0.accessibilityLabel ?? "" },
                       [LockVault.formatSix, LockVault.formatFour, LockVault.formatPassword].map {
                           AirLockFormatText.name($0)
                       })
        XCTAssertEqual(choice.rows.map { $0.isSelected }, [true, false, false])
        XCTAssertNil(choice.ask(LockVault.formatSix, source: nil), "the format in force asked a question")
        let sheet = try XCTUnwrap(choice.ask(LockVault.formatPassword, source: nil))
        XCTAssertEqual(sheet.title, String(localized: "air_lock_format_title",
                                           String(localized: "air_lock_format_password")))
        XCTAssertEqual(sheet.message, String(localized: "air_lock_format_message"))
        XCTAssertEqual(sheet.actions.map { $0.title ?? "" },
                       [String(localized: "air_lock_change"), String(localized: "alert_cancel")])
        XCTAssertEqual(AirLockFormatText.setNote(),
                       String(localized: "air_pin_set_note", 6, 4))
    }

    /// PIN or password from the settings, the whole way: the choice, the PIN in force, a new password typed twice;
    /// then the vault takes passwords, opens the same space, and its new recovery key is shown.
    func testTheSettingsMoveTheLockToAPassword() throws {
        let objects = try self.objects()
        let lock = session()
        let main = try XCTUnwrap(lock.make(Self.pin, format: LockVault.formatSix))
        let screen = AirLockSettingsController(objects: objects, makeSession: { [unowned self] _ in self.session() })
        let navigation = UINavigationController(rootViewController: screen)
        let window = UIWindow(frame: UIScreen.main.bounds)
        window.rootViewController = navigation
        window.isHidden = false
        windows.append(window)
        let flow = AirLockSettingsFlow(theme: ThemeAppearance.resolvedTheme(), objects: objects,
                                       navigationController: navigation,
                                       makeSession: { [unowned self] _ in self.session() })
        screen.delegate = flow

        flow.airLockSettingsChooseFormat(screen)
        let choice = try XCTUnwrap(navigation.topViewController as? AirLockFormatController)
        waitUntil("the choice pushed") { navigation.transitionCoordinator == nil }
        choice.onChoose?(LockVault.formatPassword)
        waitUntil("the PIN in force asked") {
            (navigation.presentedViewController as? UINavigationController)?.viewControllers.first is EnterPinController
        }
        waitUntil("the choice gone from under the sheet") { navigation.topViewController === screen }
        let sheet = try XCTUnwrap(navigation.presentedViewController as? UINavigationController)
        let current = try XCTUnwrap(sheet.viewControllers.first as? EnterPinController)
        XCTAssertEqual(current.format, LockVault.formatSix, "the PIN in force was asked in another format")

        flow.enterPinController(current, entered: Self.pin)
        waitUntil("the new password asked") {
            (sheet.viewControllers.first as? EnterPinController).map { $0 !== current } ?? false
        }
        let first = try XCTUnwrap(sheet.viewControllers.first as? EnterPinController)
        XCTAssertEqual(first.format, LockVault.formatPassword)
        XCTAssertEqual(first.topText, String(localized: "air_lock_new_password"))
        flow.enterPinController(first, successWithPin: "onlyletters")
        XCTAssertEqual(first.descriptionText, String(localized: "air_lock_cannot_use_password"),
                       "a weak password was taken")
        flow.enterPinController(first, successWithPin: "lock password 7")
        let again = try XCTUnwrap(sheet.viewControllers.first as? EnterPinController)
        XCTAssertFalse(again === first, "the password was not asked twice")
        XCTAssertEqual(again.topText, String(localized: "air_lock_repeat_password"))
        XCTAssertEqual(format(of: lock), LockVault.formatSix, "the vault moved before the repetition")
        flow.enterPinController(again, successWithPin: "lock password 7")
        waitUntil("written") { self.format(of: lock) == LockVault.formatPassword }

        XCTAssertEqual(lock.attempt("lock password 7").opened?.sk, main.sk)
        waitUntil("the new recovery key shown") {
            ((navigation.presentedViewController as? UINavigationController)?.viewControllers.first
                is AirRecoveryKeyController)
        }
    }

    // MARK: Forgot password?

    /// A lock that takes a password says "Forgot password?" under its field, and its sheet says it too; a PIN says
    /// "Forgot PIN?".
    func testAPasswordLockSaysForgotPassword() throws {
        let forgotPin = String(localized: "air_lock_forgot")
        XCTAssertEqual(EnterPinController.forgotTitle(format: LockVault.formatSix), forgotPin)
        XCTAssertEqual(EnterPinController.forgotTitle(format: LockVault.formatFour), forgotPin)
        XCTAssertEqual(EnterPinController.forgotTitle(format: LockVault.formatPassword),
                       String(localized: "air_lock_forgot_password"))
        XCTAssertNotEqual(String(localized: "air_lock_forgot_password"), String(localized: "air_lock_forgot"))

        let lock = session()
        _ = try XCTUnwrap(lock.make("lock password 7", format: LockVault.formatPassword))
        // Held here: the lock keeps the profile's objects weakly.
        let objects = try self.objects()
        let coordinator = PinAuthorizationCoordinator(submanagerObjects: objects, lockOnStartup: false)
        coordinator.makeSession = { [unowned self] _ in self.session() }
        coordinator.biometricsUsable = { false }
        windows.append(coordinator.window)
        coordinator.lockNow()
        let controller = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController)
        controller.loadViewIfNeeded()
        XCTAssertEqual(controller.format, LockVault.formatPassword)
        let button = try XCTUnwrap(controller.view.formatEraseViews.compactMap { $0 as? UIButton }
                                       .first { $0.accessibilityIdentifier == "air.pin.forgot" })
        XCTAssertEqual(button.title(for: .normal), String(localized: "air_lock_forgot_password"))
    }

    /// KHANDAQ (redesign v2, C01 `pin`): the kit's pad: pill keys of 100 x 54 in their order whatever the language,
    /// Delete as a glyph key that still says its word, and dots that fill for each digit, in the action colour in a
    /// sheet and white on the lock.
    func testThePadHasTheKitsPillKeysAndDots() throws {
        for lock in [false, true] {
            let controller = EnterPinController(theme: ThemeAppearance.resolvedTheme(), state: .setPin, lock: lock,
                                                format: LockVault.formatFour)
            controller.loadViewIfNeeded()
            controller.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
            controller.view.layoutIfNeeded()
            let views = controller.view.formatEraseViews
            let keys = views.compactMap { $0 as? AirPinKey }
            XCTAssertEqual(keys.map { $0.digit }, [1, 2, 3, 4, 5, 6, 7, 8, 9, 0])
            for key in keys {
                XCTAssertEqual(key.bounds.size, AirPinKey.keySize, "key \(key.digit)")
                XCTAssertEqual(key.layer.cornerRadius, AirPinKey.keySize.height / 2)
            }
            let delete = try XCTUnwrap(views.compactMap { $0 as? UIButton }.first { $0.accessibilityIdentifier == "air.pin.delete" })
            XCTAssertEqual(delete.accessibilityLabel, String(localized: "pin_delete"))
            XCTAssertNil(delete.title(for: .normal))
            XCTAssertNotNil(delete.image(for: .normal))

            let cells = views.compactMap { $0 as? AirPinCell }
            XCTAssertEqual(cells.count, 4)
            controller.pinInputView(PinInputView(pinLength: 4, ground: .sheet), numericButtonPressed: 1)
            let fill = lock ? KQColor.fixedWhite : KQColor.accent
            let dots = cells.map { $0.subviews.first?.backgroundColor?.resolvedColor(with: controller.traitCollection) }
            XCTAssertEqual(dots.first, fill.resolvedColor(with: controller.traitCollection))
            XCTAssertEqual(dots.last, UIColor.clear.resolvedColor(with: controller.traitCollection))
        }
    }

    // MARK: The profile's password at Forgot PIN

    /// The profile's password is tried on the one counter, as Android's attemptPassword and the desktop's: a wrong one
    /// counts and the fifth in a row waits; during a wait it is refused before it is checked; a right one sets the
    /// count back.
    func testTheProfilePasswordCountsOnTheCounter() throws {
        let lock = session()
        _ = try XCTUnwrap(lock.make(Self.pin, format: LockVault.formatSix))
        for n in 1...5 {
            clock.monotonic += 10
            let result = lock.attemptPassword { false }
            XCTAssertFalse(result.right)
            XCTAssertFalse(result.refusedByWait, "try \(n)")
            XCTAssertEqual(result.wait, n < 5 ? 0 : 30, "try \(n)")
        }
        var checked = false
        let refused = lock.attemptPassword {
            checked = true
            return true
        }
        XCTAssertTrue(refused.refusedByWait)
        XCTAssertFalse(checked, "a password was checked during a wait")
        clock.monotonic += 31
        XCTAssertTrue(lock.attemptPassword { true }.right)
        clock.monotonic += 1
        XCTAssertEqual(lock.attempt("135792").wait, 0, "a right password did not set the count back")
    }

    /// A recovery key that reads and opens nothing is a wrong try, the fifth in a row waits and a wait refuses the
    /// next before it is read; a slip of the keys (the check of its 28 characters fails) counts for nothing; a right
    /// key sets the count back.
    func testARecoveryKeyCountsOnTheCounterAndASlipDoesNot() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make(Self.pin, format: LockVault.formatSix))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        let other = LockVault.recoveryText(Data(repeating: 7, count: LockVault.recoveryKeySize))
        for _ in 0..<6 {
            let slip = lock.attemptRecovery("not a key at all")
            XCTAssertTrue(slip.notKey)
            XCTAssertEqual(slip.result.wait, 0, "a slip of the keys was counted")
        }
        for n in 1...5 {
            clock.monotonic += 10
            let wrong = lock.attemptRecovery(other)
            XCTAssertFalse(wrong.notKey)
            XCTAssertNil(wrong.result.opened)
            XCTAssertEqual(wrong.result.wait, n < 5 ? 0 : 30, "try \(n)")
        }
        XCTAssertTrue(lock.attemptRecovery(LockVault.recoveryText(key)).result.refusedByWait,
                      "a recovery key was read during a wait")
        clock.monotonic += 31
        XCTAssertEqual(lock.attemptRecovery(LockVault.recoveryText(key)).result.opened?.sk, main.sk)
        clock.monotonic += 1
        XCTAssertEqual(lock.attempt("135792").wait, 0, "a right key did not set the count back")
    }

    /// At the lock a wrong profile password is a wrong try: its words, the wait, and with erasing on the tenth erases.
    func testAWrongProfilePasswordAtTheLockIsAWrongTry() throws {
        let lock = session(eraseOn: true)
        _ = try XCTUnwrap(lock.make(Self.pin, format: LockVault.formatSix))
        wrongTries(lock, 4)
        let erase = eraser()
        let listener = LockListener()
        let objects = try self.objects()
        let coordinator = PinAuthorizationCoordinator(submanagerObjects: objects, lockOnStartup: false)
        coordinator.makeSession = { [unowned self] _ in self.session(eraseOn: true) }
        coordinator.biometricsUsable = { false }
        coordinator.lockErase = { erase }
        coordinator.delegate = listener
        windows.append(coordinator.window)
        coordinator.lockNow()
        let controller = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController)
        controller.loadViewIfNeeded()
        coordinator.forgotFlow.passwordCheck = {
            return { $0 == "pw-of-the-profile" }
        }
        let waitHead = try XCTUnwrap(String(localized: "air_lock_wait", "\u{1}").components(separatedBy: "\u{1}").first)

        coordinator.forgotFlow.useProfilePassword("not the password", over: controller)
        waitUntil("the fifth wrong try waits") { (controller.descriptionText ?? "").hasPrefix(waitHead) }
        XCTAssertFalse(controller.inputEnabled, "the keys stayed on during the wait")

        wrongTries(lock, 4)
        coordinator.forgotFlow.useProfilePassword("not the password", over: controller)
        waitUntil("erased") { listener.erased > 0 }
        XCTAssertTrue(erase.pending, "the tenth wrong password did not erase")
        XCTAssertFalse(lock.hasLock)
    }

    // MARK: The names of the lock's fields

    /// KHANDAQ (accessibility A-56, 27.12.2026): the field of a recovery key at Forgot PIN is named by the title of
    /// its step, as on Android, where the title labels it; its placeholder stays, the words of Android's hint.
    func testTheFieldOfARecoveryKeyIsNamedByTheTitleOfItsStep() throws {
        try forgotWay(String(localized: "air_lock_use_recovery")) { alert in
            let field = try XCTUnwrap(alert.textFields?.first, "the way asks for no key")
            XCTAssertEqual(alert.title, String(localized: "air_lock_use_recovery"))
            XCTAssertEqual(field.accessibilityLabel, alert.title, "the field of the key is not named by its step")
            XCTAssertEqual(field.placeholder, String(localized: "air_lock_recovery_field"))
            XCTAssertFalse(field.isSecureTextEntry, "the key is not seen as typed")
        }
    }

    /// KHANDAQ (accessibility A-56, I-27, 27.12.2026): the field of the profile's password at Forgot PIN is named by
    /// the title of its step, as on Android; it had no name. No placeholder, as Android's field has no hint.
    func testTheFieldOfTheProfilesPasswordIsNamedByTheTitleOfItsStep() throws {
        try forgotWay(String(localized: "air_lock_use_password")) { alert in
            let field = try XCTUnwrap(alert.textFields?.first, "the way asks for no password")
            XCTAssertEqual(alert.title, String(localized: "air_lock_use_password"))
            XCTAssertEqual(field.accessibilityLabel, alert.title,
                           "the field of the password is not named by its step")
            XCTAssertNil(field.placeholder, "a placeholder Android's field does not have")
            XCTAssertTrue(field.isSecureTextEntry)
        }
    }

    /// KHANDAQ (accessibility A-56, 27.12.2026): the field of a lock that takes a password, and of a page that sets
    /// one, is named by the title of its step and follows it from step to step (PinInputView.topText), as Android's
    /// fields are since A-56. So it was here before: it holds what the two fields of Forgot PIN now do too.
    func testTheFieldOfAPasswordIsNamedByTheTitleOfItsStep() throws {
        let lock = session()
        _ = try XCTUnwrap(lock.make("lock password 7", format: LockVault.formatPassword))
        // Held here: the lock keeps the profile's objects weakly.
        let objects = try self.objects()
        let coordinator = PinAuthorizationCoordinator(submanagerObjects: objects, lockOnStartup: false)
        coordinator.makeSession = { [unowned self] _ in self.session() }
        coordinator.biometricsUsable = { false }
        windows.append(coordinator.window)
        coordinator.lockNow()
        let atLock = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController)
        atLock.loadViewIfNeeded()
        let page = EnterPinController(theme: ThemeAppearance.resolvedTheme(), state: .setPin,
                                      format: LockVault.formatPassword)
        page.loadViewIfNeeded()
        page.topText = String(localized: "air_lock_set_password")
        for (controller, title) in [(atLock, "air_lock_enter_password"), (page, "air_lock_set_password")] {
            let field = try XCTUnwrap(controller.view.formatEraseViews.compactMap { $0 as? UITextField }.first,
                                      "\(title): no field")
            XCTAssertEqual(controller.topText, String(localized: title))
            XCTAssertEqual(field.accessibilityLabel, controller.topText, "\(title): the field is not named by it")
        }
        page.topText = EnterPinController.repeatTitle(format: LockVault.formatPassword)
        let again = try XCTUnwrap(page.view.formatEraseViews.compactMap { $0 as? UITextField }.first)
        XCTAssertEqual(again.accessibilityLabel, String(localized: "air_lock_repeat_password"),
                       "the name stayed with the step before")
        withExtendedLifetime((coordinator, objects)) {}
    }

    /// The alert of the way out titled `way`, from Forgot PIN at a lock of six digits, reached as a person reaches
    /// it: the sheet of the ways, then the way, which runs once the sheet has gone; `check` reads the alert on the
    /// screen.
    private func forgotWay(_ way: String, check: (UIAlertController) throws -> Void) throws {
        let lock = session()
        _ = try XCTUnwrap(lock.make(Self.pin, format: LockVault.formatSix))
        // Held here: the lock keeps the profile's objects weakly.
        let objects = try self.objects()
        let coordinator = PinAuthorizationCoordinator(submanagerObjects: objects, lockOnStartup: false)
        coordinator.makeSession = { [unowned self] _ in self.session() }
        coordinator.biometricsUsable = { false }
        windows.append(coordinator.window)
        coordinator.lockNow()
        let controller = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController)
        controller.loadViewIfNeeded()
        // The way by the profile's password is offered where the profile has a password.
        coordinator.forgotFlow.passwordCheck = {
            return { _ in false }
        }
        coordinator.forgotFlow.offer(over: controller)
        let sheet = try XCTUnwrap(controller.presentedViewController as? UIAlertController,
                                  "Forgot PIN offered nothing")
        let action = try XCTUnwrap(sheet.actions.first { $0.title == way }, "the sheet offers no \(way)")
        // UIAlertAction keeps its handler to itself; a tap runs it once the sheet has gone.
        let block = try XCTUnwrap(action.value(forKey: "handler") as AnyObject?, "\(way) does nothing")
        waitUntil("the sheet came up") { sheet.viewIfLoaded?.window != nil && !sheet.isBeingPresented }
        sheet.dismiss(animated: false)
        waitUntil("the sheet went") { controller.presentedViewController == nil }
        typealias Handler = @convention(block) (UIAlertAction) -> Void
        unsafeBitCast(block, to: Handler.self)(action)
        let alert = try XCTUnwrap(controller.presentedViewController as? UIAlertController, "\(way) asked nothing")
        try check(alert)
        withExtendedLifetime((coordinator, objects)) {}
    }

    // MARK: Erase after 10 wrong tries

    /// From the seventh wrong try in a row the lock says how many are left, with the wait; the tenth takes the lock
    /// first and leaves the session to erase the rest.
    func testTheLockCountsDownAndTheTenthErases() throws {
        let lock = session(eraseOn: true)
        _ = try XCTUnwrap(lock.make(Self.pin, format: LockVault.formatSix))
        wrongTries(lock, 6)
        let erase = eraser()
        let listener = LockListener()
        // Held here: the lock keeps the profile's objects weakly.
        let objects = try self.objects()
        let coordinator = PinAuthorizationCoordinator(submanagerObjects: objects, lockOnStartup: false)
        coordinator.makeSession = { [unowned self] _ in self.session(eraseOn: true) }
        coordinator.biometricsUsable = { false }
        coordinator.lockErase = { erase }
        coordinator.delegate = listener
        windows.append(coordinator.window)
        coordinator.lockNow()
        let controller = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController)
        controller.loadViewIfNeeded()

        // "Too many tries. Try again in" of the wait, whatever its time.
        let waitHead = try XCTUnwrap(String(localized: "air_lock_wait", "\u{1}").components(separatedBy: "\u{1}").first)
        for left in [3, 2, 1] {
            clock.monotonic += 4000
            let said = PinAuthorizationCoordinator.remainingWords(left)
            coordinator.enterPinController(controller, entered: "135792")
            // "Too many tries. Try again in 4:59. Tries left before everything on this device is erased: 3." (7.3)
            waitUntil("tries left: \(left)") { (controller.descriptionText ?? "").hasSuffix(" " + said) }
            XCTAssertTrue((controller.descriptionText ?? "").hasPrefix(waitHead),
                          "the wait went: \(controller.descriptionText ?? "")")
            XCTAssertTrue(lock.hasLock)
            XCTAssertEqual(listener.erased, 0, "erased before the tenth")
        }
        clock.monotonic += 4000
        coordinator.enterPinController(controller, entered: "135792")
        waitUntil("erased") { listener.erased > 0 }
        XCTAssertEqual(listener.erased, 1)
        XCTAssertTrue(erase.pending, "the erase was not begun")
        XCTAssertFalse(lock.hasLock, "the lock outlived the tenth wrong try")
        XCTAssertTrue(coordinator.window.isHidden)
    }

    /// The words of a wrong try: the same for every wrong PIN, then the tries left when there are any to say.
    func testTheWordsOfAWrongTry() {
        XCTAssertEqual(PinAuthorizationCoordinator.wrongWords(password: false, remaining: -1),
                       String(localized: "pin_incorrect"))
        XCTAssertEqual(PinAuthorizationCoordinator.wrongWords(password: true, remaining: -1),
                       String(localized: "air_lock_wrong_password"))
        XCTAssertEqual(PinAuthorizationCoordinator.wrongWords(password: false, remaining: 2),
                       String(localized: "pin_incorrect") + " " + String(localized: "air_lock_remaining", 2))
        XCTAssertTrue(String(localized: "air_lock_remaining", 3).contains(AppDigits.local("3")))
    }

    /// Erasing off (the default): ten and more wrong tries erase nothing and say nothing of tries left.
    func testWithErasingOffTenWrongTriesEraseNothing() throws {
        let lock = session(eraseOn: false)
        _ = try XCTUnwrap(lock.make(Self.pin, format: LockVault.formatSix))
        wrongTries(lock, 9)
        let erase = eraser()
        let listener = LockListener()
        // Held here: the lock keeps the profile's objects weakly.
        let objects = try self.objects()
        let coordinator = PinAuthorizationCoordinator(submanagerObjects: objects, lockOnStartup: false)
        coordinator.makeSession = { [unowned self] _ in self.session(eraseOn: false) }
        coordinator.biometricsUsable = { false }
        coordinator.lockErase = { erase }
        coordinator.delegate = listener
        windows.append(coordinator.window)
        coordinator.lockNow()
        let controller = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController)
        controller.loadViewIfNeeded()
        coordinator.enterPinController(controller, entered: "135792")
        let waitHead = try XCTUnwrap(String(localized: "air_lock_wait", "\u{1}").components(separatedBy: "\u{1}").first)
        waitUntil("the wait") { (controller.descriptionText ?? "").hasPrefix(waitHead) }
        let triesHead = try XCTUnwrap(String(localized: "air_lock_remaining", 7)
                                          .components(separatedBy: AppDigits.local("7")).first)
        XCTAssertFalse((controller.descriptionText ?? "").contains(triesHead), "tries left said with erasing off")
        XCTAssertEqual(listener.erased, 0)
        XCTAssertFalse(erase.pending)
        XCTAssertTrue(lock.hasLock)
    }

    /// The tenth wrong try at the start of a profile at level 2 erases there too.
    func testTheTenthAtTheLevelTwoStartErases() throws {
        let lock = session(eraseOn: true)
        let main = try XCTUnwrap(lock.make(Self.pin, format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw".utf8)))
        wrongTries(lock, 9)
        let erase = eraser()
        let window = UIWindow(frame: UIScreen.main.bounds)
        windows.append(window)
        let start = LevelTwoStartCoordinator(window: window, session: lock) { _ in
            XCTFail("a wrong PIN opened the profile")
        }
        var erased = 0
        start.onErased = { erased += 1 }
        start.lockErase = { erase }
        start.startWithOptions(nil)
        let controller = try XCTUnwrap(window.rootViewController as? EnterPinController)
        start.enterPinController(controller, entered: "135792")
        waitUntil("erased") { erased > 0 }
        XCTAssertTrue(erase.pending)
        XCTAssertFalse(lock.hasLock)
    }

    /// The tenth wrong try at the PIN in force of the settings erases there too, and the sheet goes.
    func testTheTenthAtTheSettingsErases() throws {
        let objects = try self.objects()
        let lock = session(eraseOn: true)
        _ = try XCTUnwrap(lock.make(Self.pin, format: LockVault.formatSix))
        wrongTries(lock, 9)
        let screen = AirLockSettingsController(objects: objects,
                                               makeSession: { [unowned self] _ in self.session(eraseOn: true) })
        let navigation = UINavigationController(rootViewController: screen)
        let window = UIWindow(frame: UIScreen.main.bounds)
        window.rootViewController = navigation
        window.isHidden = false
        windows.append(window)
        let flow = AirLockSettingsFlow(theme: ThemeAppearance.resolvedTheme(), objects: objects,
                                       navigationController: navigation,
                                       makeSession: { [unowned self] _ in self.session(eraseOn: true) })
        let erase = eraser()
        var erased = 0
        flow.lockErase = { erase }
        flow.erased = { erased += 1 }
        flow.airLockSettingsChangePin(screen)
        waitUntil("the PIN in force asked") {
            (navigation.presentedViewController as? UINavigationController)?.viewControllers.first is EnterPinController
        }
        let sheet = try XCTUnwrap(navigation.presentedViewController as? UINavigationController)
        let current = try XCTUnwrap(sheet.viewControllers.first as? EnterPinController)
        flow.enterPinController(current, entered: "135792")
        waitUntil("erased") { erased > 0 }
        XCTAssertTrue(erase.pending)
        XCTAssertFalse(lock.hasLock)
    }
}

private extension UIView {
    var formatEraseViews: [UIView] {
        return subviews.flatMap { [$0] + $0.formatEraseViews }
    }
}
