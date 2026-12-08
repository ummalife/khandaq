// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I3; docs/DESIGN-spaces.md 5.4, 5.5, 6, 14): the lock the PIN screen uses, on a folder of its own, as
 Android's LockSessionTest: a lock made opens with its PIN only; wrong tries wait as section 6 says and a try during a
 wait is not read; the PIN of the builds before moves into a vault at its first right entry, with its counters; a PIN
 change keeps the space's key. Without the vault (the switch of the build, off until I11) the old PIN is the lock and
 still waits. libsodium's primitives with small KDF parameters, a software P-256 key for the Secure Enclave, a copy in
 memory and a clock the test sets.
 */
final class LockSessionTests: XCTestCase {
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

    private final class TestOldPin: LockOldPin {
        var pin: String?

        var has: Bool {
            return pin != nil
        }

        func verify(_ typed: String) -> Bool {
            return pin == typed
        }

        func clear() {
            pin = nil
        }
    }

    /// A software P-256 key in place of the Secure Enclave, made at ensureKey, and a key store that may not answer.
    private final class TestBinding: LockSessionBinding {
        var key: P256.KeyAgreement.PrivateKey?
        var made = 0
        var answers = true
        var canMake = true

        var binder: LockVaultBinder {
            return LockEnclaveBinding(agree: { [self] point in
                guard answers, let key = key else {
                    return nil
                }
                return (try? key.sharedSecretFromKeyAgreement(with: point)).map { $0.withUnsafeBytes { Data($0) } }
            })
        }

        func ensureKey() -> Bool {
            if key == nil {
                guard canMake else {
                    return false
                }
                key = P256.KeyAgreement.PrivateKey()
                made += 1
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
    private var oldPin: TestOldPin!
    private var binding: TestBinding!
    private var state: LockStateStore!
    private var session: LockSession!

    override func setUp() {
        super.setUp()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("lock-session-\(UUID().uuidString)")
        copy = MemoryCopy()
        clock = TestClock()
        oldPin = TestOldPin()
        binding = TestBinding()
        state = LockStateStore(recordURL: folder.appendingPathComponent("state"), copy: copy,
                               signer: LockTriesTests.signer(7), eraseOn: false)
        session = makeSession(vaultOn: true)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: folder)
        super.tearDown()
    }

    private func makeSession(vaultOn: Bool) -> LockSession {
        return LockSession(vaultURL: folder.appendingPathComponent("vault.bin"), state: state,
                           primitives: SodiumLockPrimitives(), binding: binding, clock: clock, oldPin: oldPin,
                           vaultOn: vaultOn, passes: 1, memoryKiB: 64)
    }

    private var vaultExists: Bool {
        return FileManager.default.fileExists(atPath: folder.appendingPathComponent("vault.bin").path)
    }

    /// KHANDAQ (task 18, I11): the vault is on, with the recovery key and Forgot PIN.
    func testTheSwitchIsOnInThisBuild() {
        XCTAssertTrue(LockSession.lockVault)
        XCTAssertTrue(LockSession.vaultOn)
    }

    func testALockMadeOpensWithItsPinOnly() throws {
        XCTAssertFalse(session.hasLock)
        XCTAssertNil(session.format)
        let made = try XCTUnwrap(session.make("582039", format: LockVault.formatSix))
        XCTAssertTrue(session.hasLock)
        XCTAssertEqual(session.format, LockVault.formatSix)
        XCTAssertEqual(try Data(contentsOf: folder.appendingPathComponent("vault.bin")).count, LockVault.vaultSize)
        XCTAssertNil(session.make("12345", format: LockVault.formatSix))

        let right = session.attempt("582039")
        XCTAssertEqual(right.opened?.sk, made.sk)
        XCTAssertNil(session.attempt("582038").opened)
        // Arabic-Indic digits are the same PIN (5.2).
        clock.monotonic += 10
        XCTAssertNotNil(session.attempt("\u{0665}\u{0668}\u{0662}\u{0660}\u{0663}\u{0669}").opened)
    }

    /// A vault counts by its file, which a locked phone does not let the app read; what it holds is read when the lock
    /// shows, and one this version cannot read gives no format.
    func testAVaultCountsByItsFileAndItsFormatIsReadWhenShown() throws {
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try Data(count: LockVault.vaultSize).write(to: folder.appendingPathComponent("vault.bin"))
        XCTAssertTrue(session.hasLock)
        XCTAssertNil(session.format)
        XCTAssertNil(session.vault())
        XCTAssertFalse(makeSession(vaultOn: false).hasLock, "without the vault a vault file is no lock")
    }

    func testWrongTriesWaitAndATryDuringAWaitIsNotRead() {
        _ = session.make("582039", format: LockVault.formatSix)
        for _ in 1...4 {
            let wrong = session.attempt("000000")
            XCTAssertNil(wrong.opened)
            XCTAssertEqual(wrong.wait, 0)
            clock.monotonic += 1
        }
        XCTAssertEqual(session.attempt("000000").wait, 30)
        clock.monotonic += 10
        XCTAssertEqual(session.waitLeft(), 20)
        // The right PIN during the wait is refused before it is read, and counts for nothing.
        let during = session.attempt("582039")
        XCTAssertTrue(during.refusedByWait)
        XCTAssertNil(during.opened)
        XCTAssertEqual(during.wait, 20)
        // Moving the wall clock changes nothing.
        clock.wall += 3600
        XCTAssertEqual(session.waitLeft(), 20)
        clock.monotonic += 20
        XCTAssertEqual(session.waitLeft(), 0)
        XCTAssertNotNil(session.attempt("582039").opened)
        // A right PIN starts the count again.
        clock.monotonic += 1
        XCTAssertEqual(session.attempt("000000").wait, 0)
    }

    func testThePinOfTheBuildsBeforeMovesIntoAVaultAtItsFirstRightEntry() throws {
        oldPin.pin = "4590"
        XCTAssertTrue(session.hasLock)
        XCTAssertEqual(session.format, LockVault.formatFour)
        XCTAssertNil(session.attempt("4591").opened)
        XCTAssertTrue(oldPin.has, "a wrong PIN moves nothing")
        XCTAssertFalse(vaultExists)

        clock.monotonic += 1
        let right = session.attempt("4590")
        let opened = try XCTUnwrap(right.opened)
        XCTAssertFalse(oldPin.has, "the old record is removed")
        XCTAssertEqual(session.format, LockVault.formatFour)
        let header = try XCTUnwrap(LockVault.readHeader(try XCTUnwrap(session.vault())))
        XCTAssertEqual(header.binding, LockVault.bindingApple)
        clock.monotonic += 1
        XCTAssertEqual(session.attempt("4590").opened?.sk, opened.sk)
    }

    func testARightOldPinOpensWhenTheVaultCannotBeMade() {
        oldPin.pin = "4590"
        binding.canMake = false
        let right = session.attempt("4590")
        XCTAssertTrue(right.right)
        XCTAssertNil(right.opened)
        XCTAssertTrue(oldPin.has, "the old record stays for the next try")
        XCTAssertFalse(vaultExists)
        binding.canMake = true
        clock.monotonic += 1
        XCTAssertNotNil(session.attempt("4590").opened)
        XCTAssertFalse(oldPin.has)
    }

    func testAPinChangeKeepsTheSpaceKey() throws {
        let made = try XCTUnwrap(session.make("582039", format: LockVault.formatSix))
        let before = try Data(contentsOf: folder.appendingPathComponent("vault.bin"))
        XCTAssertTrue(session.changePin(made, to: "907316"))
        XCTAssertEqual(binding.made, 1, "the same key")
        XCTAssertNil(session.attempt("582039").opened)
        clock.monotonic += 1
        XCTAssertEqual(session.attempt("907316").opened?.sk, made.sk)
        let after = try Data(contentsOf: folder.appendingPathComponent("vault.bin"))
        XCTAssertEqual(after.prefix(LockVault.headerSize), before.prefix(LockVault.headerSize), "the header stays")
        XCTAssertNotEqual(after.suffix(from: 144), before.suffix(from: 144), "the other slots are drawn anew")
    }

    func testAKeyStoreThatDoesNotAnswerCountsNothing() {
        _ = session.make("582039", format: LockVault.formatSix)
        binding.answers = false
        for _ in 0..<6 {
            let result = session.attempt("000000")
            XCTAssertTrue(result.noAnswer)
            XCTAssertFalse(result.right)
            XCTAssertEqual(result.wait, 0)
            clock.monotonic += 1
        }
        binding.answers = true
        XCTAssertEqual(session.waitLeft(), 0)
        for _ in 1...4 {
            XCTAssertEqual(session.attempt("000000").wait, 0, "the count began at the first answered try")
            clock.monotonic += 1
        }
        XCTAssertEqual(session.attempt("000000").wait, 30)
    }

    func testAChangeRefusesWeakPinsAndPasswords() {
        _ = session.make("582039", format: LockVault.formatSix)
        XCTAssertEqual(session.changeRefusal("123456"), "weak")
        XCTAssertNil(session.changeRefusal("907316"))
        XCTAssertNil(session.changeRefusal("582039"), "the same PIN again is its own slot")
        session.remove()
        _ = session.make("plain words 7", format: LockVault.formatPassword)
        XCTAssertEqual(session.changeRefusal("short1"), "weak")
        XCTAssertEqual(session.changeRefusal("onlyletters"), "weak")
        XCTAssertNil(session.changeRefusal("other words 8"))
        clock.monotonic += 1
        XCTAssertNotNil(session.attempt("plain words 7").opened)
        clock.monotonic += 1
        XCTAssertNil(session.attempt("plain words 8").opened)
    }

    /// Without the vault (LockSession.lockVault off until I11, DESIGN-spaces.md 14) the PIN record is the lock: its
    /// tries wait as section 6 says, a try during a wait is not read, and a right PIN moves nothing into a vault.
    func testWithoutTheVaultTheOldPinStillWaitsAfterTheFifthWrongTry() throws {
        let off = makeSession(vaultOn: false)
        oldPin.pin = "4590"
        XCTAssertTrue(off.hasLock)
        XCTAssertEqual(off.format, LockVault.formatFour)
        for _ in 1...4 {
            let wrong = off.attempt("1111")
            XCTAssertFalse(wrong.right)
            XCTAssertEqual(wrong.wait, 0)
            clock.monotonic += 1
        }
        XCTAssertEqual(off.attempt("1111").wait, 30)
        clock.monotonic += 10
        XCTAssertEqual(off.waitLeft(), 20)
        let during = off.attempt("4590")
        XCTAssertTrue(during.refusedByWait, "the right PIN during the wait is not read")
        XCTAssertFalse(during.right)
        clock.monotonic += 20
        let right = off.attempt("4590")
        XCTAssertTrue(right.right)
        XCTAssertNil(right.opened, "nothing is opened or made")
        XCTAssertTrue(oldPin.has, "the record is not moved")
        XCTAssertFalse(vaultExists)
        XCTAssertNil(off.make("582039", format: LockVault.formatSix))
        XCTAssertFalse(vaultExists)
        XCTAssertEqual(binding.made, 0, "no key is made")

        // A vault made by a build with the switch on is no lock here, and turning the lock off leaves it and its key.
        _ = session.make("582039", format: LockVault.formatSix)
        oldPin.pin = nil
        XCTAssertFalse(off.hasLock)
        XCTAssertNil(off.format)
        oldPin.pin = "4590"
        for _ in 1...4 {
            clock.monotonic += 1
            _ = off.attempt("1111")
        }
        off.remove()
        XCTAssertFalse(oldPin.has)
        XCTAssertTrue(vaultExists)
        XCTAssertNotNil(binding.key)
        clock.monotonic += 1
        XCTAssertEqual(off.attempt("1111").wait, 0, "the four wrong tries went with the record: this one is the first")
    }

    func testRemoveTakesTheLockAway() {
        _ = session.make("582039", format: LockVault.formatSix)
        oldPin.pin = "4590"
        _ = session.attempt("000000")
        session.remove()
        XCTAssertFalse(session.hasLock)
        XCTAssertFalse(vaultExists)
        XCTAssertNil(binding.key)
        XCTAssertNil(copy.data)
        XCTAssertFalse(FileManager.default.fileExists(atPath: folder.appendingPathComponent("state").path))
    }

    /// The lock's folder goes with the lock once nothing is left in it, so that a lock turned off leaves no folder
    /// behind; a file there that is not the lock's keeps it, and a lock made again makes the folder again.
    func testRemoveTakesTheEmptyFolderToo() throws {
        let main = try XCTUnwrap(session.make("582039", format: LockVault.formatSix))
        XCTAssertTrue(session.writeProfileSecret(main, secret: Data("pw".utf8)))
        _ = session.attempt("000000")
        session.remove()
        XCTAssertFalse(FileManager.default.fileExists(atPath: folder.path), "the empty lock folder stayed")

        _ = try XCTUnwrap(session.make("582039", format: LockVault.formatSix), "no lock made after the folder went")
        XCTAssertTrue(vaultExists)
        let other = folder.appendingPathComponent("not-the-lock")
        try Data([1]).write(to: other)
        session.remove()
        XCTAssertFalse(vaultExists)
        XCTAssertTrue(FileManager.default.fileExists(atPath: other.path), "a file that is not the lock's went")
    }

    /// 14: the counters of the builds before go into the first record once, the rest of their wait included.
    func testTheCountersOfTheBuildsBeforeAreCarriedOnce() {
        var taken = 0
        state.legacy = { (n: 7, waitLeft: 100) }
        state.legacyTaken = { taken += 1 }
        oldPin.pin = "4590"
        XCTAssertEqual(session.waitLeft(), 100)
        XCTAssertEqual(taken, 1)
        clock.monotonic += 100
        XCTAssertEqual(session.waitLeft(), 0)
        XCTAssertEqual(taken, 1, "taken once: the record is there now")
        // n was 7: the next wrong try is the eighth in a row.
        XCTAssertEqual(session.attempt("1111").wait, 900)
    }

    /// Section 6: a record that fails its HMAC counts as n = 5; the copy keeps n and the wait from going back.
    func testARecordThatFailsCountsAsFiveAndTheCopyHoldsTheCount() throws {
        _ = session.make("582039", format: LockVault.formatSix)
        for _ in 1...5 {
            _ = session.attempt("000000")
            clock.monotonic += 1
        }
        // The record written with another key: it fails, and the copy keeps n and the end of the wait.
        let other = LockStateStore(recordURL: folder.appendingPathComponent("state"), copy: copy,
                                   signer: LockTriesTests.signer(8), eraseOn: false)
        let reread = other.load()
        XCTAssertEqual(reread.tries.n, 5)
        XCTAssertGreaterThan(reread.tries.until, 0)
        // The record taken away and the copy kept: the count does not go back either.
        try FileManager.default.removeItem(at: folder.appendingPathComponent("state"))
        XCTAssertGreaterThanOrEqual(state.load().tries.n, 5)
    }
}
