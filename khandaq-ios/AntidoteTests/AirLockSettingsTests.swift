// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I4; docs/DESIGN-spaces.md 13.1, 13.2, 14, 9.7): Settings > Privacy > Lock, as Android's
 AirLockSettingsTest. The intervals are the list of every client, and the two iOS had that the list lacks are read as
 the next shorter one; a first lock locks after 1 minute and a picked interval stays; the rows live in Privacy > Lock;
 Lock by hand raises the lock only when there is one; during a call the app switcher sees the cover and the PIN waits
 for the call's end. The lock runs on a folder of its own with a profile in a Realm of its own, never the app's.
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

    private var folder: URL!
    private var objects: OCTSubmanagerObjectsMock!
    private var copy: MemoryCopy!
    private var coordinators: [PinAuthorizationCoordinator] = []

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
    }

    override func tearDown() {
        for lock in coordinators {
            lock.window.isHidden = true
            lock.window.rootViewController = nil
        }
        coordinators = []
        objects = nil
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
}

private extension UIView {
    /// Every view under this one, depth first.
    var lockTreeViews: [UIView] {
        return subviews.flatMap { [$0] + $0.lockTreeViews }
    }
}
