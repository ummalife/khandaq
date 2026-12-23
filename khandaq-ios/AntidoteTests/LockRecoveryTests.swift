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
 PIN; a lock made new comes with its key in one write, or is not made, and a new PIN after the key with its new key,
 or neither; with no second space that new PIN makes the lock anew, also once the binding's key is gone. With a
 second space, the password keeps it, and a new PIN that opens the other space is refused. The password turns Face ID
 off, which a recovery key keeps. Forgot PIN stands on the lock, and on the start of a profile at level 2. Erase
 everything takes the lock first, then every profile with its keys, and the marker last; a start that finds the marker
 finishes it.

 Folders, a software binding and a Keychain of the tests' own: nothing here reaches the app the tests run in, but the
 device's biometric target, which a test puts back as it was.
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

    /// The copy of Face ID in memory, and how often its prompt came.
    private final class MemoryBiometric: LockBiometricStore {
        var record: Data?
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
            guard let record = record else {
                return .gone
            }
            return .opened(record)
        }

        func delete() {
            record = nil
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

    private func session(biometric: LockBiometricStore? = nil,
                         primitives: LockVaultPrimitives = SodiumLockPrimitives()) -> LockSession {
        let state = LockStateStore(recordURL: folder.appendingPathComponent("support/lock/state"), copy: copy,
                                   signer: LockTriesTests.signer(4), eraseOn: false)
        // The spaces' folders beside the lock's, as in the app.
        let spaces = SpaceFolders(support: folder.appendingPathComponent("support", isDirectory: true),
                                  temporary: folder.appendingPathComponent("tmp", isDirectory: true))
        return LockSession(vaultURL: folder.appendingPathComponent("support/lock/vault.bin"), state: state,
                           primitives: primitives, binding: binding, clock: clock,
                           oldPin: LockNoOldPin(), vaultOn: true, passes: 1, memoryKiB: 64, biometric: biometric,
                           spaceFolders: spaces)
    }

    /// The lock's folder read-only, and every file in it, so that no way of writing them takes (refuse); or all as
    /// they were.
    private func refuseWrites(_ refuse: Bool, of lock: LockSession) throws {
        let files = FileManager.default
        let lockFolder = lock.vaultURL.deletingLastPathComponent()
        for name in try files.contentsOfDirectory(atPath: lockFolder.path) {
            try files.setAttributes([.posixPermissions: refuse ? 0o444 : 0o644],
                                    ofItemAtPath: lockFolder.appendingPathComponent(name).path)
        }
        try files.setAttributes([.posixPermissions: refuse ? 0o555 : 0o755], ofItemAtPath: lockFolder.path)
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

    /// KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): a lock made with its recovery key holds the key's slot from its
    /// one write: the key opens the space the PIN opens, at the lock's level; a key that is not one makes no lock.
    func testANewLockComesWithItsKeyAtItsLevel() throws {
        let lock = session()
        XCTAssertNil(lock.make("246813", format: LockVault.formatSix, recoveryKey: Data(count: 15)))
        XCTAssertFalse(lock.hasLock, "a key that is not one made a lock")
        for level: UInt8 in [1, 2] {
            let key = lock.newRecoveryKeyBytes()
            XCTAssertEqual(key.count, LockVault.recoveryKeySize)
            let made = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix, level: level, recoveryKey: key))
            let opened = try XCTUnwrap(lock.attempt("246813").opened, "the PIN opens nothing")
            XCTAssertEqual(opened.sk, made.sk)
            XCTAssertEqual(opened.level, level)
            let recovered = try XCTUnwrap(lock.recover(LockVault.recoveryText(key)), "the key opens nothing")
            XCTAssertEqual(recovered.sk, made.sk)
            XCTAssertEqual(recovered.level, level, "the key's slot is at another level")
        }
    }

    /// KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): after a recovery key the new PIN comes with the space's new key
    /// in one write, at the space's level, for the main space and for the second, the other space's slots kept while a
    /// second space is there; a write refused leaves the PIN and the key of before, and a key that is not one is not
    /// taken.
    func testAfterTheKeyTheNewPinAndItsKeyAreOneWrite() throws {
        let spacesBefore = LockSession.spacesOn
        LockSession.spacesOn = true
        defer {
            LockSession.spacesOn = spacesBefore
        }
        let primitives = HookedPrimitives()
        let lock = session(primitives: primitives)
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix, level: 2))
        let mainKey = try XCTUnwrap(lock.newRecoveryKey(main))
        let second = try XCTUnwrap(lock.makeSecond("135792"), "no second space")
        XCTAssertNotNil(lock.spaceFolders.make(second.slot.spaceId), "no folder of the second space")
        let opened = try XCTUnwrap(lock.recover(LockVault.recoveryText(mainKey)))
        let vault = try Data(contentsOf: lock.vaultURL)
        XCTAssertFalse(lock.setPinAfterRecovery(opened, to: "864213", recoveryKey: Data(count: 15)),
                       "a key that is not one was taken")
        // From the moment the new key's slot is sealed, the lock's folder takes no write.
        addTeardownBlock { [unowned self] in
            _ = try? self.refuseWrites(false, of: lock)
        }
        primitives.beforeRecoverySeal = { [unowned self] in
            _ = try? self.refuseWrites(true, of: lock)
        }
        XCTAssertFalse(lock.setPinAfterRecovery(opened, to: "864213", recoveryKey: lock.newRecoveryKeyBytes()),
                       "a write refused was taken")
        try refuseWrites(false, of: lock)
        XCTAssertEqual(try Data(contentsOf: lock.vaultURL), vault, "the lock changed")

        // The main space: its new PIN and its new key, at level 2; the second space's PIN and key as they were.
        let mainNew = lock.newRecoveryKeyBytes()
        XCTAssertTrue(lock.setPinAfterRecovery(opened, to: "864213", recoveryKey: mainNew))
        let reopened = try XCTUnwrap(lock.attempt("864213").opened, "the new PIN opens nothing")
        XCTAssertEqual(reopened.index, 0)
        XCTAssertEqual(reopened.sk, main.sk)
        XCTAssertEqual(reopened.level, 2, "the new PIN left level 2")
        let recovered = try XCTUnwrap(lock.recover(LockVault.recoveryText(mainNew)), "the new key opens nothing")
        XCTAssertEqual(recovered.index, 0)
        XCTAssertEqual(recovered.sk, main.sk)
        XCTAssertEqual(recovered.level, 2, "the new key's slot left level 2")
        XCTAssertNil(lock.recover(LockVault.recoveryText(mainKey)), "the key before still opens")
        XCTAssertFalse(lock.attempt("246813").right, "the PIN before still opens")
        XCTAssertEqual(lock.attempt("135792").opened?.sk, second.slot.sk, "the second space's PIN lost its space")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(second.recoveryKey))?.sk, second.slot.sk,
                       "the second space's key lost its space")

        // The second space: the same, the main space's PIN and key as they are now.
        let openedSecond = try XCTUnwrap(lock.recover(LockVault.recoveryText(second.recoveryKey)))
        let secondNew = lock.newRecoveryKeyBytes()
        XCTAssertTrue(lock.setPinAfterRecovery(openedSecond, to: "975318", recoveryKey: secondNew))
        let secondOpens = try XCTUnwrap(lock.attempt("975318").opened, "the second space's new PIN opens nothing")
        XCTAssertEqual(secondOpens.index, 1)
        XCTAssertEqual(secondOpens.sk, second.slot.sk)
        let secondRecovered = try XCTUnwrap(lock.recover(LockVault.recoveryText(secondNew)),
                                            "the second space's new key opens nothing")
        XCTAssertEqual(secondRecovered.index, 1)
        XCTAssertEqual(secondRecovered.sk, second.slot.sk)
        XCTAssertNil(lock.recover(LockVault.recoveryText(second.recoveryKey)),
                     "the second space's key before still opens")
        XCTAssertFalse(lock.attempt("135792").right, "the second space's PIN before still opens")
        XCTAssertEqual(lock.attempt("864213").opened?.sk, main.sk, "the main space's PIN lost its space")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(mainNew))?.sk, main.sk,
                       "the main space's key lost its space")
    }

    /**
     KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 5.4, 11): with no second space, the new PIN after a recovery key makes
     the lock anew around the space's key, as the desktop does: a new salt and a binding key that answers, so a binding
     key the key store lost (the vault restored on another phone) no longer refuses the new PIN. The space's key stays,
     at the level key.bin says, key.bin opens, the key shown opens, and the PIN and the key of before open nothing; a
     write refused leaves the lock as it was. Before, the PIN was sealed under the header in force, and every try of a
     new PIN said "Nothing was written. Try again."
     */
    func testAfterTheKeyALockWhoseBindingKeyIsGoneIsMadeAnew() throws {
        try makesTheLockAnewAfterTheKey()
    }

    /// The same with spaces on and no second space there: a second space to keep counts, not the switch.
    func testWithSpacesOnAndNoSecondSpaceTheLockIsMadeAnewToo() throws {
        let spacesBefore = LockSession.spacesOn
        LockSession.spacesOn = true
        defer {
            LockSession.spacesOn = spacesBefore
        }
        try makesTheLockAnewAfterTheKey()
    }

    /// A lock at level 2 whose key's slot still says level 1, as a level changed without a new key leaves it, and its
    /// binding's key then lost: the new PIN after the key, the write refused once, then written.
    private func makesTheLockAnewAfterTheKey() throws {
        let primitives = HookedPrimitives()
        let lock = session(primitives: primitives)
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        XCTAssertTrue(lock.setLevel(main, typed: "246813", level: 2))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        let before = try XCTUnwrap(LockVault.readHeader(try Data(contentsOf: lock.vaultURL)))
        binding.key = nil
        XCTAssertTrue(lock.attempt("246813").noAnswer, "the PIN opened without the binding's key")
        let opened = try XCTUnwrap(lock.recover(LockVault.recoveryText(key)), "the key opens nothing")
        XCTAssertEqual(opened.level, 1, "the key's slot moved with the level")

        // From the moment the new key's slot is sealed, the lock's folder takes no write.
        let vault = try Data(contentsOf: lock.vaultURL)
        addTeardownBlock { [unowned self] in
            _ = try? self.refuseWrites(false, of: lock)
        }
        primitives.beforeRecoverySeal = { [unowned self] in
            _ = try? self.refuseWrites(true, of: lock)
        }
        XCTAssertFalse(lock.setPinAfterRecovery(opened, to: "864213", recoveryKey: lock.newRecoveryKeyBytes()),
                       "a write refused was taken")
        try refuseWrites(false, of: lock)
        XCTAssertEqual(try Data(contentsOf: lock.vaultURL), vault, "the lock changed")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(key))?.sk, main.sk, "the key the person had went")

        // Written: a new salt; the same space at the level key.bin says, with its new key; nothing of before opens.
        let fresh = lock.newRecoveryKeyBytes()
        XCTAssertTrue(lock.setPinAfterRecovery(opened, to: "864213", recoveryKey: fresh), "the new PIN was not written")
        let after = try XCTUnwrap(LockVault.readHeader(try Data(contentsOf: lock.vaultURL)))
        XCTAssertNotEqual(after.salt, before.salt, "the lock kept its salt")
        let reopened = try XCTUnwrap(lock.attempt("864213").opened, "the new PIN opens nothing")
        XCTAssertEqual(reopened.index, 0)
        XCTAssertEqual(reopened.sk, main.sk, "the space's key changed")
        XCTAssertEqual(reopened.level, 2, "the level is not the one key.bin says")
        XCTAssertEqual(lock.profileSecret(reopened), Data("pw-of-the-profile".utf8), "key.bin no longer opens")
        let recovered = try XCTUnwrap(lock.recover(LockVault.recoveryText(fresh)), "the new key opens nothing")
        XCTAssertEqual(recovered.sk, main.sk)
        XCTAssertEqual(recovered.level, 2, "the new key's slot is not at the level key.bin says")
        XCTAssertNil(lock.recover(LockVault.recoveryText(key)), "the key before still opens")
        let old = lock.attempt("246813")
        XCTAssertFalse(old.noAnswer, "the binding's key gives no answer")
        XCTAssertNil(old.opened, "the PIN before still opens")
    }

    /**
     KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11, 13.3, D14): after the profile's password the main space takes a new
     key, PIN and recovery key in one write. With no second space the lock is made anew; with one, the header and the
     second space's slots stay, so its PIN and its key still open it and its folder stays; a write refused leaves the
     lock as it was. Before, the password made the lock anew and erased the second space.
     */
    func testAfterThePasswordASecondSpaceStays() throws {
        let spacesBefore = LockSession.spacesOn
        LockSession.spacesOn = true
        defer {
            LockSession.spacesOn = spacesBefore
        }
        let primitives = HookedPrimitives()
        let lock = session(primitives: primitives)
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix, level: 2))
        let mainKey = try XCTUnwrap(lock.newRecoveryKey(main))
        let before = try Data(contentsOf: lock.vaultURL)

        // No second space: the lock made anew, under a new key.
        let firstKey = lock.newRecoveryKeyBytes()
        let anew = try XCTUnwrap(lock.setPinAfterPassword("864213", format: LockVault.formatSix, level: 2,
                                                          recoveryKey: firstKey), "no lock was made anew")
        let made = try Data(contentsOf: lock.vaultURL)
        XCTAssertNotEqual(made.prefix(LockVault.headerSize), before.prefix(LockVault.headerSize), "the header stayed")
        XCTAssertNotEqual(anew.sk, main.sk, "the space kept its key without a recovery key")
        XCTAssertEqual(lock.attempt("864213").opened?.sk, anew.sk, "the new PIN opens nothing")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(firstKey))?.sk, anew.sk, "the new key opens nothing")
        XCTAssertNil(lock.recover(LockVault.recoveryText(mainKey)), "the key before still opens")

        // A second space there: refused, nothing changes; written, only the main space's slots.
        let second = try XCTUnwrap(lock.makeSecond("135792"), "no second space")
        XCTAssertNotNil(lock.spaceFolders.make(second.slot.spaceId), "no folder of the second space")
        let vault = try Data(contentsOf: lock.vaultURL)
        addTeardownBlock { [unowned self] in
            _ = try? self.refuseWrites(false, of: lock)
        }
        primitives.beforeRecoverySeal = { [unowned self] in
            _ = try? self.refuseWrites(true, of: lock)
        }
        XCTAssertNil(lock.setPinAfterPassword("975318", format: LockVault.formatSix, level: 2,
                                              recoveryKey: lock.newRecoveryKeyBytes()), "a write refused was taken")
        try refuseWrites(false, of: lock)
        XCTAssertEqual(try Data(contentsOf: lock.vaultURL), vault, "the lock changed")

        let secondKey = lock.newRecoveryKeyBytes()
        let renewed = try XCTUnwrap(lock.setPinAfterPassword("975318", format: LockVault.formatSix, level: 2,
                                                             recoveryKey: secondKey), "the new PIN was not written")
        XCTAssertEqual(try Data(contentsOf: lock.vaultURL).prefix(LockVault.headerSize),
                       vault.prefix(LockVault.headerSize), "the header changed under a second space")
        XCTAssertNotEqual(renewed.sk, anew.sk, "the space kept its key without a recovery key")
        let reopened = try XCTUnwrap(lock.attempt("975318").opened, "the new PIN opens nothing")
        XCTAssertEqual(reopened.index, 0)
        XCTAssertEqual(reopened.sk, renewed.sk)
        XCTAssertEqual(reopened.level, 2)
        let recovered = try XCTUnwrap(lock.recover(LockVault.recoveryText(secondKey)), "the new key opens nothing")
        XCTAssertEqual(recovered.sk, renewed.sk)
        XCTAssertEqual(recovered.level, 2)
        XCTAssertNil(lock.recover(LockVault.recoveryText(firstKey)), "the key before still opens")
        XCTAssertFalse(lock.attempt("864213").right, "the PIN before still opens")
        XCTAssertEqual(lock.attempt("135792").opened?.sk, second.slot.sk, "the second space's PIN lost its space")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(second.recoveryKey))?.sk, second.slot.sk,
                       "the second space's key lost its space")
        XCTAssertEqual(lock.spaceFolders.ids(), [second.slot.spaceId], "the second space's folder went")
    }

    /// KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 7.2, 11): while a second space is kept, the new PIN after Forgot PIN
    /// may not open the other space, nor be weak; with no second space the lock is made anew, and nothing is refused.
    func testAfterForgotPinANewPinMayNotOpenTheOtherSpace() throws {
        let spacesBefore = LockSession.spacesOn
        LockSession.spacesOn = true
        defer {
            LockSession.spacesOn = spacesBefore
        }
        let lock = session()
        XCTAssertNotNil(lock.make("246813", format: LockVault.formatSix), "no lock")
        let second = try XCTUnwrap(lock.makeSecond("135792"), "no second space")
        XCTAssertNotNil(lock.spaceFolders.make(second.slot.spaceId), "no folder of the second space")
        XCTAssertEqual(lock.forgotRefusal("135792", slotIndex: 0), "opens_other")
        XCTAssertEqual(lock.forgotRefusal("246813", slotIndex: 1), "opens_other")
        XCTAssertEqual(lock.forgotRefusal("123456", slotIndex: 0), "weak")
        XCTAssertNil(lock.forgotRefusal("864213", slotIndex: 0))
        XCTAssertNil(lock.forgotRefusal("864213", slotIndex: 1))
        XCTAssertNil(lock.forgotRefusal("246813", slotIndex: 0), "the main space's own PIN was refused")

        // No folder of a second space: the main space's lock is made anew, and nothing is refused; the second space's
        // own new PIN still may not open the main space, whose slots it keeps.
        try FileManager.default.removeItem(at: lock.spaceFolders.root)
        XCTAssertNil(lock.forgotRefusal("135792", slotIndex: 0), "refused where the lock is made anew")
        XCTAssertEqual(lock.forgotRefusal("246813", slotIndex: 1), "opens_other")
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

    /// The element `n` of `list`; where there is none, the test fails and goes no further.
    private func nth<T>(_ list: [T], _ n: Int, file: StaticString = #filePath, line: UInt = #line) throws -> T {
        return try XCTUnwrap(list.indices.contains(n) ? list[n] : nil, "no element \(n) of \(list.count)", file: file,
                             line: line)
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

    // MARK: A leave during Forgot PIN at the start (DESIGN-spaces.md 11)

    /// A start at level 2 over `lock` that hears the app leave on a center of its own; `opened` counts its way on.
    private func levelTwoStart(_ lock: LockSession, opened: @escaping () -> Void)
        -> (start: LevelTwoStartCoordinator, window: UIWindow, center: NotificationCenter) {
        let window = UIWindow(frame: UIScreen.main.bounds)
        let start = LevelTwoStartCoordinator(window: window, session: lock) { _ in
            opened()
        }
        let center = NotificationCenter()
        start.center = center
        start.inBackground = {
            return false
        }
        addTeardownBlock {
            LockLevelTwo.drop()
            window.isHidden = true
            window.rootViewController = nil
        }
        start.startWithOptions(nil)
        return (start, window, center)
    }

    /// Forgot PIN at the start with `key`, then `pin` as the new PIN, typed once; the page that asks it again.
    private func newPinAfterKey(_ key: Data, _ pin: String, start: LevelTwoStartCoordinator,
                                window: UIWindow) throws -> EnterPinController {
        let pad = try XCTUnwrap(window.rootViewController as? EnterPinController)
        start.forgotFlow.useRecoveryKey(LockVault.recoveryText(key), over: pad)
        waitUntil("the new PIN asked") { window.rootViewController !== pad }
        let first = try XCTUnwrap(window.rootViewController as? EnterPinController)
        start.forgotFlow.enterPinController(first, successWithPin: pin)
        let again = try XCTUnwrap(window.rootViewController as? EnterPinController)
        XCTAssertFalse(again === first, "the new PIN was not asked twice")
        return again
    }

    /// The start's own page, asked again after a leave: a new one, with Forgot PIN under it.
    private func startsAgain(_ window: UIWindow, after pages: [UIViewController]) throws -> EnterPinController {
        let page = try XCTUnwrap(window.rootViewController as? EnterPinController, "no PIN asked after the leave")
        XCTAssertFalse(pages.contains { $0 === page }, "a page from before the leave stayed")
        XCTAssertNotNil(page.onForgot, "the start's page has Forgot PIN under it")
        return page
    }

    /// Whether the start shows a page of its own again, with Forgot PIN under it, and not one of `pages`.
    private func asksAgain(_ window: UIWindow, after pages: [UIViewController]) -> Bool {
        guard let page = window.rootViewController as? EnterPinController else {
            return false
        }
        return page.onForgot != nil && !pages.contains { $0 === page }
    }

    /// A PIN typed at the start's page, and its answer.
    private func enter(_ pin: String, at page: EnterPinController, of start: LevelTwoStartCoordinator) {
        start.enterPinController(page, entered: pin)
        XCTAssertFalse(page.inputEnabled)
        waitUntil("answered") { page.inputEnabled }
    }

    /// Without a leave, Forgot PIN at the start goes on as before: the new PIN, its key seen, the profile open. A leave
    /// once it opened is no longer Forgot PIN's.
    func testAtTheStartWithoutALeaveForgotPinGoesOnAsBefore() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        var opened = 0
        let (start, window, center) = levelTwoStart(lock) {
            opened += 1
        }
        var shown = 0
        start.forgotFlow.showKey = { _, _, done in
            shown += 1
            done()
        }
        let again = try newPinAfterKey(key, "864213", start: start, window: window)
        start.forgotFlow.enterPinController(again, successWithPin: "864213")
        waitUntil("opened") { opened > 0 }
        XCTAssertEqual(shown, 1)
        XCTAssertEqual(LockLevelTwo.heldPassword, "pw-of-the-profile")
        let after = window.rootViewController
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        XCTAssertEqual(LockLevelTwo.heldPassword, "pw-of-the-profile", "a leave after the start went on was Forgot's")
        XCTAssertTrue(window.rootViewController === after, "a leave after the start went on asked the PIN")
        XCTAssertEqual(opened, 1)
    }

    /// A leave after the recovery key, before the new PIN is written: what the key opened goes, with the new PIN typed
    /// so far, and the start asks the PIN again. The lock, its PIN and its key stay as they were. A leave before
    /// Forgot PIN, nothing of the profile open, changes nothing.
    func testAtTheStartALeaveBeforeTheNewPinIsWrittenAsksThePinAgain() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        var opened = 0
        let (start, window, center) = levelTwoStart(lock) {
            opened += 1
        }
        var shown = 0
        start.forgotFlow.showKey = { _, _, done in
            shown += 1
            done()
        }
        let pad = try XCTUnwrap(window.rootViewController as? EnterPinController)
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        XCTAssertTrue(window.rootViewController === pad, "a leave before Forgot PIN changed the start")

        let again = try newPinAfterKey(key, "864213", start: start, window: window)
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        let back = try startsAgain(window, after: [pad, again])
        start.forgotFlow.enterPinController(again, successWithPin: "864213")
        XCTAssertTrue(window.rootViewController === back, "the new PIN typed before the leave went on")
        XCTAssertNil(start.forgotFlow.keptKey)

        enter("864213", at: back, of: start)
        XCTAssertEqual(opened, 0, "the new PIN typed before the leave was written")
        XCTAssertEqual(shown, 0)
        XCTAssertNotNil(lock.recover(LockVault.recoveryText(key)), "the key before was replaced")
        enter("246813", at: back, of: start)
        waitUntil("opened") { opened > 0 }
        XCTAssertEqual(opened, 1)
        XCTAssertEqual(shown, 0)
        XCTAssertEqual(LockLevelTwo.heldPassword, "pw-of-the-profile")
    }

    /// A leave after the profile's password, before the new PIN: the password held goes, and the start asks the PIN
    /// again; the PIN before still opens.
    func testAtTheStartALeaveAfterThePasswordLetsItGo() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        var opened = 0
        let (start, window, center) = levelTwoStart(lock) {
            opened += 1
        }
        let pad = try XCTUnwrap(window.rootViewController as? EnterPinController)
        // As the profile's save says (testAtTheStartThePasswordIsCheckedAgainstTheSave).
        start.forgotFlow.passwordCheck = {
            return { $0 == "pw-of-the-profile" }
        }
        start.forgotFlow.useProfilePassword("pw-of-the-profile", over: pad)
        waitUntil("the new PIN asked") { window.rootViewController !== pad }
        XCTAssertEqual(LockLevelTwo.heldPassword, "pw-of-the-profile")
        let first = try XCTUnwrap(window.rootViewController as? EnterPinController)

        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        XCTAssertNil(LockLevelTwo.heldPassword, "the password held stayed after the leave")
        let back = try startsAgain(window, after: [pad, first])
        start.forgotFlow.enterPinController(first, successWithPin: "864213")
        XCTAssertTrue(window.rootViewController === back, "the new PIN's page from before the leave went on")
        enter("246813", at: back, of: start)
        waitUntil("opened") { opened > 0 }
        XCTAssertEqual(LockLevelTwo.heldPassword, "pw-of-the-profile")
    }

    /// A leave on the new key's page: the page goes and the key stays kept. The start asks the PIN, the new one now: a
    /// wrong one shows nothing, the right one the same key again, and the profile opens once it is seen. A leave on the
    /// key shown again keeps it again; a leave once the profile opened is no longer Forgot PIN's.
    func testAtTheStartALeaveOnTheKeysPageKeepsItForThePin() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        var opened = 0
        let (start, window, center) = levelTwoStart(lock) {
            opened += 1
        }
        var shown: [Data] = []
        var seen: [() -> Void] = []
        start.forgotFlow.showKey = { key, _, done in
            shown.append(key)
            seen.append(done)
        }
        let again = try newPinAfterKey(key, "864213", start: start, window: window)
        start.forgotFlow.enterPinController(again, successWithPin: "864213")
        waitUntil("the new key's page") { shown.count == 1 }
        let newKey = try nth(shown, 0)
        XCTAssertNotEqual(newKey, key)

        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        let back = try startsAgain(window, after: [again])
        XCTAssertEqual(start.forgotFlow.keptKey?.key, newKey)
        try nth(seen, 0)()
        XCTAssertEqual(opened, 0, "the key's page left behind opened the profile")
        enter("246813", at: back, of: start)
        XCTAssertEqual(shown.count, 1, "the PIN before showed the key")
        enter("864213", at: back, of: start)
        XCTAssertEqual(shown.count, 2, "the new PIN did not show the key again")
        let shownAgain = try nth(shown, 1)
        XCTAssertEqual(shownAgain, newKey)
        XCTAssertEqual(opened, 0, "the profile opened before the key was seen")

        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        let backAgain = try startsAgain(window, after: [again, back])
        try nth(seen, 1)()
        XCTAssertEqual(opened, 0, "the key shown again and left behind opened the profile")
        enter("864213", at: backAgain, of: start)
        XCTAssertEqual(shown.count, 3)
        let shownThird = try nth(shown, 2)
        XCTAssertEqual(shownThird, newKey)
        try nth(seen, 2)()
        waitUntil("opened") { opened > 0 }
        XCTAssertEqual(opened, 1)
        XCTAssertNil(start.forgotFlow.keptKey)
        XCTAssertEqual(LockLevelTwo.heldPassword, "pw-of-the-profile")
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        XCTAssertEqual(LockLevelTwo.heldPassword, "pw-of-the-profile", "a leave after the start went on was Forgot's")
        XCTAssertNil(lock.recover(LockVault.recoveryText(key)), "the key before still opened")
        XCTAssertNotNil(lock.recover(LockVault.recoveryText(newKey)))
    }

    /// A leave while the new PIN is written: the write ends without a page, its key kept unseen; the start asks the
    /// PIN, and the new one shows the key before the profile opens.
    func testAtTheStartALeaveWhileTheNewPinIsWrittenKeepsItsKey() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        var opened = 0
        let (start, window, center) = levelTwoStart(lock) {
            opened += 1
        }
        var shown: [Data] = []
        start.forgotFlow.showKey = { key, _, done in
            shown.append(key)
            done()
        }
        let again = try newPinAfterKey(key, "864213", start: start, window: window)
        start.forgotFlow.enterPinController(again, successWithPin: "864213")
        // The write runs off the main thread; its answer comes after this leave.
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        let back = try startsAgain(window, after: [again])
        waitUntil("the key written and kept") { start.forgotFlow.keptKey != nil }
        XCTAssertTrue(window.rootViewController === back, "the write's end took the place of the start's page")
        XCTAssertTrue(shown.isEmpty, "the key was shown without the PIN")
        XCTAssertEqual(start.forgotFlow.keptKey?.slot, 0)
        XCTAssertEqual(opened, 0)

        enter("864213", at: back, of: start)
        waitUntil("opened") { opened > 0 }
        XCTAssertEqual(shown.count, 1, "the key kept was not shown after the PIN")
        let written = try XCTUnwrap(shown.first)
        XCTAssertNotEqual(written, key)
        XCTAssertNotNil(lock.recover(LockVault.recoveryText(written)))
        XCTAssertEqual(LockLevelTwo.heldPassword, "pw-of-the-profile")
    }

    /// A key kept over a leave is no longer shown once a newer key of its space was written: Forgot PIN again from the
    /// start's page, with the key kept, writes another, and the PIN shows nothing of the one before.
    func testAtTheStartAKeyKeptGoesOnceANewerOneIsWritten() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        var opened = 0
        let (start, window, center) = levelTwoStart(lock) {
            opened += 1
        }
        var shown: [Data] = []
        var seen: [() -> Void] = []
        start.forgotFlow.showKey = { key, _, done in
            shown.append(key)
            seen.append(done)
        }
        let again = try newPinAfterKey(key, "864213", start: start, window: window)
        start.forgotFlow.enterPinController(again, successWithPin: "864213")
        waitUntil("the new key's page") { shown.count == 1 }
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        _ = try startsAgain(window, after: [again])
        let kept = try nth(shown, 0)
        XCTAssertEqual(start.forgotFlow.keptKey?.key, kept)

        let againAfter = try newPinAfterKey(kept, "753951", start: start, window: window)
        start.forgotFlow.enterPinController(againAfter, successWithPin: "753951")
        waitUntil("the newer key's page") { shown.count == 2 }
        let newer = try nth(shown, 1)
        XCTAssertNotEqual(newer, kept)
        XCTAssertNil(start.forgotFlow.keptKey, "the key kept before stayed after a newer one was written")
        // key.bin gone: the way on fails, and the start asks the PIN again.
        let lockFolder = folder.appendingPathComponent("support/lock")
        try FileManager.default.removeItem(at: lockFolder.appendingPathComponent("key.bin"))
        try nth(seen, 1)()
        waitUntil("asked again") {
            (window.rootViewController as? EnterPinController)?.descriptionText
                == String(localized: "air_lock_open_failed")
        }
        let failed = try startsAgain(window, after: [againAfter])
        enter("753951", at: failed, of: start)
        XCTAssertEqual(shown.count, 2, "the key kept before showed after a newer one")
        XCTAssertEqual(opened, 0)
    }

    /// The key kept shows only after the PIN of its own space: the second space's PIN at the start shows nothing of the
    /// main space's key.
    func testAtTheStartTheKeyKeptShowsOnlyAfterThePinOfItsSpace() throws {
        let spacesBefore = LockSession.spacesOn
        LockSession.spacesOn = true
        defer {
            LockSession.spacesOn = spacesBefore
        }
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        let second = try XCTUnwrap(lock.makeSecond("135792"), "no second space")
        XCTAssertNotNil(lock.spaceFolders.make(second.slot.spaceId), "no folder of the second space")
        var opened = 0
        let (start, window, center) = levelTwoStart(lock) {
            opened += 1
        }
        var shown: [Data] = []
        var seen: [() -> Void] = []
        start.forgotFlow.showKey = { key, _, done in
            shown.append(key)
            seen.append(done)
        }
        let again = try newPinAfterKey(key, "864213", start: start, window: window)
        start.forgotFlow.enterPinController(again, successWithPin: "864213")
        waitUntil("the new key's page") { shown.count == 1 }
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        let back = try startsAgain(window, after: [again])

        enter("135792", at: back, of: start)
        XCTAssertEqual(shown.count, 1, "the second space's PIN showed the main space's key")
        XCTAssertEqual(start.forgotFlow.keptKey?.slot, 0)
        enter("864213", at: back, of: start)
        XCTAssertEqual(shown.count, 2)
        let shownAgain = try nth(shown, 1)
        XCTAssertEqual(shownAgain, shown.first)
        try nth(seen, 1)()
        waitUntil("opened") { opened > 0 }
        XCTAssertEqual(LockLevelTwo.heldPassword, "pw-of-the-profile")
    }

    /// The app left in the second or two between the recovery key or the password sent and its answer, before the
    /// watch began: found in the background as the new PIN comes, that is a leave as one heard, and the start asks the
    /// PIN again, the password held gone with it. Found in front, the new PIN is asked.
    func testAtTheStartALeaveBeforeTheAnswerCountsToo() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        var opened = 0
        let (start, window, _) = levelTwoStart(lock) {
            opened += 1
        }
        var away = true
        start.inBackground = {
            return away
        }
        let pad = try XCTUnwrap(window.rootViewController as? EnterPinController)
        start.forgotFlow.useRecoveryKey(LockVault.recoveryText(key), over: pad)
        waitUntil("asked again after the key") { self.asksAgain(window, after: [pad]) }
        let back = try startsAgain(window, after: [pad])
        XCTAssertNil(start.forgotFlow.keptKey)

        // As the profile's save says (testAtTheStartThePasswordIsCheckedAgainstTheSave).
        start.forgotFlow.passwordCheck = {
            return { $0 == "pw-of-the-profile" }
        }
        start.forgotFlow.useProfilePassword("pw-of-the-profile", over: back)
        waitUntil("asked again after the password") { self.asksAgain(window, after: [pad, back]) }
        XCTAssertNil(LockLevelTwo.heldPassword, "the password held stayed after the leave")
        let backAgain = try startsAgain(window, after: [pad, back])

        away = false
        start.forgotFlow.useRecoveryKey(LockVault.recoveryText(key), over: backAgain)
        waitUntil("the new PIN asked") { window.rootViewController !== backAgain }
        let first = try XCTUnwrap(window.rootViewController as? EnterPinController)
        XCTAssertNil(first.onForgot, "the app in front, the start asked its PIN again")
        XCTAssertEqual(opened, 0)
        XCTAssertNotNil(lock.recover(LockVault.recoveryText(key)), "the key before was replaced")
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

    /**
     KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): after the profile's password the lock is made anew at the level in
     force with its new key in one write. The write that carries the key refused, the lock stays as it was, with the key
     and key.bin the person had, and the new PIN is asked again with "Nothing was written. Try again."; typed again,
     the lock is new at level 2 with its key shown and key.bin under its key, and the profile opens. Before, the lock
     was made anew first and its key written after: the key refused, those words stood over a new lock without a key.
     */
    func testAtTheStartThePasswordMakesTheLockAnewWithItsKeyOrNotAtAll() throws {
        let primitives = HookedPrimitives()
        let lock = session(primitives: primitives)
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix, level: 2))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        var opened = 0
        let (start, window, _) = levelTwoStart(lock) {
            opened += 1
        }
        var shown: [Data] = []
        start.forgotFlow.showKey = { key, _, done in
            shown.append(key)
            done()
        }
        // As the profile's save says (testAtTheStartThePasswordIsCheckedAgainstTheSave).
        start.forgotFlow.passwordCheck = {
            return { $0 == "pw-of-the-profile" }
        }
        let pad = try XCTUnwrap(window.rootViewController as? EnterPinController)
        start.forgotFlow.useProfilePassword("pw-of-the-profile", over: pad)
        waitUntil("the new PIN asked") { window.rootViewController !== pad }
        let first = try XCTUnwrap(window.rootViewController as? EnterPinController)
        start.forgotFlow.enterPinController(first, successWithPin: "864213")
        let again = try XCTUnwrap(window.rootViewController as? EnterPinController)
        XCTAssertFalse(again === first, "the new PIN was not asked twice")

        // From the moment the new key's slot is sealed, the lock's folder takes no write: the write that carries the
        // key is refused.
        let vault = try Data(contentsOf: lock.vaultURL)
        let secret = try Data(contentsOf: lock.keyURL)
        addTeardownBlock { [unowned self] in
            _ = try? self.refuseWrites(false, of: lock)
        }
        primitives.beforeRecoverySeal = { [unowned self] in
            _ = try? self.refuseWrites(true, of: lock)
        }
        start.forgotFlow.enterPinController(again, successWithPin: "864213")
        waitUntil("the write answered") {
            guard opened == 0, shown.isEmpty, let page = window.rootViewController as? EnterPinController else {
                return true
            }
            return ![pad, first, again].contains { $0 === page }
        }
        try refuseWrites(false, of: lock)
        XCTAssertEqual(try Data(contentsOf: lock.vaultURL), vault, "the lock changed")
        XCTAssertEqual(try Data(contentsOf: lock.keyURL), secret, "key.bin changed")
        XCTAssertTrue(shown.isEmpty, "a key was shown")
        XCTAssertEqual(opened, 0, "the profile opened")
        let asked = try XCTUnwrap(window.rootViewController as? EnterPinController)
        XCTAssertEqual(asked.topText, String(localized: "air_lock_set_new_title"))
        XCTAssertEqual(asked.descriptionText, String(localized: "air_lock_not_written"))
        XCTAssertEqual(lock.recover(LockVault.recoveryText(key))?.sk, main.sk, "the key the person had went")

        // Typed again, the writes back: a new lock at level 2, its key shown, key.bin under its key, the profile open.
        start.forgotFlow.enterPinController(asked, successWithPin: "864213")
        let repeated = try XCTUnwrap(window.rootViewController as? EnterPinController)
        XCTAssertFalse(repeated === asked, "the new PIN was not asked twice")
        start.forgotFlow.enterPinController(repeated, successWithPin: "864213")
        waitUntil("opened") { opened > 0 }
        let newKey = try XCTUnwrap(shown.first, "no new key was shown")
        let reopened = try XCTUnwrap(lock.attempt("864213").opened, "the new PIN did not open")
        XCTAssertEqual(reopened.level, 2, "the lock made anew left level 2")
        XCTAssertEqual(lock.profileSecret(reopened), Data("pw-of-the-profile".utf8), "key.bin is not under the new key")
        let recovered = try XCTUnwrap(lock.recover(LockVault.recoveryText(newKey)), "the key shown opens nothing")
        XCTAssertEqual(recovered.sk, reopened.sk)
        XCTAssertEqual(recovered.level, 2, "the key's slot is not at level 2")
        XCTAssertNil(lock.recover(LockVault.recoveryText(key)), "the key before still opens")
        XCTAssertFalse(lock.attempt("246813").right, "the PIN before still opens")
    }

    /**
     KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): after a recovery key the new PIN and the space's new key are one
     write. The write that carries the key refused, the PIN and the key the person had still open, and the new PIN is
     asked again with "Nothing was written. Try again."; typed again, the new PIN opens the same space at level 2, the
     key shown opens it too, key.bin still opens, and the PIN and the key of before open nothing. Before, the new PIN
     was written first and its key after: the key refused, those words stood over the new PIN in force.
     */
    func testAtTheStartAKeyGivesTheNewPinWithItsKeyOrNeither() throws {
        let primitives = HookedPrimitives()
        let lock = session(primitives: primitives)
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix, level: 2))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        var opened = 0
        let (start, window, _) = levelTwoStart(lock) {
            opened += 1
        }
        var shown: [Data] = []
        start.forgotFlow.showKey = { key, _, done in
            shown.append(key)
            done()
        }
        let pad = try XCTUnwrap(window.rootViewController as? EnterPinController)
        let again = try newPinAfterKey(key, "864213", start: start, window: window)

        // From the moment the new key's slot is sealed, the lock's folder takes no write: the write that carries the
        // key is refused.
        let vault = try Data(contentsOf: lock.vaultURL)
        addTeardownBlock { [unowned self] in
            _ = try? self.refuseWrites(false, of: lock)
        }
        primitives.beforeRecoverySeal = { [unowned self] in
            _ = try? self.refuseWrites(true, of: lock)
        }
        start.forgotFlow.enterPinController(again, successWithPin: "864213")
        waitUntil("the write answered") {
            guard opened == 0, shown.isEmpty, let page = window.rootViewController as? EnterPinController else {
                return true
            }
            return ![pad, again].contains { $0 === page }
        }
        try refuseWrites(false, of: lock)
        XCTAssertEqual(try Data(contentsOf: lock.vaultURL), vault, "the lock changed")
        XCTAssertTrue(shown.isEmpty, "a key was shown")
        XCTAssertEqual(opened, 0, "the profile opened")
        let asked = try XCTUnwrap(window.rootViewController as? EnterPinController)
        XCTAssertEqual(asked.topText, String(localized: "air_lock_set_new_title"))
        XCTAssertEqual(asked.descriptionText, String(localized: "air_lock_not_written"))
        XCTAssertEqual(lock.attempt("246813").opened?.sk, main.sk, "the PIN the person had went")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(key))?.sk, main.sk, "the key the person had went")

        // Typed again, the write goes: the new PIN and the key shown open the same space at level 2, key.bin with it.
        start.forgotFlow.enterPinController(asked, successWithPin: "864213")
        let repeated = try XCTUnwrap(window.rootViewController as? EnterPinController)
        XCTAssertFalse(repeated === asked, "the new PIN was not asked twice")
        start.forgotFlow.enterPinController(repeated, successWithPin: "864213")
        waitUntil("opened") { opened > 0 }
        XCTAssertEqual(LockLevelTwo.heldPassword, "pw-of-the-profile")
        let newKey = try XCTUnwrap(shown.first, "no new key was shown")
        let reopened = try XCTUnwrap(lock.attempt("864213").opened, "the new PIN did not open")
        XCTAssertEqual(reopened.sk, main.sk)
        XCTAssertEqual(reopened.level, 2, "the new PIN left level 2")
        XCTAssertEqual(lock.profileSecret(reopened), Data("pw-of-the-profile".utf8), "key.bin no longer opens")
        let recovered = try XCTUnwrap(lock.recover(LockVault.recoveryText(newKey)), "the key shown opens nothing")
        XCTAssertEqual(recovered.sk, main.sk)
        XCTAssertEqual(recovered.level, 2, "the key's slot is not at level 2")
        XCTAssertNil(lock.recover(LockVault.recoveryText(key)), "the key before still opens")
        XCTAssertFalse(lock.attempt("246813").right, "the PIN before still opens")
    }

    /// The second space's PIN typed twice as the new PIN at `start`, from the page `first`: refused with the words of
    /// a weak one and nothing written; the page that asks the new PIN again.
    private func refusesTheOtherSpacesPin(_ first: EnterPinController, start: LevelTwoStartCoordinator,
                                          window: UIWindow, lock: LockSession,
                                          before pages: [UIViewController]) throws -> EnterPinController {
        let vault = try Data(contentsOf: lock.vaultURL)
        start.forgotFlow.enterPinController(first, successWithPin: "135792")
        let again = try XCTUnwrap(window.rootViewController as? EnterPinController)
        XCTAssertFalse(again === first, "the new PIN was not asked twice")
        start.forgotFlow.enterPinController(again, successWithPin: "135792")
        let seen: [UIViewController] = pages + [first, again]
        waitUntil("refused") {
            guard let page = window.rootViewController as? EnterPinController else {
                return true
            }
            return !seen.contains { $0 === page }
        }
        let asked = try XCTUnwrap(window.rootViewController as? EnterPinController, "the new PIN is not asked again")
        XCTAssertEqual(asked.topText, String(localized: "air_lock_set_new_title"))
        XCTAssertEqual(asked.descriptionText, String(localized: "air_lock_cannot_use_pin"))
        XCTAssertEqual(try Data(contentsOf: lock.vaultURL), vault, "the lock changed")
        return asked
    }

    /**
     KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 7.2, 11, D14): at the start, after the profile's password with a second
     space there, the second space's PIN is refused as the new PIN with the words of a weak one; another is written for
     the main space under a new key, with key.bin under it, the profile opens, and the second space's PIN, key and
     folder stay. Before, the password made the lock anew and erased the second space.
     */
    func testAtTheStartThePasswordKeepsTheSecondSpace() throws {
        let spacesBefore = LockSession.spacesOn
        LockSession.spacesOn = true
        defer {
            LockSession.spacesOn = spacesBefore
        }
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix, level: 2))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        let second = try XCTUnwrap(lock.makeSecond("135792"), "no second space")
        XCTAssertNotNil(lock.spaceFolders.make(second.slot.spaceId), "no folder of the second space")
        var opened = 0
        let (start, window, _) = levelTwoStart(lock) {
            opened += 1
        }
        var shown: [Data] = []
        start.forgotFlow.showKey = { key, _, done in
            shown.append(key)
            done()
        }
        // As the profile's save says (testAtTheStartThePasswordIsCheckedAgainstTheSave).
        start.forgotFlow.passwordCheck = {
            return { $0 == "pw-of-the-profile" }
        }
        let pad = try XCTUnwrap(window.rootViewController as? EnterPinController)
        start.forgotFlow.useProfilePassword("pw-of-the-profile", over: pad)
        waitUntil("the new PIN asked") { window.rootViewController !== pad }
        let first = try XCTUnwrap(window.rootViewController as? EnterPinController)
        let asked = try refusesTheOtherSpacesPin(first, start: start, window: window, lock: lock, before: [pad])
        XCTAssertTrue(shown.isEmpty, "a key was shown")
        XCTAssertEqual(opened, 0, "the profile opened")

        start.forgotFlow.enterPinController(asked, successWithPin: "864213")
        let repeated = try XCTUnwrap(window.rootViewController as? EnterPinController)
        XCTAssertFalse(repeated === asked, "the new PIN was not asked twice")
        start.forgotFlow.enterPinController(repeated, successWithPin: "864213")
        waitUntil("opened") { opened > 0 }
        let newKey = try XCTUnwrap(shown.first, "no new key was shown")
        let reopened = try XCTUnwrap(lock.attempt("864213").opened, "the new PIN opens nothing")
        XCTAssertEqual(reopened.index, 0)
        XCTAssertEqual(reopened.level, 2, "the new PIN left level 2")
        XCTAssertEqual(lock.profileSecret(reopened), Data("pw-of-the-profile".utf8), "key.bin is not under the new key")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(newKey))?.sk, reopened.sk, "the key shown opens nothing")
        XCTAssertNil(lock.recover(LockVault.recoveryText(key)), "the key before still opens")
        XCTAssertFalse(lock.attempt("246813").right, "the PIN before still opens")
        XCTAssertEqual(lock.attempt("135792").opened?.sk, second.slot.sk, "the second space's PIN lost its space")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(second.recoveryKey))?.sk, second.slot.sk,
                       "the second space's key lost its space")
        XCTAssertEqual(lock.spaceFolders.ids(), [second.slot.spaceId], "the second space's folder went")
    }

    /// KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 7.2, 11): at the start, after the main space's recovery key with a
    /// second space there, the second space's PIN is refused as the new PIN with the words of a weak one; another is
    /// written for the same space under the header in force, and the second space's PIN and key still open it.
    func testAtTheStartAKeyRefusesTheOtherSpacesPin() throws {
        let spacesBefore = LockSession.spacesOn
        LockSession.spacesOn = true
        defer {
            LockSession.spacesOn = spacesBefore
        }
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        XCTAssertTrue(lock.writeProfileSecret(main, secret: Data("pw-of-the-profile".utf8)))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        let second = try XCTUnwrap(lock.makeSecond("135792"), "no second space")
        XCTAssertNotNil(lock.spaceFolders.make(second.slot.spaceId), "no folder of the second space")
        let header = try Data(contentsOf: lock.vaultURL).prefix(LockVault.headerSize)
        var opened = 0
        let (start, window, _) = levelTwoStart(lock) {
            opened += 1
        }
        var shown: [Data] = []
        start.forgotFlow.showKey = { key, _, done in
            shown.append(key)
            done()
        }
        let pad = try XCTUnwrap(window.rootViewController as? EnterPinController)
        start.forgotFlow.useRecoveryKey(LockVault.recoveryText(key), over: pad)
        waitUntil("the new PIN asked") { window.rootViewController !== pad }
        let first = try XCTUnwrap(window.rootViewController as? EnterPinController)
        let asked = try refusesTheOtherSpacesPin(first, start: start, window: window, lock: lock, before: [pad])
        XCTAssertTrue(shown.isEmpty, "a key was shown")
        XCTAssertEqual(opened, 0, "the profile opened")

        start.forgotFlow.enterPinController(asked, successWithPin: "864213")
        let repeated = try XCTUnwrap(window.rootViewController as? EnterPinController)
        XCTAssertFalse(repeated === asked, "the new PIN was not asked twice")
        start.forgotFlow.enterPinController(repeated, successWithPin: "864213")
        waitUntil("opened") { opened > 0 }
        let newKey = try XCTUnwrap(shown.first, "no new key was shown")
        XCTAssertEqual(try Data(contentsOf: lock.vaultURL).prefix(LockVault.headerSize), header, "the header changed")
        XCTAssertEqual(lock.attempt("864213").opened?.sk, main.sk, "the new PIN opens nothing")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(newKey))?.sk, main.sk, "the key shown opens nothing")
        XCTAssertNil(lock.recover(LockVault.recoveryText(key)), "the key before still opens")
        XCTAssertEqual(lock.attempt("135792").opened?.sk, second.slot.sk, "the second space's PIN lost its space")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(second.recoveryKey))?.sk, second.slot.sk,
                       "the second space's key lost its space")
    }

    // MARK: A leave during Forgot PIN at the lock of the open profile (DESIGN-spaces.md 11)

    /**
     The lock of an open profile, of the test's own, over the vault of session(biometric:); up, it asks for the PIN.
     Face ID is offered with the copy in `faceID`, as on a phone that can use it. Its window goes at the end of the
     test.
     */
    private func sessionLock(faceID: MemoryBiometric? = nil) throws -> PinAuthorizationCoordinator {
        let realmManagerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        let realmManager = try XCTUnwrap(unsafeBitCast(realmManagerClass, to: OCTRealmManager.Type.self)
            .init(databaseFileURL: folder.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        let coordinator = PinAuthorizationCoordinator(submanagerObjects: objects, lockOnStartup: false)
        coordinator.makeSession = { [unowned self] _ in self.session(biometric: faceID) }
        coordinator.biometricsUsable = {
            return faceID != nil
        }
        addTeardownBlock {
            // The lock holds the profile's objects weakly: they stay to the end of the test.
            _ = (realmManager, objects)
            coordinator.window.isHidden = true
            coordinator.window.rootViewController = nil
        }
        coordinator.lockNow()
        return coordinator
    }

    /// Forgot PIN at the page of `lock` with `key`, then `pin` as the new PIN, typed once; the page that asks it again.
    private func newPinAfterKey(_ key: Data, _ pin: String,
                                at lock: PinAuthorizationCoordinator) throws -> EnterPinController {
        let pad = try XCTUnwrap(lock.window.rootViewController as? EnterPinController, "no lock")
        lock.forgotFlow.useRecoveryKey(LockVault.recoveryText(key), over: pad)
        waitUntil("the new PIN asked") { lock.window.rootViewController !== pad }
        let first = try XCTUnwrap(lock.window.rootViewController as? EnterPinController)
        lock.forgotFlow.enterPinController(first, successWithPin: pin)
        let again = try XCTUnwrap(lock.window.rootViewController as? EnterPinController)
        XCTAssertFalse(again === first, "the new PIN was not asked twice")
        return again
    }

    /// A PIN typed at the page of the lock, and its answer.
    private func enter(_ pin: String, at page: EnterPinController, of lock: PinAuthorizationCoordinator) {
        lock.enterPinController(page, entered: pin)
        XCTAssertFalse(page.inputEnabled)
        waitUntil("answered") { page.inputEnabled }
    }

    /// The page of a new recovery key over `presenter` once it came up in full; nil while none is, or one is coming.
    private func keyPage(over presenter: UIViewController?) -> AirRecoveryKeyController? {
        guard let stack = presenter?.presentedViewController as? UINavigationController, !stack.isBeingPresented,
              stack.viewIfLoaded?.window != nil else {
            return nil
        }
        return stack.viewControllers.first as? AirRecoveryKeyController
    }

    /// The key a key's page shows, as it is written (LockVault.recoveryText).
    private func keyText(on page: AirRecoveryKeyController) -> String? {
        let label = page.view.lockRecoveryViews.first { $0.accessibilityIdentifier == "air.lock.recovery.key" }
        return (label as? UILabel)?.text?.replacingOccurrences(of: " ", with: "-")
    }

    /// "I wrote it down" on a key's page, as a tap runs it.
    private func tapKept(on page: AirRecoveryKeyController) throws {
        let kept = page.view.lockRecoveryViews.first { $0.accessibilityIdentifier == "air.lock.recovery.kept" }
        try XCTUnwrap(kept as? UIControl, "no I wrote it down").sendActions(for: .touchUpInside)
    }

    /// The main queue left to run for `seconds`.
    private func runMainQueue(for seconds: TimeInterval) {
        let done = expectation(description: "a while")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            done.fulfill()
        }
        wait(for: [done], timeout: seconds + 5)
    }

    /**
     A leave on the new key's page at the lock of the open profile, the page shown as the app shows it: the cover takes
     its place, and back the lock asks the PIN with nothing of the page over it. "I wrote it down" on the page left
     behind, and the page's end, open nothing. The PIN before shows nothing; the new one shows the same key again, and
     the lock opens once it is seen.
     */
    func testAtTheLockALeaveOnTheKeysPageAsksThePinBeforeTheKey() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        let coordinator = try sessionLock()
        var seen: [() -> Void] = []
        coordinator.forgotFlow.showKey = { key, presenter, done in
            seen.append(done)
            AirRecoveryKeyController.present(key, over: presenter, done: done)
        }
        let pad = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController)
        let again = try newPinAfterKey(key, "864213", at: coordinator)
        coordinator.forgotFlow.enterPinController(again, successWithPin: "864213")
        waitUntil("the new key's page") { self.keyPage(over: coordinator.window.rootViewController) != nil }
        let holder = try XCTUnwrap(coordinator.window.rootViewController)
        let page = try XCTUnwrap(keyPage(over: holder))
        let written = try XCTUnwrap(keyText(on: page))

        // The app leaves the screen, goes to the background and comes back.
        coordinator.appWillResignActiveNotification()
        coordinator.appDidEnterBackgroundNotification()
        coordinator.appDidBecomeActiveNotification()
        let back = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController,
                                 "no PIN asked after the leave")
        XCTAssertFalse([pad, again].contains { $0 === back }, "a page from before the leave stayed")
        XCTAssertNotNil(back.onForgot, "the lock's page has Forgot PIN under it")
        waitUntil("nothing of the key's page over the lock") {
            holder.presentedViewController == nil && back.presentedViewController == nil
                && !coordinator.window.lockRecoveryViews.contains { $0.accessibilityIdentifier == "air.lock.recovery" }
        }

        try tapKept(on: page)
        try nth(seen, 0)()
        runMainQueue(for: 1)
        XCTAssertFalse(coordinator.window.isHidden, "the key's page left behind opened the lock without the PIN")
        XCTAssertTrue(coordinator.window.rootViewController === back)

        enter("246813", at: back, of: coordinator)
        XCTAssertNil(back.presentedViewController, "the PIN before showed the key")
        enter("864213", at: back, of: coordinator)
        waitUntil("the same key again") { self.keyPage(over: back) != nil }
        let shownAgain = try XCTUnwrap(keyPage(over: back))
        XCTAssertEqual(keyText(on: shownAgain), written)
        XCTAssertFalse(coordinator.window.isHidden, "the lock opened before the key was seen")
        try tapKept(on: shownAgain)
        waitUntil("the lock opened") { coordinator.window.isHidden }
        XCTAssertNil(coordinator.forgotFlow.keptKey)
        XCTAssertNotNil(lock.recover(written), "the key shown opens nothing")
        XCTAssertNil(lock.recover(LockVault.recoveryText(key)), "the key before still opened")
    }

    /// Face ID waits while a new key is kept: back after a leave on its page, the lock neither offers nor asks it, the
    /// new PIN shows the key, and the lock opens once it is seen; the next lock offers Face ID again.
    func testAtTheLockFaceIDWaitsForTheKeyKept() throws {
        let faceID = MemoryBiometric()
        let lock = session(biometric: faceID)
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        let key = try XCTUnwrap(lock.newRecoveryKey(main))
        XCTAssertTrue(lock.keepForBiometrics(main))
        let coordinator = try sessionLock(faceID: faceID)
        let pad = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController, "no lock")
        XCTAssertNotNil(pad.biometric, "Face ID not offered at the lock")
        var shown: [Data] = []
        var seen: [() -> Void] = []
        coordinator.forgotFlow.showKey = { key, _, done in
            shown.append(key)
            seen.append(done)
        }
        let again = try newPinAfterKey(key, "864213", at: coordinator)
        coordinator.forgotFlow.enterPinController(again, successWithPin: "864213")
        waitUntil("the new key's page") { shown.count == 1 }

        coordinator.appWillResignActiveNotification()
        coordinator.appDidBecomeActiveNotification()
        let back = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController,
                                 "no PIN asked after the leave")
        XCTAssertNil(back.biometric, "Face ID offered while the key is kept")
        runMainQueue(for: 1)
        XCTAssertEqual(faceID.prompts, 0, "Face ID asked by itself while the key is kept")
        XCTAssertFalse(coordinator.window.isHidden, "the lock opened while the key is kept")

        enter("864213", at: back, of: coordinator)
        XCTAssertEqual(shown.count, 2, "the new PIN did not show the key again")
        let shownAgain = try nth(shown, 1)
        XCTAssertEqual(shownAgain, shown.first)
        XCTAssertFalse(coordinator.window.isHidden, "the lock opened before the key was seen")
        try nth(seen, 1)()
        XCTAssertTrue(coordinator.window.isHidden, "the lock did not open once the key was seen")

        coordinator.lockNow()
        let next = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController, "no lock")
        XCTAssertNotNil(next.biometric, "Face ID not offered once the key was seen")
    }

    /**
     KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 9.1, 11): at the lock, the profile's password gives the main space a
     new key, and Face ID goes off with the write, as on Android, even when it opened a second space that stays: its
     copy goes, biometrics are the main space's again, the lock opens once the new key is seen, and the next lock does
     not offer Face ID. A recovery key keeps it (testAtTheLockFaceIDWaitsForTheKeyKept). Before, the copy stayed, and
     Face ID still opened the lock.
     */
    func testAtTheLockThePasswordTurnsFaceIDOff() throws {
        let spacesBefore = LockSession.spacesOn
        let targetBefore = UserDefaults.standard.object(forKey: SpaceBiometrics.targetKey)
        LockSession.spacesOn = true
        defer {
            LockSession.spacesOn = spacesBefore
            UserDefaults.standard.set(targetBefore, forKey: SpaceBiometrics.targetKey)
        }
        let faceID = MemoryBiometric()
        let lock = session(biometric: faceID)
        let main = try XCTUnwrap(lock.make("246813", format: LockVault.formatSix))
        let second = try XCTUnwrap(lock.makeSecond("135792"), "no second space")
        XCTAssertNotNil(lock.spaceFolders.make(second.slot.spaceId), "no folder of the second space")
        XCTAssertTrue(lock.keepForBiometrics(second.slot))
        SpaceBiometrics.targetIsSecond = true
        let coordinator = try sessionLock(faceID: faceID)
        let pad = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController, "no lock")
        XCTAssertNotNil(pad.biometric, "Face ID not offered at the lock")
        var shown: [Data] = []
        coordinator.forgotFlow.showKey = { key, _, done in
            shown.append(key)
            done()
        }
        coordinator.forgotFlow.passwordCheck = {
            return { $0 == "pw-of-the-profile" }
        }
        coordinator.forgotFlow.useProfilePassword("pw-of-the-profile", over: pad)
        waitUntil("the new PIN asked") { coordinator.window.rootViewController !== pad }
        let first = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController)
        coordinator.forgotFlow.enterPinController(first, successWithPin: "864213")
        let again = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController)
        XCTAssertFalse(again === first, "the new PIN was not asked twice")
        coordinator.forgotFlow.enterPinController(again, successWithPin: "864213")
        waitUntil("the lock opened") { coordinator.window.isHidden }
        XCTAssertEqual(shown.count, 1, "no new key was shown")
        let renewed = try XCTUnwrap(lock.attempt("864213").opened, "the new PIN opens nothing")
        XCTAssertNotEqual(renewed.sk, main.sk, "the password gave the key of before")
        XCTAssertNil(faceID.record, "the Face ID copy outlived the password")
        XCTAssertFalse(SpaceBiometrics.targetIsSecond, "biometrics are still the second space's")
        XCTAssertEqual(lock.attempt("135792").opened?.sk, second.slot.sk, "the second space's PIN lost its space")

        coordinator.lockNow()
        let next = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController, "no lock")
        XCTAssertNil(next.biometric, "Face ID offered after the password")
        runMainQueue(for: 1)
        XCTAssertEqual(faceID.prompts, 0, "Face ID asked by itself")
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
