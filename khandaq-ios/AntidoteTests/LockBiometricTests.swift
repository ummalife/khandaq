// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Security
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I5; docs/DESIGN-spaces.md 5.1, 9.1, 14): Face ID and Touch ID over the lock vault, as Android's
 LockBiometricTest. The copy of a slot is one size for either space, and only an unlock slot comes back from it; what it
 gives back opens the lock as a right PIN does (the count of section 6 starts again), is refused during a wait and opens
 nothing without the vault; the copy goes with the lock, and with the profile's password after Forgot PIN, which gives
 the main space a new key, while a recovery key keeps it. At the lock no setting opens anything: the button shows only
 with a copy, and Face ID of the builds before is bound once to the slot the first right PIN opens. The Keychain item
 is under the system's biometrics, for this device only.

 The vault runs on a folder of its own with a software binding and a copy in memory: nothing here reaches the lock or
 the Keychain items of the app the tests run in.
 */
final class LockBiometricTests: XCTestCase {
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

    /// The copy in memory, and what the system's prompt answers.
    private final class MemoryBiometric: LockBiometricStore {
        var record: Data?
        var answer: LockBiometric.Read?
        var prompts = 0

        var exists: Bool {
            return record != nil
        }

        func write(_ record: Data) -> Bool {
            self.record = record
            return true
        }

        func read(reason: String) -> LockBiometric.Read {
            prompts += 1
            if let answer = answer {
                return answer
            }
            return record.map { .opened($0) } ?? .gone
        }

        func delete() {
            record = nil
        }
    }

    private final class TestClock: LockSessionClock {
        var boot = "boot-1"
        var monotonic: Int64 = 1000
        var wall: Int64 = 1_800_000_000
    }

    /// A software P-256 key in place of the Secure Enclave.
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

    private var folder: URL!
    private var copy: MemoryCopy!
    private var clock: TestClock!
    private var binding: TestBinding!
    private var biometric: MemoryBiometric!
    private var vaultBefore = LockSession.vaultOn
    private var coordinators: [PinAuthorizationCoordinator] = []
    private var objects: OCTSubmanagerObjectsMock?

    override func setUp() {
        super.setUp()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("lock-biometric-\(UUID().uuidString)",
                                                                                isDirectory: true)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        copy = MemoryCopy()
        clock = TestClock()
        binding = TestBinding()
        biometric = MemoryBiometric()
        vaultBefore = LockSession.vaultOn
    }

    override func tearDown() {
        for lock in coordinators {
            lock.window.isHidden = true
            lock.window.rootViewController = nil
        }
        coordinators = []
        objects = nil
        LockSession.vaultOn = vaultBefore
        try? FileManager.default.removeItem(at: folder)
        super.tearDown()
    }

    private func session(vaultOn: Bool = true, oldPin: LockOldPin = LockNoOldPin()) -> LockSession {
        let state = LockStateStore(recordURL: folder.appendingPathComponent("state"), copy: copy,
                                   signer: LockTriesTests.signer(5), eraseOn: false)
        // The spaces' folders in the test's own, never the app's.
        let spaces = SpaceFolders(support: folder.appendingPathComponent("support", isDirectory: true),
                                  temporary: folder.appendingPathComponent("tmp", isDirectory: true))
        return LockSession(vaultURL: folder.appendingPathComponent("vault.bin"), state: state,
                           primitives: SodiumLockPrimitives(), binding: binding, clock: clock, oldPin: oldPin,
                           vaultOn: vaultOn, passes: 1, memoryKiB: 64, biometric: biometric, spaceFolders: spaces)
    }

    private func wrong(_ session: LockSession, times: Int) {
        for _ in 0..<times {
            _ = session.attempt("000001")
            clock.monotonic += 1
        }
    }

    // MARK: The record

    /// One size for either slot, back as the slot it was; nothing for another slot, another size or a changed byte.
    func testTheRecordIsOneSizeAndGivesBackOnlyAnUnlockSlot() throws {
        let sk = Data((0..<32).map { UInt8($0) })
        let main = try XCTUnwrap(LockBiometric.record(LockVault.Slot(index: 0, kind: LockVault.kindMain, level: 1,
                                                                     spaceId: Data(count: 16), sk: sk)))
        let second = try XCTUnwrap(LockBiometric.record(LockVault.Slot(index: 1, kind: LockVault.kindSecond, level: 2,
                                                                       spaceId: Data(repeating: 7, count: 16),
                                                                       sk: sk)))
        XCTAssertEqual(main.count, LockBiometric.recordSize)
        XCTAssertEqual(second.count, main.count, "the record tells which space it opens by its size")
        XCTAssertEqual(LockBiometric.slot(main)?.index, 0)
        XCTAssertEqual(LockBiometric.slot(main)?.sk, sk)
        XCTAssertEqual(LockBiometric.slot(second)?.index, 1)
        XCTAssertNil(LockBiometric.record(LockVault.Slot(index: 2, kind: LockVault.kindMain, level: 1,
                                                         spaceId: Data(count: 16), sk: sk)))
        XCTAssertNil(LockBiometric.record(LockVault.Slot(index: 0, kind: LockVault.kindMain, level: 1,
                                                         spaceId: Data(count: 16), sk: Data(count: 31))))
        var other = main
        other[other.count - 33] = 2
        XCTAssertNil(LockBiometric.slot(other), "a record naming no unlock slot opened one")
        var magic = main
        magic[0] ^= 1
        XCTAssertNil(LockBiometric.slot(magic))
        XCTAssertNil(LockBiometric.slot(main.dropLast()))
    }

    // MARK: The lock

    /// What the prompt gave back opens the lock and counts as a right PIN: after four wrong tries the fifth one waits
    /// nothing.
    func testWhatBiometricsGiveBackOpensAndStartsTheCountAgain() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.keepForBiometrics(main))
        XCTAssertTrue(lock.hasBiometric)
        wrong(lock, times: 4)
        let record = try XCTUnwrap(biometric.record)
        let opened = lock.biometricOpened(record)
        XCTAssertTrue(opened.right)
        XCTAssertEqual(opened.opened?.index, 0)
        XCTAssertEqual(opened.opened?.sk, main.sk)
        let next = lock.attempt("000001")
        XCTAssertFalse(next.right)
        XCTAssertEqual(next.wait, 0, "the count did not start again")
    }

    /// During a wait the slot that came back is refused as a typed PIN is, and counts for nothing.
    func testDuringAWaitBiometricsAreRefused() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.keepForBiometrics(main))
        wrong(lock, times: 5)
        let record = try XCTUnwrap(biometric.record)
        let refused = lock.biometricOpened(record)
        XCTAssertFalse(refused.right)
        XCTAssertNil(refused.opened, "biometrics opened through a wait")
        XCTAssertTrue(refused.refusedByWait)
        XCTAssertGreaterThan(refused.wait, 0)
    }

    /// Without the vault nothing opens and nothing is kept, and a record of no unlock slot opens nothing.
    func testWithoutTheVaultNothingOpens() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        let record = try XCTUnwrap(LockBiometric.record(main))
        let off = session(vaultOn: false)
        XCTAssertFalse(off.keepForBiometrics(main))
        XCTAssertFalse(off.hasBiometric)
        let none = off.biometricOpened(record)
        XCTAssertFalse(none.right)
        XCTAssertNil(none.opened)
        var other = record
        other[other.count - 33] = 3
        XCTAssertNil(lock.biometricOpened(other).opened)
    }

    /// The copy goes with the lock (13.3).
    func testTheCopyGoesWithTheLock() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.keepForBiometrics(main))
        lock.remove()
        XCTAssertNil(biometric.record, "biometrics outlived the lock")
        XCTAssertFalse(lock.hasBiometric)
    }

    /**
     KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 9.1, 11): Forgot PIN with a recovery key keeps the space's key, and the
     copy with it; the profile's password gives the main space a new key, and the copy goes once it is written, a second
     space there or not, whichever space the copy opened. A write refused leaves the copy. As Android's
     remakeAfterForgot.
     */
    func testThePasswordTakesTheCopyAndARecoveryKeyKeepsIt() throws {
        let spacesBefore = LockSession.spacesOn
        defer {
            LockSession.spacesOn = spacesBefore
        }
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.keepForBiometrics(main))
        XCTAssertTrue(lock.setPinAfterRecovery(main, to: "864213", recoveryKey: lock.newRecoveryKeyBytes()))
        let kept = try XCTUnwrap(biometric.record, "a recovery key took the copy")
        XCTAssertEqual(LockBiometric.slot(kept)?.sk, main.sk)
        XCTAssertEqual(lock.attempt("864213").opened?.sk, main.sk, "the space's key changed")

        XCTAssertNil(lock.setPinAfterPassword("12", format: LockVault.formatSix, level: 1,
                                              recoveryKey: lock.newRecoveryKeyBytes()), "two digits were written")
        XCTAssertEqual(biometric.record, kept, "a write refused took the copy")
        let renewed = try XCTUnwrap(lock.setPinAfterPassword("975318", format: LockVault.formatSix, level: 1,
                                                             recoveryKey: lock.newRecoveryKeyBytes()))
        XCTAssertNotEqual(renewed.sk, main.sk, "the password gave the key of before")
        XCTAssertNil(biometric.record, "the copy of the key of before outlived the password")
        XCTAssertFalse(lock.hasBiometric)

        // A second space there, the copy its own: its slots stay, and the copy goes all the same.
        LockSession.spacesOn = true
        let second = try XCTUnwrap(lock.makeSecond("135792"), "no second space")
        XCTAssertNotNil(lock.spaceFolders.make(second.slot.spaceId), "no folder of the second space")
        XCTAssertTrue(lock.keepForBiometrics(second.slot))
        let secondCopy = try XCTUnwrap(biometric.record)
        XCTAssertNil(lock.setPinAfterPassword("864213", format: LockVault.formatFour, level: 1,
                                              recoveryKey: lock.newRecoveryKeyBytes()), "another format was written")
        XCTAssertEqual(biometric.record, secondCopy, "a write refused took the copy")
        XCTAssertNotNil(lock.setPinAfterPassword("864213", format: LockVault.formatSix, level: 1,
                                                 recoveryKey: lock.newRecoveryKeyBytes()))
        XCTAssertNil(biometric.record, "the copy outlived the password with a second space there")
        XCTAssertEqual(lock.attempt("135792").opened?.sk, second.slot.sk, "the second space went")
    }

    // MARK: The Keychain

    /// The item is under the system's biometrics, enrolled when it was written, on this device only; its attributes
    /// are read without a prompt, and it goes. A test account of its own, never the lock's.
    func testTheKeychainItemIsUnderTheSystemsBiometrics() throws {
        XCTAssertEqual(KeychainBiometricStore.accessFlags, .biometryCurrentSet)
        XCTAssertEqual(KeychainBiometricStore.accessible as String, kSecAttrAccessibleWhenUnlockedThisDeviceOnly as String)
        let store = KeychainBiometricStore(account: "khandaq_lock_bio_test_\(UUID().uuidString)")
        defer {
            store.delete()
        }
        XCTAssertFalse(store.exists)
        guard store.write(Data(repeating: 9, count: LockBiometric.recordSize)) else {
            throw XCTSkip("this simulator refuses an item under biometrics (none enrolled)")
        }
        XCTAssertTrue(store.exists, "the item is not found without its prompt")
        store.delete()
        XCTAssertFalse(store.exists)
    }

    // MARK: At the lock

    private func makeLock(pin: String?, useTouchID: Bool, usable: Bool,
                          session make: @escaping (OCTSubmanagerObjects?) -> LockSession) throws -> PinAuthorizationCoordinator {
        let realmManagerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        let realmManager = try XCTUnwrap(unsafeBitCast(realmManagerClass, to: OCTRealmManager.Type.self)
            .init(databaseFileURL: folder.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        self.objects = objects
        let settings = ProfileSettings()
        settings.unlockPinCode = pin
        settings.useTouchID = useTouchID
        settings.lockTimeout = .Immediately
        objects.saveProfileSettings(settings)
        let lock = PinAuthorizationCoordinator(submanagerObjects: objects, lockOnStartup: false)
        lock.makeSession = make
        lock.biometricsUsable = { usable }
        coordinators.append(lock)
        return lock
    }

    /// With the vault the lock offers Face ID only with a copy; the setting of the builds before opens nothing.
    func testTheLockOffersBiometricsOnlyWithACopy() throws {
        LockSession.vaultOn = true
        let vaultSession = session()
        let main = try XCTUnwrap(vaultSession.make("246813", format: LockVault.formatSix))
        let lock = try makeLock(pin: nil, useTouchID: true, usable: true) { [unowned self] _ in self.session() }
        lock.lockNow()
        let first = try XCTUnwrap(lock.window.rootViewController as? EnterPinController, "no lock")
        XCTAssertNil(first.biometric, "Face ID offered by a setting, without a copy")
        XCTAssertFalse(lock.window.isHidden, "the setting of the builds before opened the lock")

        XCTAssertTrue(vaultSession.keepForBiometrics(main))
        lock.window.rootViewController = nil
        lock.lockNow()
        let second = try XCTUnwrap(lock.window.rootViewController as? EnterPinController)
        XCTAssertNotNil(second.biometric, "Face ID not offered with a copy")
        XCTAssertEqual(biometric.prompts, 0, "Lock by hand asked for Face ID by itself")

        let unusable = try makeLock(pin: nil, useTouchID: false, usable: false) { [unowned self] _ in self.session() }
        unusable.lockNow()
        XCTAssertNil((unusable.window.rootViewController as? EnterPinController)?.biometric,
                     "offered where the phone cannot use biometrics now")
    }

    /// Face ID of the builds before is bound once to the slot the first right PIN opens (the old PIN moved into a
    /// vault), and its setting goes.
    func testFaceIDOfTheBuildsBeforeIsBoundAtTheFirstRightPin() throws {
        LockSession.vaultOn = true
        let lock = try makeLock(pin: "1357", useTouchID: true, usable: true) { [unowned self] objects in
            self.session(oldPin: ProfileOldPin(objects: objects))
        }
        lock.lockNow()
        let controller = try XCTUnwrap(lock.window.rootViewController as? EnterPinController)
        XCTAssertEqual(controller.format, LockVault.formatFour)
        lock.enterPinController(controller, entered: "1357")
        let bound = expectation(description: "bound")
        func poll() {
            if biometric.record != nil {
                bound.fulfill()
            } else {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.1, execute: poll)
            }
        }
        poll()
        wait(for: [bound], timeout: 20)
        XCTAssertEqual(LockBiometric.slot(try XCTUnwrap(biometric.record))?.index, 0)
        XCTAssertFalse(try XCTUnwrap(objects).getProfileSettings().useTouchID, "the setting stayed")
        XCTAssertTrue(lock.window.isHidden, "the right PIN did not open the lock")
    }
}
