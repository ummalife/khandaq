// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I4; docs/DESIGN-spaces.md 13.1, 13.2, 14, 9.7): Settings > Privacy > Lock, as Android's
 AirLockSettingsTest. The intervals are the list of every client, and the two iOS had that the list lacks are read as
 the next shorter one; a first lock locks after 1 minute and a picked interval stays; the rows live in Privacy > Lock,
 which You > Password and PIN opens too, and My profile reads the lock for what Log out means; Lock by hand raises
 the lock only when there is one; during a call the app switcher sees the cover and the PIN waits for the call's end;
 the cover of a call leaves the call's picture in picture, which the lock up keeps away (task 53, CALL-ON-TOP.md 8.1);
 a new recovery key whose write was refused is tried again by the PIN in force, and a new lock comes with its key in
 one write or not at all (11). The lock runs on a folder of its own with a profile in a Realm of its own, never the
 app's.
 */
final class AirLockSettingsTests: XCTestCase {
    private final class MemoryCopy: LockCopyStore {
        var data: Data?

        func read() -> Data? {
            return data
        }

        func write(_ data: Data) {
            self.data = data
        }

        func delete() {
            data = nil
        }
    }

    private final class TestClock: LockSessionClock {
        var boot = "boot-1"
        var monotonic: Int64 = 1000
        var wall: Int64 = 1_800_000_000
    }

    /// A binding in software: the vault's lock of these tests reaches no key store.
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

    /// The vault's primitives, which run `beforeRecoverySeal` once, as a recovery slot is sealed: a test refuses from
    /// then on the write that carries it.
    private final class HookedPrimitives: LockVaultPrimitives {
        private let base = SodiumLockPrimitives()
        var beforeRecoverySeal: (() -> Void)?

        func argon2id(password: Data, salt: Data, passes: UInt32, memoryKiB: UInt32) -> Data? {
            return base.argon2id(password: password, salt: salt, passes: passes, memoryKiB: memoryKiB)
        }

        func seal(key: Data, nonce: Data, plain: Data, associated: Data) -> Data? {
            let bound = [UInt8](associated)
            if bound.count == LockVault.headerSize + 2, bound[LockVault.headerSize] == LockVault.recovery,
               let hook = beforeRecoverySeal {
                beforeRecoverySeal = nil
                hook()
            }
            return base.seal(key: key, nonce: nonce, plain: plain, associated: associated)
        }

        func open(key: Data, nonce: Data, sealed: Data, associated: Data) -> Data? {
            return base.open(key: key, nonce: nonce, sealed: sealed, associated: associated)
        }

        func random(_ count: Int) -> Data {
            return base.random(count)
        }
    }

    private static let vaultPin = "246813"

    private var folder: URL!
    private var objects: OCTSubmanagerObjectsMock!
    private var copy: MemoryCopy!
    private var binding: TestBinding!
    private var clock: TestClock!
    private var primitives: HookedPrimitives!
    private var coordinators: [PinAuthorizationCoordinator] = []
    private var windows: [UIWindow] = []

    /// The folder of the vault of these tests, which alone can be made to refuse a write.
    private var lockFolder: URL {
        return folder.appendingPathComponent("lock", isDirectory: true)
    }

    private var vaultURL: URL {
        return lockFolder.appendingPathComponent("vault.bin")
    }

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("air-lock-settings-\(UUID().uuidString)",
                                                                                isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        let realmManager = try XCTUnwrap(unsafeBitCast(realmManagerClass, to: OCTRealmManager.Type.self)
            .init(databaseFileURL: folder.appendingPathComponent("profile.realm"), encryptionKey: nil))
        objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        copy = MemoryCopy()
        binding = TestBinding()
        clock = TestClock()
        primitives = HookedPrimitives()
    }

    override func tearDown() {
        for lock in coordinators {
            lock.window.isHidden = true
            lock.window.rootViewController = nil
        }
        coordinators = []
        for window in windows {
            window.rootViewController?.dismiss(animated: false)
            window.isHidden = true
            window.rootViewController = nil
        }
        windows = []
        objects = nil
        try? refuseWrites(false)
        try? FileManager.default.removeItem(at: folder)
        super.tearDown()
    }

    /// The lock of this test: the vault off (the switch of the build), lock/state in the test's folder, the PIN record
    /// of the test's profile.
    private func session(_ objects: OCTSubmanagerObjects?) -> LockSession {
        let state = LockStateStore(recordURL: folder.appendingPathComponent("state"), copy: copy,
                                   signer: LockTriesTests.signer(9), eraseOn: false)
        return LockSession(vaultURL: folder.appendingPathComponent("vault.bin"), state: state,
                           primitives: SodiumLockPrimitives(), binding: EnclaveSessionBinding(),
                           clock: DeviceLockClock(), oldPin: ProfileOldPin(objects: objects), vaultOn: false)
    }

    private func setPin(_ pin: String?) {
        let settings = objects.getProfileSettings()
        settings.unlockPinCode = pin
        objects.saveProfileSettings(settings)
    }

    private func makeLock() -> PinAuthorizationCoordinator {
        let lock = PinAuthorizationCoordinator(submanagerObjects: objects, lockOnStartup: false)
        lock.makeSession = { [unowned self] objects in self.session(objects) }
        coordinators.append(lock)
        return lock
    }

    /// The lock of the tests of a new recovery key: the vault on, in its own folder (`lockFolder`), lock/state beside
    /// it, the binding, the clock and the primitives of the test, a small KDF.
    private func vaultSession() -> LockSession {
        let state = LockStateStore(recordURL: folder.appendingPathComponent("vault-state"), copy: copy,
                                   signer: LockTriesTests.signer(9), eraseOn: false)
        return LockSession(vaultURL: vaultURL, state: state, primitives: primitives, binding: binding,
                           clock: clock, oldPin: LockNoOldPin(), vaultOn: true, passes: 1, memoryKiB: 64)
    }

    /// The vault, where there is one, read-only in a read-only folder, so that no way of writing it takes (refuse), or
    /// both as they were.
    private func refuseWrites(_ refuse: Bool) throws {
        let files = FileManager.default
        if files.fileExists(atPath: vaultURL.path) {
            try files.setAttributes([.posixPermissions: refuse ? 0o444 : 0o644], ofItemAtPath: vaultURL.path)
        }
        try files.setAttributes([.posixPermissions: refuse ? 0o555 : 0o755], ofItemAtPath: lockFolder.path)
    }

    /// `vaultPin` typed once at `page`, a new PIN's page of `sheet`; the page that asks it again.
    private func pinTypedOnce(at page: EnterPinController, in sheet: UINavigationController,
                              of flow: AirLockSettingsFlow) throws -> EnterPinController {
        flow.enterPinController(page, successWithPin: Self.vaultPin)
        let again = try XCTUnwrap(sheet.viewControllers.first as? EnterPinController, "no repetition asked")
        XCTAssertFalse(again === page, "the new PIN was not asked twice")
        return again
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

    /// Settings kept by a build before this one: only the keys it wrote.
    private func settingsOfABuildBefore(timeout: String?) -> ProfileSettings {
        let data = NSMutableData()
        let archiver = NSKeyedArchiver(forWritingWith: data)
        archiver.encode("1234", forKey: "UnlockPinCodeKey")
        archiver.encode(false, forKey: "UseTouchIDKey")
        if let timeout = timeout {
            archiver.encode(timeout, forKey: "LockTimeoutKey")
        }
        archiver.finishEncoding()
        let unarchiver = NSKeyedUnarchiver(forReadingWith: data as Data)
        let settings = ProfileSettings(coder: unarchiver)
        unarchiver.finishDecoding()
        return settings
    }

    // MARK: The intervals

    /// Immediately, 1, 5, 15, 30 minutes, 1 hour: the list every client offers, each with words of its own, each
    /// counted by either clock.
    func testTheIntervalsAreTheListOfEveryClient() {
        XCTAssertEqual(AirLockTimeoutText.all, [.Immediately, .Minute1, .Minute5, .Minute15, .Minute30, .Hour1])
        let titles = AirLockTimeoutText.all.map { AirLockTimeoutText.title($0) }
        XCTAssertEqual(Set(titles).count, titles.count, "\(titles)")
        XCTAssertFalse(titles.contains { $0.hasPrefix("air_security_lock") }, "a title without words: \(titles)")
        let left = PinLockMoment(continuous: 1_000, wall: 1_800_000_000)
        let seconds: [(ProfileSettings.LockTimeout, TimeInterval)] = [(.Minute1, 60), (.Minute5, 300), (.Minute15, 900),
                                                                      (.Minute30, 1_800), (.Hour1, 3_600)]
        for (timeout, interval) in seconds {
            let atItsEnd = PinLockMoment(continuous: left.continuous + interval, wall: left.wall + interval)
            XCTAssertFalse(PinLockMoment.hasIntervalPassed(timeout, since: left, now: atItsEnd), "\(interval) s")
            let pastBySleep = PinLockMoment(continuous: left.continuous + interval + 1, wall: left.wall)
            XCTAssertTrue(PinLockMoment.hasIntervalPassed(timeout, since: left, now: pastBySleep), "\(interval) s")
            let pastByWall = PinLockMoment(continuous: left.continuous, wall: left.wall + interval + 1)
            XCTAssertTrue(PinLockMoment.hasIntervalPassed(timeout, since: left, now: pastByWall), "\(interval) s")
        }
        XCTAssertTrue(PinLockMoment.hasIntervalPassed(.Immediately, since: left, now: left))
    }

    /// An install that has a lock keeps its interval; 30 seconds and 2 minutes, which the list lacks, become the next
    /// shorter one (F16), so the lock never comes later than the person chose. Something unknown locks at once.
    func testTheIntervalsOfTheBuildsBeforeBecomeTheNextShorterOne() {
        let kept: [(String?, ProfileSettings.LockTimeout, Bool)] = [
            ("Seconds30", .Immediately, true), ("Minute2", .Minute1, true), ("Minute1", .Minute1, true),
            ("Minute5", .Minute5, true), ("Immediately", .Immediately, false), (nil, .Immediately, false),
            ("Fortnight", .Immediately, true)]
        for (raw, timeout, chosen) in kept {
            let settings = settingsOfABuildBefore(timeout: raw)
            XCTAssertEqual(settings.lockTimeout, timeout, raw ?? "nothing kept")
            // An interval other than the default was the person's own.
            XCTAssertEqual(settings.lockTimeoutChosen, chosen, raw ?? "nothing kept")
            XCTAssertEqual(settings.unlockPinCode, "1234")
        }
    }

    /// A lock turned on for the first time locks after 1 minute; an interval the person picked stays, and is kept as
    /// picked by the profile.
    func testAFirstLockLocksAfterAMinuteAndAPickedIntervalStays() {
        let first = ProfileSettings()
        XCTAssertFalse(first.lockTimeoutChosen)
        first.lockTurnedOn()
        XCTAssertEqual(first.lockTimeout, .Minute1)

        let picked = ProfileSettings()
        picked.lockTimeout = .Minute30
        picked.lockTimeoutChosen = true
        objects.saveProfileSettings(picked)
        let again = objects.getProfileSettings()
        XCTAssertTrue(again.lockTimeoutChosen, "the pick was not kept")
        XCTAssertEqual(again.lockTimeout, .Minute30)
        again.lockTurnedOn()
        XCTAssertEqual(again.lockTimeout, .Minute30, "a picked interval was replaced")

        // Picking in the choice marks it as picked.
        let choice = ChangePinTimeoutController(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects)
        choice.loadViewIfNeeded()
        let rows = choice.view.lockTreeViews.compactMap { $0 as? AirChoiceRow }
        XCTAssertEqual(rows.map { $0.accessibilityIdentifier ?? "" },
                       ["Immediately", "Minute1", "Minute5", "Minute15", "Minute30", "Hour1"].map { "air.security.lock." + $0 })
        let settings = ProfileSettings()
        objects.saveProfileSettings(settings)
        rows[3].sendActions(for: .touchUpInside)
        XCTAssertEqual(objects.getProfileSettings().lockTimeout, .Minute15)
        XCTAssertTrue(objects.getProfileSettings().lockTimeoutChosen)
    }

    // MARK: Where the rows are

    /// Privacy has Lock, as every client; it opens the Lock screen.
    func testPrivacyOpensTheLock() throws {
        let privacy = AirPrivacyController()
        var opened = 0
        privacy.onShowLock = { opened += 1 }
        privacy.loadViewIfNeeded()
        let row = try XCTUnwrap(privacy.view.lockTreeViews.compactMap { $0 as? AirSettingRow }
                                    .first { $0.accessibilityIdentifier == "air.settings.privacy.lock" })
        XCTAssertEqual(row.titleLabel.text, String(localized: "air_security_lock"))
        row.sendActions(for: .touchUpInside)
        XCTAssertEqual(opened, 1)
    }

    /// KHANDAQ (Password and PIN, 26.12.2026; DESIGN-spaces.md 13.2): You > Password and PIN has Lock too, in the
    /// words of the row of Privacy and with the lock's glyph, the password's row keeping the key, on a plate of its
    /// own under the password. It opens the same Lock screen, whose rows answer to the flow that came with it; the
    /// screen is not shown here.
    func testPasswordAndPinOpensTheLockToo() throws {
        let theme = ThemeAppearance.resolvedTheme()
        let manager = DetailsManager(objects: objects)
        let navigation = UINavigationController()
        let profile = ProfileTabCoordinator(theme: theme, toxManager: manager, navigationController: navigation)
        let details = ProfileDetailsController(theme: theme, toxManager: manager)
        details.delegate = profile
        navigation.setViewControllers([details], animated: false)
        details.loadViewIfNeeded()
        let rows = details.view.lockTreeViews.compactMap { $0 as? AirSettingRow }
        let password = try XCTUnwrap(rows.first { $0.accessibilityIdentifier == "air.security.password" })
        let lock = try XCTUnwrap(rows.first { $0.accessibilityIdentifier == "air.security.lock_screen" },
                                 "Password and PIN has no row Lock")
        XCTAssertEqual(lock.titleLabel.text, String(localized: "air_security_lock"))
        let glyph = try XCTUnwrap(png(lock.iconView?.image), "the row Lock has no glyph")
        XCTAssertEqual(glyph, png(AirIcon.image("lock")), "the row Lock does not have the lock's glyph")
        XCTAssertEqual(png(password.iconView?.image), png(AirIcon.image("key-round")))
        let sections = details.column.arrangedSubviews
        let passwordAt = try XCTUnwrap(sections.firstIndex { password.isDescendant(of: $0) })
        let lockAt = try XCTUnwrap(sections.firstIndex { lock.isDescendant(of: $0) })
        XCTAssertEqual(lockAt, passwordAt + 1, "the row Lock is not on a plate of its own under the password")

        lock.sendActions(for: .touchUpInside)
        let screen = try XCTUnwrap(navigation.viewControllers.last as? AirLockSettingsController,
                                   "the row Lock opened no Lock screen")
        XCTAssertTrue(screen.delegate is AirLockSettingsFlow, "the rows of the Lock screen answer nobody")
        withExtendedLifetime((manager, profile)) {}
    }

    /// KHANDAQ (Password and PIN, 26.12.2026; DESIGN-spaces.md 13.1): My profile, as the coordinator makes it, reads
    /// what Log out means from the lock of this phone with the PIN record of the profile open now: none without a
    /// lock, and 4 digits for the record of the builds before the vault. The lock is one of the test's own.
    func testMyProfileReadsTheLockWithThePinRecordOfTheProfileOpenNow() throws {
        let navigation = UINavigationController()
        let manager = DetailsManager(objects: objects)
        let profile = ProfileTabCoordinator(theme: ThemeAppearance.resolvedTheme(), toxManager: manager,
                                            navigationController: navigation)
        let lockOfTheTest: (OCTSubmanagerObjects?) -> LockSession = { [unowned self] in self.session($0) }
        profile.makeLockSession = lockOfTheTest
        profile.startWithOptions(nil)
        let you = try XCTUnwrap(navigation.viewControllers.first as? ProfileMainController)
        let lockFormat = you.lockFormat
        XCTAssertNil(lockFormat(), "a format without a lock")
        setPin("1357")
        XCTAssertEqual(lockFormat(), LockVault.formatFour, "My profile does not read the PIN record of the profile")
        withExtendedLifetime((manager, profile)) {}
    }

    /// The Lock screen: Ask for a PIN; Lock timeout with its value only while a lock is on; Change the PIN only with
    /// the vault; the note on the app switcher.
    func testTheLockScreenHoldsTheRowsOfTheLock() throws {
        let screen = AirLockSettingsController(objects: objects, makeSession: { [unowned self] in self.session($0) })
        screen.loadViewIfNeeded()
        let pin = try XCTUnwrap(screen.view.lockTreeViews.compactMap { $0 as? UISwitch }
                                    .first { $0.accessibilityIdentifier == "air.security.pin" })
        XCTAssertFalse(pin.isOn)
        XCTAssertTrue(screen.timeoutRow.isHidden, "a timeout without a lock")
        XCTAssertTrue(screen.changePinRow.isHidden)
        let note = try XCTUnwrap(screen.view.lockTreeViews.compactMap { $0 as? UILabel }
                                     .first { $0.accessibilityIdentifier == "air.security.switcher_note" })
        XCTAssertEqual(note.text, String(localized: "air_lock_switcher_note"))

        setPin("1357")
        let settings = objects.getProfileSettings()
        settings.lockTimeout = .Minute15
        objects.saveProfileSettings(settings)
        screen.refresh()
        XCTAssertTrue(pin.isOn)
        XCTAssertFalse(screen.timeoutRow.isHidden)
        XCTAssertEqual(screen.timeoutRow.titleLabel.text, String(localized: "air_security_lock_timeout"))
        XCTAssertEqual(screen.timeoutRow.valueLabel.text, String(localized: "air_security_lock_15m"))
        // Changing the PIN comes with the vault, off in this build.
        XCTAssertEqual(screen.changePinRow.isHidden, !LockSession.vaultOn)
        // KHANDAQ (redesign v2, C11 `security`): Set PIN with the kit's keypad glyph.
        XCTAssertNotNil(screen.changePinRow.iconView)
    }

    // MARK: Lock by hand

    /// Lock in the header shows only while a lock is on.
    func testLockInTheHeaderShowsOnlyWithALock() {
        let header = AirHeaderView()
        XCTAssertTrue(header.lockButton.isHidden, "Lock without a lock")
        XCTAssertEqual(header.lockButton.accessibilityLabel, String(localized: "air_lock_now"))
        header.setLockShown(true)
        XCTAssertFalse(header.lockButton.isHidden)
        header.setLockShown(false)
        XCTAssertTrue(header.lockButton.isHidden)
    }

    /// Lock by hand raises the lock at once, whatever the interval; without a lock it does nothing.
    func testLockByHandRaisesTheLockOnlyWithALock() {
        let lock = makeLock()
        lock.lockNow()
        XCTAssertTrue(lock.window.isHidden, "a lock came without a PIN")

        setPin("2468")
        let settings = objects.getProfileSettings()
        settings.lockTimeout = .Hour1
        objects.saveProfileSettings(settings)
        NotificationCenter.default.post(name: .khandaqLockNow, object: nil)
        XCTAssertFalse(lock.window.isHidden, "Lock did not raise the lock")
        XCTAssertFalse(lock.showsCallCover)
        if UIApplication.shared.applicationState == .active {
            XCTAssertTrue(lock.window.rootViewController is EnterPinController, "the PIN was not asked")
        }
    }

    /// Lock now on the Lock screen (redesign v2, C11 `security`): the main button of the page only while a lock is on; it
    /// asks for the same Lock by hand as the header.
    func testLockNowOnTheLockScreenShowsOnlyWithALock() {
        let screen = AirLockSettingsController(objects: objects, makeSession: { [unowned self] in self.session($0) })
        screen.loadViewIfNeeded()
        XCTAssertTrue(screen.lockNowSection.isHidden, "Lock now without a lock")
        XCTAssertEqual(screen.lockNowButton.accessibilityLabel, String(localized: "air_lock_now"))
        XCTAssertEqual(screen.lockNowButton.accessibilityIdentifier, "air.security.lock_now")

        setPin("1357")
        screen.refresh()
        XCTAssertFalse(screen.lockNowSection.isHidden, "no Lock now with a lock")
        let asked = expectation(forNotification: .khandaqLockNow, object: nil, handler: nil)
        screen.lockNowButton.sendActions(for: .touchUpInside)
        wait(for: [asked], timeout: 1)
    }

    // MARK: Calls

    /// During a call the PIN is not asked, but the app switcher sees the cover; it goes when the app is back.
    func testDuringACallTheAppSwitcherSeesTheCover() {
        let lock = makeLock()
        lock.preventFromLocking = true
        lock.appWillResignActiveNotification()
        XCTAssertTrue(lock.window.isHidden, "a cover without a lock")

        setPin("2468")
        lock.appWillResignActiveNotification()
        XCTAssertFalse(lock.window.isHidden, "the app switcher saw the call's screen and what is behind it")
        XCTAssertTrue(lock.showsCallCover)
        XCTAssertFalse(lock.window.rootViewController is EnterPinController, "the PIN was asked during a call")
        if UIApplication.shared.applicationState == .active {
            lock.appDidBecomeActiveNotification()
            XCTAssertTrue(lock.window.isHidden, "the cover stayed over the call")
        }
    }

    /// Lock by hand during a call waits for its end, then the lock comes.
    func testLockByHandDuringACallComesWhenTheCallEnds() {
        setPin("2468")
        let lock = makeLock()
        lock.preventFromLocking = true
        lock.lockNow()
        XCTAssertTrue(lock.window.isHidden, "the lock covered the call")
        lock.preventFromLocking = false
        XCTAssertFalse(lock.window.isHidden, "the lock did not come after the call")
        XCTAssertFalse(lock.showsCallCover)
    }

    /// KHANDAQ (task 53, I1): the call screen of a video call that is on, with a made-up picture in picture in place of
    /// the system's (as AirCallPictureLifeTests); the setting and the device are the test's, and the lock it reads is
    /// the lock of the test (AirCallOnTop.lockedForTests nil).
    @available(iOS 15.0, *)
    private func videoCall() throws -> (CallActiveController, MadeUpPictureController) {
        let suite = "AirLockSettingsTests.call"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defaults.removePersistentDomain(forName: suite)
        let savedMake = AirCallPicture.makeController
        var made: [MadeUpPictureController] = []
        AirCallOnTop.defaults = defaults
        AirCallOnTop.systemCanForTests = true
        AirCallOnTop.lockedForTests = nil
        AirCallPicture.makeController = { _, _ in
            let picture = MadeUpPictureController()
            made.append(picture)
            return picture
        }
        addTeardownBlock {
            AirCallPicture.makeController = savedMake
            AirCallOnTop.defaults = .standard
            AirCallOnTop.systemCanForTests = nil
            defaults.removePersistentDomain(forName: suite)
        }
        let controller = CallActiveController(theme: ThemeAppearance.resolvedTheme(), callerName: "Amina")
        _ = controller.view
        controller.state = .active(duration: 4)
        controller.outgoingVideo = true
        return (controller, try XCTUnwrap(made.last, "no picture in picture with the call screen"))
    }

    /// KHANDAQ (task 53, I1; CALL-ON-TOP.md 8.1; DESIGN-spaces.md 9.7): the cover of a call is not the lock up. As the
    /// app leaves the screen during a video call, the call's picture in picture starts by itself under the cover, and
    /// stays while the call's clock ticks (CallCoordinator.activeCallWasUpdated, once a second), the app comes back and
    /// leaves again.
    func testTheCoverOfACallKeepsThePictureInPicture() throws {
        guard #available(iOS 15.0, *) else {
            throw XCTSkip("picture in picture of a call is iOS 15")
        }
        setPin("2468")
        let lock = makeLock()
        lock.preventFromLocking = true
        let (controller, made) = try videoCall()
        XCTAssertTrue(made.startsAutomatically)

        // The app leaves the screen: the lock hears it first, then the call screen.
        lock.appWillResignActiveNotification()
        controller.updatePicture()
        XCTAssertTrue(lock.showsCallCover)
        XCTAssertFalse(AirCallOnTop.locked, "the cover of a call was read as the lock up")
        XCTAssertTrue(made.startsAutomatically, "no picture in picture as the app left the screen during a call")

        made.isActive = true
        for second in 5...8 {
            controller.state = .active(duration: TimeInterval(second))
        }
        XCTAssertEqual(made.stops, 0, "a second of the call took its picture in picture away")
        XCTAssertTrue(made.startsAutomatically)

        // Back in front the cover goes; away again it comes back, and the picture stays.
        if UIApplication.shared.applicationState == .active {
            lock.appDidBecomeActiveNotification()
            XCTAssertTrue(lock.window.isHidden, "the cover stayed over the call")
            controller.updatePicture()
        }
        lock.appWillResignActiveNotification()
        controller.updatePicture()
        controller.state = .active(duration: 9)
        XCTAssertTrue(lock.showsCallCover)
        XCTAssertTrue(made.startsAutomatically)
        XCTAssertEqual(made.stops, 0, "the picture in picture went as the app left the screen again")
    }

    /// KHANDAQ (task 53, I1; CALL-ON-TOP.md 8.1): the lock up keeps the call's picture in picture away, as before. A
    /// lock that came before the call stays up during it: the picture that shows goes, none starts by itself while the
    /// call's clock ticks or the app leaves the screen; past the PIN it starts by itself again.
    func testTheLockUpKeepsThePictureInPictureAway() throws {
        guard #available(iOS 15.0, *) else {
            throw XCTSkip("picture in picture of a call is iOS 15")
        }
        setPin("2468")
        let lock = makeLock()
        let (controller, made) = try videoCall()
        made.isActive = true
        lock.lockNow()
        lock.preventFromLocking = true
        XCTAssertFalse(lock.window.isHidden, "Lock did not raise the lock")
        XCTAssertFalse(lock.showsCallCover)
        XCTAssertTrue(AirCallOnTop.locked, "the lock up was not read as up")
        controller.state = .active(duration: 5)
        XCTAssertEqual(made.stops, 1, "the picture in picture stayed over other apps with the lock up")
        XCTAssertFalse(made.startsAutomatically, "the lock up: nothing of the chats over other apps")
        lock.appWillResignActiveNotification()
        controller.updatePicture()
        XCTAssertFalse(made.startsAutomatically)

        let pinPage = try XCTUnwrap(lock.window.rootViewController as? EnterPinController, "the lock asked for no PIN")
        lock.enterPinController(pinPage, entered: "2468")
        waitUntil("the PIN did not open the lock") { lock.window.isHidden }
        PinAuthorizationCoordinator.work.sync {}
        XCTAssertFalse(AirCallOnTop.locked)
        controller.state = .active(duration: 6)
        XCTAssertTrue(made.startsAutomatically, "past the PIN the picture in picture did not come back")
    }

    /// KHANDAQ (task 53, I1): a lock that left its session (a switch of spaces, a restart of the network) keeps nothing
    /// away, whatever it was: its window went with it.
    func testALockThatLeftKeepsNoPictureInPictureAway() {
        AirCallOnTop.lockedForTests = nil
        setPin("2468")
        let lock = makeLock()
        lock.lockNow()
        XCTAssertTrue(AirCallOnTop.locked, "the lock up was not read as up")
        lock.leave()
        XCTAssertTrue(lock.window.isHidden)
        XCTAssertFalse(AirCallOnTop.locked, "a lock that left was read as up")
    }

    // MARK: What stands behind the lock

    /// KHANDAQ (redesign v2, MED-29; docs/CHAT-GALLERY.md section 7, item 2): the lock says when it asks for the PIN,
    /// by hand or once its interval passed, so that the gallery of a chat and what it opened close under the cover.
    /// The cover of a call and the app leaving the screen within the interval say nothing; a lock that asks already
    /// says nothing again.
    func testTheLockSaysWhenItAsksAndNeverForACover() throws {
        guard UIApplication.shared.applicationState == .active else {
            throw XCTSkip("the lock asks only with the app in front")
        }
        var engaged = 0
        let observer = NotificationCenter.default.addObserver(forName: .khandaqLockDidEngage, object: nil,
                                                              queue: nil) { _ in engaged += 1 }
        defer {
            NotificationCenter.default.removeObserver(observer)
        }
        setPin("2468")
        let settings = objects.getProfileSettings()
        settings.lockTimeout = .Minute5
        objects.saveProfileSettings(settings)
        var now = PinLockMoment(continuous: 1_000, wall: 1_800_000_000)

        // A call: its cover, and Lock by hand during it, which waits for its end.
        let lock = makeLock()
        lock.clock = { now }
        lock.preventFromLocking = true
        lock.appWillResignActiveNotification()
        XCTAssertTrue(lock.showsCallCover)
        lock.appDidBecomeActiveNotification()
        lock.lockNow()
        XCTAssertEqual(engaged, 0, "the cover of a call closed what stands behind the lock")
        lock.preventFromLocking = false
        XCTAssertTrue(lock.window.rootViewController is EnterPinController, "the lock did not come after the call")
        XCTAssertEqual(engaged, 1, "the lock that came after the call said nothing")

        // Away a minute of the five: back without the PIN, and nothing closed.
        let second = makeLock()
        second.clock = { now }
        second.appWillResignActiveNotification()
        XCTAssertFalse(second.window.isHidden, "the app switcher saw the app")
        now = PinLockMoment(continuous: now.continuous + 60, wall: now.wall + 60)
        second.appDidBecomeActiveNotification()
        XCTAssertTrue(second.window.isHidden, "the PIN was asked within the interval")
        XCTAssertEqual(engaged, 1, "leaving the screen within the interval closed what stands behind the lock")

        // Away past the interval: the PIN is asked, and the lock says so once.
        second.appWillResignActiveNotification()
        now = PinLockMoment(continuous: now.continuous + 301, wall: now.wall + 301)
        second.appDidBecomeActiveNotification()
        XCTAssertTrue(second.window.rootViewController is EnterPinController, "the PIN was not asked")
        XCTAssertEqual(engaged, 2, "the lock that asked after its interval said nothing")
        second.appDidBecomeActiveNotification()
        XCTAssertEqual(engaged, 2, "a lock that asks already said it again")
    }

    // MARK: A new recovery key

    /// KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 11): New recovery key with its write refused: nothing is
    /// written, the sheet says so at the PIN in force, and its right answer tries the key once more, as on Android.
    /// Before, the first answer took the new key away, so the next one opened New PIN, a change of the PIN, and no key
    /// came.
    func testANewKeyNotWrittenIsTriedAgainByThePinInForce() throws {
        let lock = vaultSession()
        let main = try XCTUnwrap(lock.make(Self.vaultPin, format: LockVault.formatSix))
        let before = try XCTUnwrap(lock.newRecoveryKey(main))
        let screen = AirLockSettingsController(objects: objects,
                                               makeSession: { [unowned self] _ in self.vaultSession() })
        let navigation = UINavigationController(rootViewController: screen)
        let window = UIWindow(frame: UIScreen.main.bounds)
        window.rootViewController = navigation
        window.isHidden = false
        windows.append(window)
        let flow = AirLockSettingsFlow(theme: ThemeAppearance.resolvedTheme(), objects: objects,
                                       navigationController: navigation,
                                       makeSession: { [unowned self] _ in self.vaultSession() })
        screen.delegate = flow

        flow.airLockSettingsNewRecoveryKey(screen)
        waitUntil("the PIN in force asked") {
            (navigation.presentedViewController as? UINavigationController)?.viewControllers.first is EnterPinController
        }
        let sheet = try XCTUnwrap(navigation.presentedViewController as? UINavigationController)
        let current = try XCTUnwrap(sheet.viewControllers.first as? EnterPinController)
        XCTAssertEqual(current.topText, String(localized: "air_lock_current_pin"))

        // The vault and its folder take no write: the write of the new key is refused.
        let vault = try Data(contentsOf: vaultURL)
        try refuseWrites(true)
        flow.enterPinController(current, entered: Self.vaultPin)
        waitUntil("the write refused") { current.descriptionText == String(localized: "air_lock_not_written") }
        try refuseWrites(false)
        XCTAssertTrue(sheet.viewControllers.first === current, "the sheet left the PIN in force")
        XCTAssertEqual(try Data(contentsOf: vaultURL), vault, "the lock changed")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(before))?.sk, main.sk, "the key the person has went")

        // The PIN in force again: the key is tried once more, and New PIN does not come.
        flow.enterPinController(current, entered: Self.vaultPin)
        waitUntil("the PIN in force answered again") {
            let first = (navigation.presentedViewController as? UINavigationController)?.viewControllers.first
            return first is AirRecoveryKeyController || (first is EnterPinController && first !== current)
        }
        let shown = (navigation.presentedViewController as? UINavigationController)?.viewControllers.first
        XCTAssertFalse(shown is EnterPinController, "the PIN in force opened New PIN, a change of the PIN")
        let page = try XCTUnwrap(shown as? AirRecoveryKeyController, "no new key")
        page.loadViewIfNeeded()
        let text = try XCTUnwrap(page.view.lockTreeViews.compactMap { $0 as? UILabel }
                                     .first { $0.accessibilityIdentifier == "air.lock.recovery.key" }?.text)
        XCTAssertEqual(lock.attempt(Self.vaultPin).opened?.sk, main.sk, "the PIN in force changed")
        XCTAssertEqual(lock.recover(text)?.sk, main.sk, "the new key opens another space or none")
        XCTAssertNil(lock.recover(LockVault.recoveryText(before)), "the key before still opens")
    }

    /// KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 11): a new lock and its recovery key are one write, as on
    /// Android. The write that carries the key refused, no lock is on, and Set a PIN says nothing was written; typed
    /// again, the lock comes with its key shown, which opens what the PIN opens. Before, the lock was written first and
    /// its key after: the key refused, the lock stayed on without one, and the sheet closed without a word.
    func testANewLockComesWithItsKeyOrNotAtAll() throws {
        // The vault's folder, empty, which can then refuse a write.
        try FileManager.default.createDirectory(at: lockFolder, withIntermediateDirectories: true, attributes: nil)
        let screen = AirLockSettingsController(objects: objects,
                                               makeSession: { [unowned self] _ in self.vaultSession() })
        let navigation = UINavigationController(rootViewController: screen)
        let window = UIWindow(frame: UIScreen.main.bounds)
        window.rootViewController = navigation
        window.isHidden = false
        windows.append(window)
        let flow = AirLockSettingsFlow(theme: ThemeAppearance.resolvedTheme(), objects: objects,
                                       navigationController: navigation,
                                       makeSession: { [unowned self] _ in self.vaultSession() })
        screen.delegate = flow

        flow.airLockSettingsSetPin(screen)
        // Up in full: the sheet the write closes is one that came up already.
        waitUntil("Set a PIN shown") {
            guard let shown = navigation.presentedViewController as? UINavigationController else {
                return false
            }
            return !shown.isBeingPresented && shown.viewIfLoaded?.window != nil
                && shown.viewControllers.first is EnterPinController
        }
        let sheet = try XCTUnwrap(navigation.presentedViewController as? UINavigationController)
        let newPin = try XCTUnwrap(sheet.viewControllers.first as? EnterPinController)
        XCTAssertEqual(newPin.topText, String(localized: "pin_set"))
        let repetition = try pinTypedOnce(at: newPin, in: sheet, of: flow)

        // From the moment the key's slot is sealed, the vault's folder takes no write: the write that carries the key
        // is refused.
        primitives.beforeRecoverySeal = { [unowned self] in
            _ = try? self.refuseWrites(true)
        }
        flow.enterPinController(repetition, successWithPin: Self.vaultPin)
        waitUntil("the write answered") {
            guard let shown = navigation.presentedViewController as? UINavigationController else {
                return true
            }
            let first = shown.viewControllers.first
            return first is AirRecoveryKeyController || (first is EnterPinController && first !== repetition)
        }
        try refuseWrites(false)
        XCTAssertFalse(vaultSession().hasLock, "the lock was turned on without its key")
        let after = (navigation.presentedViewController as? UINavigationController)?.viewControllers.first
        let asked = try XCTUnwrap(after as? EnterPinController, "the sheet closed without a word")
        XCTAssertEqual(asked.topText, String(localized: "pin_set"))
        XCTAssertEqual(asked.descriptionText, String(localized: "air_lock_not_written"))

        // Typed again, the writes back: the lock comes with its key shown, which opens what the PIN opens.
        let again = try pinTypedOnce(at: asked, in: sheet, of: flow)
        flow.enterPinController(again, successWithPin: Self.vaultPin)
        waitUntil("the key shown") {
            let first = (navigation.presentedViewController as? UINavigationController)?.viewControllers.first
            return first is AirRecoveryKeyController
        }
        let shownKey = (navigation.presentedViewController as? UINavigationController)?.viewControllers.first
        let page = try XCTUnwrap(shownKey as? AirRecoveryKeyController)
        page.loadViewIfNeeded()
        let text = try XCTUnwrap(page.view.lockTreeViews.compactMap { $0 as? UILabel }
                                     .first { $0.accessibilityIdentifier == "air.lock.recovery.key" }?.text)
        let lock = vaultSession()
        let opened = try XCTUnwrap(lock.attempt(Self.vaultPin).opened, "the PIN opens no lock")
        XCTAssertEqual(lock.recover(text)?.sk, opened.sk, "the key shown opens another space or none")
    }

    // MARK: The words

    /// KHANDAQ (follow-ups 09.12; docs/DESIGN-spaces.md 11, 14): since the way back, Privacy > Lock and the sheet of a
    /// new PIN say nothing untrue. A recovery key opens a forgotten PIN, so neither note says a PIN cannot be
    /// recovered; and a lock made from the PIN of a build before the vault has no key (LockSession makes its vault
    /// with none), so the words under New recovery key do not say the person has one. They are Android's and the
    /// desktop's words.
    func testTheLockWordsNeitherDenyRecoveryNorPresumeAKey() throws {
        XCTAssertTrue(LockSession.lockVault)
        let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                                  forLocalization: "en"))
        let table = try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String])
        for key in ["air_security_pin_note", "air_pin_set_note"] {
            let words = try XCTUnwrap(table[key], key)
            XCTAssertFalse(words.contains("cannot be recovered"), "\(key): \(words)")
        }
        let detail = try XCTUnwrap(table["air_lock_new_recovery_detail"])
        XCTAssertFalse(detail.contains("you have now"), detail)
        XCTAssertEqual(detail, "Any earlier key will open nothing.")
    }

    /// The PNG bytes of an image, to compare two glyphs.
    private func png(_ image: UIImage?) -> Data? {
        return image.flatMap { UIImagePNGRepresentation($0) }
    }
}

private extension UIView {
    /// Every view under this one, depth first.
    var lockTreeViews: [UIView] {
        return subviews.flatMap { [$0] + $0.lockTreeViews }
    }
}

/// The manager of the profile of Password and PIN: nothing of it runs; its objects are the test's own database.
private final class DetailsManager: NSObject, OCTManager {
    var bootstrap: OCTSubmanagerBootstrap = OCTSubmanagerBootstrapMock()
    var calls: OCTSubmanagerCalls = OCTSubmanagerCallsMock()
    var chats: OCTSubmanagerChats = OCTSubmanagerChatsMock()
    var files: OCTSubmanagerFiles = OCTSubmanagerFilesMock()
    var friends: OCTSubmanagerFriends = OCTSubmanagerFriendsMock()
    var groups: OCTSubmanagerGroups = OCTSubmanagerGroupsMock()
    var objects: OCTSubmanagerObjects
    var user: OCTSubmanagerUser = OCTSubmanagerUserMock()

    init(objects: OCTSubmanagerObjects) {
        self.objects = objects
        super.init()
    }

    func configuration() -> OCTManagerConfiguration {
        return OCTManagerConfiguration()
    }

    func exportToxSaveFile() throws -> String {
        return ""
    }

    func changeEncryptPassword(_ newPassword: String, oldPassword: String) -> Bool {
        return false
    }

    func isManagerEncrypted(withPassword password: String) -> Bool {
        return false
    }

    func setIdleIteration(allowed: Bool) {}
    func holdToxcorePace() {}
}
