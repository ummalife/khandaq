// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I11; docs/DESIGN-spaces.md 5.5, 11, 13.3, 14): the way back from a forgotten PIN on iOS, and Erase
 everything. A recovery key opens its space without Argon2id and without the binding, also once the binding's key is
 gone; a new one makes the one before open nothing; a change of the PIN or of the level keeps it; it counts as a right
 PIN. Forgot PIN stands on the lock, and on the start of a profile at level 2. Erase everything takes the lock first,
 then every profile with its keys, and the marker last; a start that finds the marker finishes it.

 Folders, a software binding and a Keychain of the tests' own: nothing here reaches the app the tests run in.
 */
final class LockRecoveryTests: XCTestCase {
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
        var keys: [String: String] = [:]

        override var toxPasswordForActiveAccount: String? {
            get { return password }
            set { password = newValue }
        }

        override func deviceKey(forIdentifier identifier: String) -> String? {
            return keys[identifier]
        }

        override func setDeviceKey(_ key: String?, forIdentifier identifier: String) -> Bool {
            keys[identifier] = key
            return true
        }
    }

    private var folder: URL!
    private var binding: TestBinding!
    private var clock: TestClock!
    private var copy: MemoryCopy!

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("recovery-\(UUID().uuidString)",
                                                                                isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        binding = TestBinding()
        clock = TestClock()
        copy = MemoryCopy()
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: folder)
        super.tearDown()
    }

    /// KHANDAQ (redesign v2, C01): the recovery key is shown in the kit's ID card, its words read as before, under the
    /// small tile of a secret; Erase everything stands under the kit's hero with its red bin.
    func testTheRecoveryKeyAndEraseTakeTheKitsPieces() throws {
        func views(_ root: UIView) -> [UIView] {
            return root.subviews + root.subviews.flatMap { views($0) }
        }
        let recovery = AirRecoveryKeyController(recoveryKey: Data(repeating: 0x5A, count: LockVault.recoveryKeySize))
        recovery.loadViewIfNeeded()
        let all = views(recovery.view)
        let key = try XCTUnwrap(all.first { $0.accessibilityIdentifier == "air.lock.recovery.key" } as? UILabel)
        let text = LockVault.recoveryText(Data(repeating: 0x5A, count: LockVault.recoveryKeySize))
        XCTAssertEqual(key.text, text.replacingOccurrences(of: "-", with: " "))
        XCTAssertEqual(key.accessibilityLabel, String(localized: "air_lock_recovery_title"))
        var card: UIView? = key
        while let next = card, !(next is AirIdCard) {
            card = next.superview
        }
        XCTAssertNotNil(card, "the key is not in the kit's ID card")
        XCTAssertTrue(all.contains { $0 is AirHeroTile })
        XCTAssertTrue(all.contains { $0.accessibilityIdentifier == "air.lock.recovery.kept" })

        let erase = AirEraseController()
        erase.loadViewIfNeeded()
        let tile = try XCTUnwrap(views(erase.view).compactMap { $0 as? AirHeroTile }.first)
        XCTAssertEqual(tile.iconView.tintColor, KQColor.danger)
        let button = try XCTUnwrap(views(erase.view).first { $0.accessibilityIdentifier == "air.lock.erase.button" } as? AirButton)
        XCTAssertEqual(button.backgroundColor, KQColor.danger)
    }

    private func session() -> LockSession {
        let state = LockStateStore(recordURL: folder.appendingPathComponent("support/lock/state"), copy: copy,
                                   signer: LockTriesTests.signer(4), eraseOn: false)
        return LockSession(vaultURL: folder.appendingPathComponent("support/lock/vault.bin"), state: state,
                           primitives: SodiumLockPrimitives(), binding: binding, clock: clock,
                           oldPin: LockNoOldPin(), vaultOn: true, passes: 1, memoryKiB: 64)
    }

    // MARK: The recovery key

    /// A recovery key opens its space, as its text is written, also once the binding's key is gone; a typo of the
    /// text is forgiven as 11 says, another key opens nothing.
    func testARecoveryKeyOpensItsSpaceWithoutTheBinding() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        XCTAssertEqual(key.count, LockVault.recoveryKeySize)
        let text = LockVault.recoveryText(key)
        XCTAssertEqual(text.filter { $0 != "-" }.count, LockVault.recoveryTextChars)
        binding.key = nil
        XCTAssertTrue(lock.attempt("246813").noAnswer, "the PIN opened without the binding")
        let opened = try XCTUnwrap(lock.recover(text.lowercased().replacingOccurrences(of: "-", with: " ")))
        XCTAssertEqual(opened.index, 0)
        XCTAssertEqual(opened.sk, main.sk)
        XCTAssertNil(lock.recover(LockVault.recoveryText(Data(repeating: 3, count: 16))))
        XCTAssertNil(lock.recover("not a key at all"))
    }

    /// A new recovery key makes the one before open nothing; the PIN still opens; a change of the PIN and of the level
    /// keeps the key.
    func testANewKeyReplacesTheOldAndChangesKeepIt() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        let first = try XCTUnwrap(lock.newRecoveryKey(main))
        let second = try XCTUnwrap(lock.newRecoveryKey(main))
        XCTAssertNil(lock.recover(LockVault.recoveryText(first)), "the key before still opened")
        XCTAssertNotNil(lock.recover(LockVault.recoveryText(second)))
        XCTAssertTrue(lock.attempt("246813").right, "a new key took the PIN away")
        XCTAssertTrue(lock.changePin(main, to: "975318"))
        XCTAssertNotNil(lock.recover(LockVault.recoveryText(second)), "a change of the PIN lost the key")
        let changed = try XCTUnwrap(lock.attempt("975318").opened)
        XCTAssertTrue(lock.setLevel(changed, typed: "975318", level: 2))
        XCTAssertNotNil(lock.recover(LockVault.recoveryText(second)), "a change of the level lost the key")
    }

    /// The key opens what a new PIN is then set for, under the same space key; a recovery counts as a right PIN.
    func testAfterTheKeyANewPinIsSetForTheSameSpace() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw".utf8)))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        for _ in 0..<4 {
            _ = lock.attempt("000001")
            clock.monotonic += 1
        }
        let opened = try XCTUnwrap(lock.recover(LockVault.recoveryText(key)))
        XCTAssertEqual(lock.attempt("000001").wait, 0, "a recovery did not start the count again")
        XCTAssertTrue(lock.setPinAfterRecovery(opened, to: "864213"))
        let reopened = try XCTUnwrap(lock.attempt("864213").opened)
        XCTAssertEqual(reopened.sk, main.sk)
        XCTAssertEqual(lock.profileSecret(reopened), Data("pw".utf8), "level 2 lost its key.bin")
    }

    // MARK: Forgot PIN

    /// The lock offers Forgot PIN with the vault.
    func testTheLockOffersForgotPin() throws {
        let lock = session()
        _ = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        let realmManagerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        let realmManager = try XCTUnwrap(unsafeBitCast(realmManagerClass, to: OCTRealmManager.Type.self)
            .init(databaseFileURL: folder.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        let coordinator = PinAuthorizationCoordinator(submanagerObjects: objects, lockOnStartup: false)
        coordinator.makeSession = { [unowned self] _ in self.session() }
        coordinator.biometricsUsable = { false }
        defer {
            coordinator.window.isHidden = true
            coordinator.window.rootViewController = nil
        }
        coordinator.lockNow()
        let controller = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController)
        controller.loadViewIfNeeded()
        XCTAssertNotNil(controller.onForgot, "no Forgot PIN at the lock")
        let button = controller.view.lockRecoveryViews.compactMap { $0 as? UIButton }
            .first { $0.accessibilityIdentifier == "air.pin.forgot" }
        XCTAssertEqual(button?.isHidden, false)
        XCTAssertEqual(button?.title(for: .normal), String(localized: "air_lock_forgot"))
    }

    // MARK: Forgot PIN at the start of a profile at level 2

    private func waitUntil(_ what: String, timeout: TimeInterval = 15, _ condition: @escaping () -> Bool) {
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

    /// The start of a profile at level 2 has a lock screen of its own; Forgot PIN stands there too, or a forgotten PIN
    /// would leave nothing but deleting the app.
    func testTheLevelTwoStartOffersForgotPin() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw".utf8)))
        let window = UIWindow(frame: UIScreen.main.bounds)
        let start = LevelTwoStartCoordinator(window: window, session: lock) { _ in }
        defer {
            window.isHidden = true
            window.rootViewController = nil
        }
        start.startWithOptions(nil)
        let controller = try XCTUnwrap(window.rootViewController as? EnterPinController)
        controller.loadViewIfNeeded()
        XCTAssertNotNil(controller.onForgot, "no Forgot PIN at the start")
        let button = controller.view.lockRecoveryViews.compactMap { $0 as? UIButton }
            .first { $0.accessibilityIdentifier == "air.pin.forgot" }
        XCTAssertEqual(button?.isHidden, false)
    }

    /// At the start a recovery key opens its slot; a new PIN typed twice is written and a new key shown; then the
    /// secret of key.bin is held and the start goes on. The new PIN opens the same space; the key before opens nothing.
    func testAtTheStartAKeyAndANewPinOpenTheProfile() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        let window = UIWindow(frame: UIScreen.main.bounds)
        var opened = 0
        let start = LevelTwoStartCoordinator(window: window, session: lock) { _ in
            opened += 1
        }
        defer {
            LockLevelTwo.drop()
            window.isHidden = true
            window.rootViewController = nil
        }
        start.startWithOptions(nil)
        let pad = try XCTUnwrap(window.rootViewController as? EnterPinController)
        var shown: Data?
        start.forgotFlow.showKey = { key, _, done in
            shown = key
            done()
        }

        start.forgotFlow.useRecoveryKey("not a key at all", over: pad)
        waitUntil("refused") { pad.descriptionText == String(localized: "air_lock_not_recovery") }
        XCTAssertTrue(window.rootViewController === pad, "a wrong key left the lock")

        start.forgotFlow.useRecoveryKey(LockVault.recoveryText(key), over: pad)
        waitUntil("the new PIN asked") { window.rootViewController !== pad }
        let first = try XCTUnwrap(window.rootViewController as? EnterPinController)
        start.forgotFlow.enterPinController(first, successWithPin: "864213")
        let again = try XCTUnwrap(window.rootViewController as? EnterPinController)
        XCTAssertFalse(again === first, "the new PIN was not asked twice")
        XCTAssertEqual(opened, 0, "the start went on before the new PIN")
        start.forgotFlow.enterPinController(again, successWithPin: "864213")
        waitUntil("opened") { opened > 0 }

        XCTAssertEqual(opened, 1)
        XCTAssertEqual(LockLevelTwo.heldPassword, "pw-of-the-profile", "the secret of key.bin was not held")
        let newKey = try XCTUnwrap(shown, "no new recovery key was shown")
        XCTAssertNotEqual(newKey, key)
        XCTAssertNil(lock.recover(LockVault.recoveryText(key)), "the key before still opened")
        XCTAssertNotNil(lock.recover(LockVault.recoveryText(newKey)))
        let reopened = try XCTUnwrap(lock.attempt("864213").opened, "the new PIN did not open")
        XCTAssertEqual(reopened.sk, main.sk)
        XCTAssertFalse(lock.attempt("246813").right, "the PIN before still opened")
    }

    /// At the start the password is checked against the profile's save, as nothing of the profile is open: the right
    /// one is taken; a wrong one, an empty one and a save without a password are not.
    func testAtTheStartThePasswordIsCheckedAgainstTheSave() throws {
        let profile = folder.appendingPathComponent("documents/saves/Amina", isDirectory: true)
        try FileManager.default.createDirectory(at: profile, withIntermediateDirectories: true, attributes: nil)
        let configuration = try XCTUnwrap(OCTManagerConfiguration.configurationWithBaseDirectory(profile.path))
        let saveURL = URL(fileURLWithPath: configuration.fileStorage.pathForToxSaveFile)
        let plain = Data((0..<300).map { UInt8($0 % 251) })
        try OCTToxEncryptSave.encryptData(plain, withPassphrase: "pw-of-the-profile").write(to: saveURL)

        XCTAssertTrue(LockLevelTwo.passwordOpensSave("pw-of-the-profile", profilePath: profile.path))
        XCTAssertFalse(LockLevelTwo.passwordOpensSave("pw-of-another", profilePath: profile.path))
        XCTAssertFalse(LockLevelTwo.passwordOpensSave("", profilePath: profile.path))
        try plain.write(to: saveURL)
        XCTAssertFalse(LockLevelTwo.passwordOpensSave("pw-of-the-profile", profilePath: profile.path),
                       "a save without a password took one")
    }

    // MARK: Erase everything

    private func erase(_ keychain: KeychainManager) -> LockErase {
        return LockErase(documents: folder.appendingPathComponent("documents"),
                         support: folder.appendingPathComponent("support"),
                         caches: folder.appendingPathComponent("caches"),
                         temporary: folder.appendingPathComponent("tmp"), shared: folder.appendingPathComponent("group"),
                         defaultsDomain: nil, keychain: keychain, resetsPush: false)
    }

    /// The lock first, from the marker on: then every profile with the key it kept, the stored password, the app's
    /// data, caches and the share inbox, and the marker last. A start that finds the marker finishes again.
    func testEraseEverythingTakesTheLockFirstAndEverythingAfter() throws {
        let manager = FileManager.default
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw".utf8)))
        let profile = folder.appendingPathComponent("documents/saves/Amina", isDirectory: true)
        try manager.createDirectory(at: profile, withIntermediateDirectories: true, attributes: nil)
        try Data("tox".utf8).write(to: profile.appendingPathComponent("save.tox"))
        try Data("device-1".utf8).write(to: ProfileDeviceKey.markerURL(profilePath: profile.path))
        for other in ["caches/c.bin", "tmp/t.bin", "group/inbox.json", "support/emoji.bin"] {
            let url = folder.appendingPathComponent(other)
            try manager.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true,
                                        attributes: nil)
            try Data([1]).write(to: url)
        }
        let keychain = MemoryKeychain()
        keychain.password = "pw"
        keychain.keys["device-1"] = "k"
        let eraser = erase(keychain)

        XCTAssertTrue(eraser.begin(lock))
        XCTAssertTrue(eraser.pending)
        XCTAssertFalse(lock.hasLock, "the lock outlived the start of the erase")
        XCTAssertFalse(manager.fileExists(atPath: lock.keyURL.path))
        XCTAssertTrue(manager.fileExists(atPath: profile.path), "the profiles went before the lock")

        XCTAssertTrue(eraser.finish())
        XCTAssertFalse(eraser.pending, "the marker stayed")
        XCTAssertFalse(manager.fileExists(atPath: profile.path))
        XCTAssertNil(keychain.password)
        XCTAssertNil(keychain.keys["device-1"], "the key of a profile without a password stayed")
        for other in ["caches/c.bin", "tmp/t.bin", "group/inbox.json", "support/emoji.bin"] {
            XCTAssertFalse(manager.fileExists(atPath: folder.appendingPathComponent(other).path), other)
        }
    }
}

private extension UIView {
    var lockRecoveryViews: [UIView] {
        return subviews.flatMap { [$0] + $0.lockRecoveryViews }
    }
}
