// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I7; docs/DESIGN-spaces.md 5.1, 5.6): level 2 of the main space on iOS, as Android's LockLevelTwoTest
 and LockLevelTwoStorageTest. The level is sealed in the main slot under the PIN in force only, and a change of the PIN
 keeps it; key.bin opens with the main space's SK and nothing else, and goes with the lock; at level 2 no device copy of
 the secret is left, the way back writes them and keeps key.bin until they read back; the start waits for the PIN only
 for the profile at level 2.

 Everything runs on folders of its own, with a software binding and a Keychain in memory: nothing here reaches the
 profile, the lock or the Keychain of the app the tests run in.
 */
final class LockLevelTwoTests: XCTestCase {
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

    /// The Keychain of automatic sign-in, in memory.
    private final class MemoryKeychain: KeychainManager {
        var password: String?
        var keys: [String: String] = [:]
        var refuses = false

        override var toxPasswordForActiveAccount: String? {
            get { return password }
            set { password = refuses ? password : newValue }
        }

        override func deviceKey(forIdentifier identifier: String) -> String? {
            return keys[identifier]
        }

        override func setDeviceKey(_ key: String?, forIdentifier identifier: String) -> Bool {
            guard !refuses else {
                return false
            }
            keys[identifier] = key
            return true
        }
    }

    private var folder: URL!
    private var profile: String!
    private var binding: TestBinding!

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("level-two-\(UUID().uuidString)",
                                                                                isDirectory: true)
        profile = folder.appendingPathComponent("profile", isDirectory: true).path
        try FileManager.default.createDirectory(atPath: profile, withIntermediateDirectories: true, attributes: nil)
        binding = TestBinding()
    }

    override func tearDown() {
        LockLevelTwo.drop()
        try? FileManager.default.removeItem(at: folder)
        super.tearDown()
    }

    private func session(vaultOn: Bool = true) -> LockSession {
        let state = LockStateStore(recordURL: folder.appendingPathComponent("lock/state"), copy: MemoryCopy(),
                                   signer: LockTriesTests.signer(2), eraseOn: false)
        return LockSession(vaultURL: folder.appendingPathComponent("lock/vault.bin"), state: state,
                           primitives: SodiumLockPrimitives(), binding: binding, clock: TestClock(),
                           oldPin: LockNoOldPin(), vaultOn: vaultOn, passes: 1, memoryKiB: 64)
    }

    private func launch(loggedOut: Bool = false) -> SessionAutoLogin.Launch {
        return SessionAutoLogin.Launch(isTestHost: false, loggedOutByUser: loggedOut, lastProfilePath: profile)
    }

    // MARK: The slot and key.bin

    /// The level is sealed in the main slot only with the PIN in force, and a change of the PIN keeps it.
    func testTheLevelIsSealedUnderThePinInForceAndKeptByAChange() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertEqual(main.level, 1)
        XCTAssertFalse(lock.setLevel(main, typed: "135790", level: 2), "a level moved with a PIN not in force")
        XCTAssertTrue(lock.setLevel(main, typed: "246813", level: 2))
        let two = try XCTUnwrap(lock.attempt("246813").opened)
        XCTAssertEqual(two.level, 2)
        XCTAssertEqual(two.sk, main.sk)
        XCTAssertTrue(lock.changePin(two, to: "975318"))
        let changed = try XCTUnwrap(lock.attempt("975318").opened)
        XCTAssertEqual(changed.level, 2, "a change of the PIN dropped the level")
        XCTAssertFalse(lock.setLevel(changed, typed: "246813", level: 1), "the old PIN moved the level")
    }

    /// key.bin opens with the main space's SK only, reads back, and goes with the lock; without the vault there is none.
    func testKeyBinOpensWithTheMainKeyOnlyAndGoesWithTheLock() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        let secret = Data("profile password".utf8)
        XCTAssertFalse(lock.levelTwo)
        XCTAssertTrue(lock.writeProfileSecret(main, secret: secret))
        XCTAssertTrue(lock.levelTwo)
        XCTAssertEqual(lock.profileSecret(main), secret)
        let other = LockVault.Slot(index: 0, kind: LockVault.kindMain, level: 2, spaceId: main.spaceId,
                                   sk: Data(repeating: 1, count: 32))
        XCTAssertNil(lock.profileSecret(other), "key.bin opened under another key")
        XCTAssertFalse(session(vaultOn: false).levelTwo)
        XCTAssertNil(session(vaultOn: false).profileSecret(main))
        lock.remove()
        XCTAssertFalse(FileManager.default.fileExists(atPath: lock.keyURL.path), "key.bin outlived the lock")
    }

    // MARK: The copies

    /// At level 2 no copy that opens the profile is left: the stored password and the device key go, the marker stays
    /// with the profile. The way back writes both and reads them back before the marker goes; a Keychain that refuses
    /// keeps the profile at level 2, key.bin its only way in.
    func testNoCopyIsLeftAndTheWayBackReadsThemBack() throws {
        let identifier = "device-\(UUID().uuidString)"
        try Data(identifier.utf8).write(to: ProfileDeviceKey.markerURL(profilePath: profile))
        let keychain = MemoryKeychain()
        keychain.password = "a1b2"
        keychain.keys[identifier] = "a1b2"
        XCTAssertEqual(LockLevelTwo.currentSecret(profilePath: profile, keychain: keychain), Data("a1b2".utf8))

        XCTAssertTrue(LockLevelTwo.removeDeviceCopies(profilePath: profile, keychain: keychain))
        XCTAssertNil(keychain.password, "the password of automatic sign-in stayed")
        XCTAssertNil(keychain.keys[identifier], "the device key stayed")
        XCTAssertTrue(LockLevelTwo.isOn(profilePath: profile))
        XCTAssertTrue(ProfileDeviceKey.hasKey(profilePath: profile), "the profile no longer says it has no password")

        keychain.refuses = true
        XCTAssertFalse(LockLevelTwo.restoreDeviceCopies(Data("a1b2".utf8), profilePath: profile, keychain: keychain))
        XCTAssertTrue(LockLevelTwo.isOn(profilePath: profile), "left level 2 with no copy written")
        keychain.refuses = false
        XCTAssertTrue(LockLevelTwo.restoreDeviceCopies(Data("a1b2".utf8), profilePath: profile, keychain: keychain))
        XCTAssertEqual(keychain.password, "a1b2")
        XCTAssertEqual(keychain.keys[identifier], "a1b2")
        XCTAssertFalse(LockLevelTwo.isOn(profilePath: profile))
    }

    // MARK: The start

    /// The start waits for the PIN only for the profile at level 2, never in the tests' host, and not once the PIN
    /// opened it; a profile with a password that was logged out asks for its password instead.
    func testTheStartWaitsForThePinOnlyAtLevelTwo() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertFalse(LockLevelTwo.startWaitsForPin(session: lock, profilePath: profile, launch: launch()))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw".utf8)))
        XCTAssertFalse(LockLevelTwo.startWaitsForPin(session: lock, profilePath: profile, launch: launch()),
                       "another profile waited for the PIN")
        XCTAssertTrue(LockLevelTwo.removeDeviceCopies(profilePath: profile, keychain: MemoryKeychain()))
        XCTAssertTrue(LockLevelTwo.startWaitsForPin(session: lock, profilePath: profile, launch: launch()))
        XCTAssertFalse(LockLevelTwo.startWaitsForPin(session: lock, profilePath: profile, launch: launch(loggedOut: true)),
                       "a profile with a password, logged out, was not asked for its password")
        var host = launch()
        host.isTestHost = true
        XCTAssertFalse(LockLevelTwo.startWaitsForPin(session: lock, profilePath: profile, launch: host))
        LockLevelTwo.hold(Data("pw".utf8))
        XCTAssertFalse(LockLevelTwo.startWaitsForPin(session: lock, profilePath: profile, launch: launch()))
        XCTAssertEqual(LockLevelTwo.heldPassword, "pw")
        LockLevelTwo.drop()
        XCTAssertNil(LockLevelTwo.heldPassword)
        XCTAssertFalse(LockLevelTwo.startWaitsForPin(session: session(vaultOn: false), profilePath: profile,
                                                     launch: launch()))
    }

    /// The start's lock screen: the right PIN opens key.bin and holds its secret, a wrong one is refused.
    func testTheStartOpensTheProfilesSecretWithThePin() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        let window = UIWindow(frame: UIScreen.main.bounds)
        var opened = 0
        let start = LevelTwoStartCoordinator(window: window, session: lock) { _ in
            opened += 1
        }
        start.startWithOptions(nil)
        defer {
            window.isHidden = true
            window.rootViewController = nil
        }
        let controller = try XCTUnwrap(window.rootViewController as? EnterPinController)
        XCTAssertEqual(controller.format, LockVault.formatSix)
        start.enterPinController(controller, entered: "000001")
        let refused = expectation(description: "refused")
        DispatchQueue.main.asyncAfter(deadline: .now() + 2) { refused.fulfill() }
        wait(for: [refused], timeout: 5)
        XCTAssertEqual(opened, 0, "a wrong PIN opened the profile")
        XCTAssertNil(LockLevelTwo.heldPassword)
        start.enterPinController(controller, entered: "246813")
        let right = expectation(description: "opened")
        func poll() {
            if opened > 0 {
                right.fulfill()
            } else {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.1, execute: poll)
            }
        }
        poll()
        wait(for: [right], timeout: 10)
        XCTAssertEqual(LockLevelTwo.heldPassword, "pw-of-the-profile")
    }
}
