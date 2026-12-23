// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// The PIN record of the builds before the vault (ProfileSettings.unlockPinCode): only to be moved (14).
protocol LockOldPin {
    var has: Bool { get }
    func verify(_ typed: String) -> Bool
    func clear()
}

/// No PIN record: for taking a lock away where the caller handles the profile's settings itself.
struct LockNoOldPin: LockOldPin {
    var has: Bool {
        return false
    }

    func verify(_ typed: String) -> Bool {
        return false
    }

    func clear() {
    }
}

/// The binding's key (5.1, 5.3): the Secure Enclave's on the phone, a software one in the tests.
protocol LockSessionBinding {
    var binder: LockVaultBinder { get }
    /// The key made when there is none; false when the Secure Enclave or the Keychain cannot.
    func ensureKey() -> Bool
    func deleteKey()
}

/// The device's clocks (section 6): the boot, its monotonic seconds with sleep, the wall clock's seconds.
protocol LockSessionClock {
    var boot: String { get }
    var monotonic: Int64 { get }
    var wall: Int64 { get }
}

/**
 KHANDAQ (task 18, I3; docs/DESIGN-spaces.md 5.4, 5.5, 6, 7.2, 13.3, 14): the lock of this phone as the PIN screen uses
 it, as Android's LockSession: the vault in `Application Support/lock/vault.bin`, the wrong tries of lock/state, the
 binding's key in the Secure Enclave, and the PIN of the builds before the vault until its first right entry moves it
 into one.

 Its work runs off the main thread: Argon2id takes a large part of a second. Every way in and out is given, so that the
 tests run it on folders of their own with a software binding and a clock they set.

 The vault is behind a switch of the build (`lockVault`), off until I11 brings the recovery key and Forgot PIN: before
 them, a binding key the Keychain loses (a restore, a new phone, a bug) would leave the person nothing but deleting the
 app's data. Without the vault the PIN record of the builds before is the lock: it is never moved, no vault is made or
 read and no key is used, and its tries still wait as section 6 says, since lock/state can cost a wait at most, never
 the lock (14).
 */
final class LockSession {
    /// Whether this build uses the lock vault: new locks, the move of the old PIN, Change the PIN. A constant of the
    /// build, not a setting. KHANDAQ (task 18, I11; DESIGN-spaces.md 14): on, with the recovery key and Forgot PIN.
    static let lockVault = true
    /// `lockVault`, which only the tests change, for their own process.
    static var vaultOn = lockVault

    /// KHANDAQ (task 18, S2; DESIGN-spaces.md 17): whether this build has the second space (I8 to I10): its folder,
    /// its creation, the switch to it and its notifications. A constant of the build, off until the whole of S2 on iOS
    /// is merged and checked by hand; with it off nothing of S2 runs and nothing changes for anyone.
    static let spaces = false
    /// `spaces`, which only the tests change, for their own process.
    static var spacesOn = spaces

    /// What an attempt gave.
    struct Result {
        /// The space that opened, or nil; nil too for a right PIN of the builds before whose vault was not made.
        let opened: LockVault.Slot?
        /// The PIN was right.
        let right: Bool
        /// A wait refused the try before it was read: it counts for nothing.
        let refusedByWait: Bool
        /// The binding gave no answer, or the vault is one it cannot read: nothing was checked or counted.
        let noAnswer: Bool
        /// The wait now, in seconds; 0 when there is none.
        let wait: Int64
        /// Tries left before Erase everything, or -1 when nothing is to be said of it.
        let remaining: Int
        let erase: Bool
    }

    let vaultURL: URL
    let state: LockStateStore
    let primitives: LockVaultPrimitives
    let binding: LockSessionBinding
    let clock: LockSessionClock
    let oldPin: LockOldPin
    let vaultOn: Bool
    /// KHANDAQ (task 18, I5): the copy of the target's slot under the system's biometrics; nil where there is none to
    /// keep (the tests that do not ask for one), so that nothing here reaches the Keychain of the app they run in.
    let biometric: LockBiometricStore?
    /// The KDF's parameters of a vault made here (5.2): the vault's defaults, smaller in the tests.
    let passes: UInt32
    let memoryKiB: UInt32
    /// KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11): the spaces' folders, whose being there says a second space is
    /// kept when Forgot PIN sets the main space's new PIN (keepsSecondSpace); the tests give folders of their own.
    let spaceFolders: SpaceFolders

    init(vaultURL: URL, state: LockStateStore, primitives: LockVaultPrimitives, binding: LockSessionBinding,
         clock: LockSessionClock, oldPin: LockOldPin, vaultOn: Bool, passes: UInt32 = LockVault.defaultPasses,
         memoryKiB: UInt32 = LockVault.defaultMemoryKiB, biometric: LockBiometricStore? = nil,
         spaceFolders: SpaceFolders = .app) {
        self.vaultURL = vaultURL
        self.state = state
        self.primitives = primitives
        self.binding = binding
        self.clock = clock
        self.oldPin = oldPin
        self.vaultOn = vaultOn
        self.passes = passes
        self.memoryKiB = memoryKiB
        self.biometric = biometric
        self.spaceFolders = spaceFolders
    }

    /// The folder of the vault and lock/state: `Application Support/lock`.
    static func lockFolder() -> URL {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return support.appendingPathComponent("lock", isDirectory: true)
    }

    /// The lock of this phone, with the PIN record of the profile that is open. KHANDAQ (SEC-01; DESIGN-spaces.md 6):
    /// the wrong tries erase after ten in a row when the person turned that on (LockEraseAfterTen), read at every try.
    static func app(oldPin: LockOldPin) -> LockSession {
        return LockSession(vaultURL: lockFolder().appendingPathComponent("vault.bin"),
                           state: LockStateStore.app(eraseOn: LockEraseAfterTen.isOn),
                           primitives: SodiumLockPrimitives(),
                           binding: EnclaveSessionBinding(), clock: DeviceLockClock(), oldPin: oldPin,
                           vaultOn: vaultOn, biometric: KeychainBiometricStore())
    }

    /// A vault this version reads, or nil; nil too without the vault.
    func vault() -> Data? {
        guard vaultOn, let bytes = try? Data(contentsOf: vaultURL), LockVault.readHeader(bytes) != nil else {
            return nil
        }
        return bytes
    }

    /**
     A lock to open: the vault, or the PIN of the builds before it. The vault counts by its file being there, not by
     reading it: with the file protection Complete it cannot be read while the phone is locked, and a start in the
     background (a push) must still find the lock. A vault this version cannot read is found out when the lock shows.
     */
    var hasLock: Bool {
        return (vaultOn && FileManager.default.fileExists(atPath: vaultURL.path)) || oldPin.has
    }

    /// The input of the lock: the vault's, or 4 digits for the PIN of the builds before it (14); nil without a lock.
    var format: UInt8? {
        if let vault = vault(), let header = LockVault.readHeader(vault) {
            return header.format
        }
        return oldPin.has ? LockVault.formatFour : nil
    }

    /// What is left of a wait, in seconds, the lock screen shown or left (section 6: the running clock written).
    func waitLeft() -> Int64 {
        var lock = state.load()
        let left = lock.show(boot: clock.boot, mono: clock.monotonic, wall: clock.wall)
        state.save(lock)
        return left
    }

    /**
     One try with what was typed: refused by a wait before it is read; else the vault (or the old PIN) asked, and the
     answer counted on the running clock. A right old PIN makes the vault, format 4 and level 1, and removes the old
     record (14). The work up to the answer is the same for every input of the format.
     */
    func attempt(_ typed: String) -> Result {
        var lock = state.load()
        let left = lock.show(boot: clock.boot, mono: clock.monotonic, wall: clock.wall)
        if left > 0 {
            state.save(lock)
            return Result(opened: nil, right: false, refusedByWait: true, noAnswer: false, wait: left, remaining: -1,
                          erase: false)
        }
        let vault = self.vault()
        var opened: LockVault.Slot?
        let right: Bool
        if let vault = vault {
            let opening = open(vault, typed: typed)
            if opening.noAnswer {
                state.save(lock)
                return Result(opened: nil, right: false, refusedByWait: false, noAnswer: true, wait: 0, remaining: -1,
                              erase: false)
            }
            opened = opening.slot
            right = opened != nil
        } else {
            right = oldPin.has && oldPin.verify(typed)
        }
        let counted = lock.attempt(boot: clock.boot, mono: clock.monotonic, wall: clock.wall, right: right)
        state.save(lock)
        if right && vault == nil && vaultOn {
            // The first right PIN after the update: the vault of 14, then the old record goes. When the vault cannot
            // be made now, the PIN still opens, and the old record stays for the next try.
            opened = make(typed, format: LockVault.formatFour)
            if opened != nil {
                oldPin.clear()
            }
        }
        return Result(opened: opened, right: right, refusedByWait: false, noAnswer: false, wait: counted.wait,
                      remaining: counted.remaining, erase: counted.erase)
    }

    /**
     KHANDAQ (task 18, I5; DESIGN-spaces.md 9.1): biometrics are offered at the lock and in its settings: the vault in
     use and a copy under the system's biometrics. Asked without a prompt; nothing opens by it.
     */
    var hasBiometric: Bool {
        guard vaultOn, FileManager.default.fileExists(atPath: vaultURL.path), let biometric = biometric else {
            return false
        }
        return biometric.exists
    }

    /**
     The copy of an unlock slot that opened, for biometrics to give back (9.1): written under the system's biometrics.
     False without the vault, for anything but an unlock slot, or when the Keychain refuses.
     */
    func keepForBiometrics(_ slot: LockVault.Slot) -> Bool {
        guard vaultOn, let biometric = biometric, let record = LockBiometric.record(slot) else {
            return false
        }
        return biometric.write(record)
    }

    /// Biometrics turned off: the copy goes.
    func dropBiometrics() {
        biometric?.delete()
    }

    /**
     The slot biometrics gave back (the system's prompt answered) counts as a right PIN for section 6: the count goes
     back to 0. During a wait it is refused as a typed PIN is, and counts for nothing; without the vault, or for a
     record that names no unlock slot, nothing opens, as Android's biometricOpened.
     */
    func biometricOpened(_ record: Data) -> Result {
        guard vaultOn, vault() != nil, let slot = LockBiometric.slot(record) else {
            return Result(opened: nil, right: false, refusedByWait: false, noAnswer: true, wait: 0, remaining: -1,
                          erase: false)
        }
        var lock = state.load()
        let counted = lock.attempt(boot: clock.boot, mono: clock.monotonic, wall: clock.wall, right: true)
        state.save(lock)
        guard counted.accepted else {
            return Result(opened: nil, right: false, refusedByWait: true, noAnswer: false, wait: counted.wait,
                          remaining: -1, erase: false)
        }
        return Result(opened: slot, right: true, refusedByWait: false, noAnswer: false, wait: 0, remaining: -1,
                      erase: false)
    }

    /**
     A new lock for the main space at `level` (1, but for the lock Forgot PIN makes anew at level 2): its space key, a
     salt, the binding's key, the main unlock slot under typed; the other slots random. KHANDAQ (lock, 23.12.2026;
     DESIGN-spaces.md 11): with `recoveryKey` (newRecoveryKeyBytes), recovery slot 0 holds the space under it in the
     same write, as Android's make and remake: the lock comes with its key, or nothing is written. With `spaceKey`
     (setPinAfterRecovery), the space keeps the key a recovery key gave, as Android's remake and the desktop's
     LockSetup::renew, so key.bin and the biometric copy open as before. The slot that opened, or nil when the input is
     not one of the format, the level, the key or the space key is not one, or the Secure Enclave or the file refuses,
     or the vault is off.
     */
    func make(_ typed: String, format: UInt8, level: UInt8 = 1, recoveryKey: Data? = nil,
              sk spaceKey: Data? = nil) -> LockVault.Slot? {
        guard vaultOn, level == 1 || level == 2, recoveryKey == nil || recoveryKey?.count == LockVault.recoveryKeySize,
              spaceKey == nil || spaceKey?.count == LockVault.keySize,
              let input = LockVault.normalizeInput(typed, format: format), binding.ensureKey() else {
            return nil
        }
        let binder = binding.binder
        let header = LockVault.headerBytes(LockVault.Header(passes: passes, memoryKiB: memoryKiB,
                                                            salt: primitives.random(LockVault.saltSize),
                                                            binding: binder.binding, format: format))
        let sk = spaceKey ?? primitives.random(LockVault.keySize)
        let made = LockVault.Slot(index: 0, kind: LockVault.kindMain, level: level,
                                  spaceId: Data(count: LockVault.spaceIdSize), sk: sk)
        guard let slot = sealMain(header: header, input: input, binder: binder, sk: sk, level: level) else {
            return nil
        }
        var recovery: Data?
        if let key = recoveryKey {
            let plain = LockVault.slotPlain(kind: LockVault.kindMain, level: level, spaceId: made.spaceId, sk: sk)
            recovery = LockVault.sealSlot(primitives, header: header, kind: LockVault.recovery, index: 0,
                                          key: LockVault.recoverySlotKey(key, index: 0),
                                          nonce: primitives.random(LockVault.nonceSize), plain: plain)
            guard recovery != nil else {
                return nil
            }
        }
        guard write(LockVault.buildVault(primitives, header: header, slots: [slot, nil, recovery, nil])) else {
            return nil
        }
        return made
    }

    /// A new recovery key: 16 random bytes, shown once and kept nowhere but as the key of its slot (11).
    func newRecoveryKeyBytes() -> Data {
        return primitives.random(LockVault.recoveryKeySize)
    }

    /**
     Why next may not become the PIN of the open main space (7.2): "weak" for a PIN of the weak list or a password the
     rule refuses, "opens_other" for one that opens the other slot; nil when it may. The same words for all.
     */
    func changeRefusal(_ next: String, slotIndex: Int = 0) -> String? {
        guard let vault = vault(), let header = LockVault.readHeader(vault) else {
            return nil
        }
        if header.format == LockVault.formatPassword && LockVault.passwordProblem(next) != nil {
            return "weak"
        }
        // KHANDAQ (task 18, I9): the second space's new PIN may not open the main slot, as the main's may not open its.
        return LockVault.setRefusal(primitives, binder: binding.binder, vault: vault, typed: next,
                                    slotIndex: slotIndex == 1 ? 1 : 0)
    }

    /**
     The main space's PIN changed to next, the main space open (13.3: its slot sealed again under the same salt and
     the same key). Until the second space (I9) and the recovery keys (I11) the vault holds the main slot alone; those
     steps pass in the slots that hold something. False when the vault, the Secure Enclave or the file refuses.
     */
    func changePin(_ main: LockVault.Slot, to next: String) -> Bool {
        // KHANDAQ (task 18, I9; DESIGN-spaces.md 13.3): the second space changes its own PIN the same way.
        if main.index == 1 {
            return changeSecondPin(main, to: next)
        }
        guard let vault = vault(), let header = LockVault.readHeader(vault), main.index == 0,
              main.kind == LockVault.kindMain, let input = LockVault.normalizeInput(next, format: header.format) else {
            return false
        }
        let head = Data(vault.prefix(LockVault.headerSize))
        // KHANDAQ (task 18, I7): the level sealed in the slot stays what it was.
        guard let slot = sealMain(header: head, input: input, binder: binding.binder, sk: main.sk,
                                  level: main.level == 2 ? 2 : 1) else {
            return false
        }
        // The main slot sealed again, the recovery slot of the main space kept (I11); the others drawn anew, so the
        // file changes the same way whatever it holds; with spaces, the other space's slots are kept as they are.
        return write(LockVault.buildVault(primitives, header: head, slots: [slot, other(vault, unlock: 1),
                                                                            kept(vault, recovery: 0),
                                                                            other(vault, recovery: 1)]))
    }

    /**
     KHANDAQ (SEC-01; DESIGN-spaces.md 7.2): why next may not become the PIN or password of the open main space in
     another format: "weak" for a PIN of the weak list, one that is not a PIN of that format, or a password the rule
     refuses; nil when it may. The vault is made again in the new format (changeFormat), so no other slot can open with
     it; nothing here needs the binding. As Android's LockSession.formatRefusal.
     */
    static func formatRefusal(_ next: String, format: UInt8) -> String? {
        if format == LockVault.formatPassword {
            return LockVault.passwordProblem(next) != nil ? "weak" : nil
        }
        guard format == LockVault.formatFour || format == LockVault.formatSix,
              let pin = LockVault.normalizePin(next, length: Int(format)) else {
            return "weak"
        }
        return LockVault.weakReason(pin) != nil ? "weak" : nil
    }

    /**
     KHANDAQ (SEC-01; DESIGN-spaces.md 7.2, 11, 13.3): another input format for the open main space, as Android's
     LockSession.changeFormat and the desktop's LockSetup::changeFormat. Every slot needs its PIN again in the new
     format, so the vault is made again: a new salt and the format in its header, the main slot sealed under next with
     the SK and the level it had (key.bin and the biometric copy still open with that SK), recovery slot 0 under a new
     recovery key (the header changed, so the key before opens nothing), and every other slot drawn anew: a second
     space's would need its own PIN, so the caller erases its folder. The new recovery key, to be shown once, or nil
     when the vault, the input, the binding or the file refuses; the vault in force is then left as it was.
     */
    func changeFormat(_ main: LockVault.Slot, to next: String, format: UInt8) -> Data? {
        guard let vault = vault(), let old = LockVault.readHeader(vault), main.index == 0,
              main.kind == LockVault.kindMain, LockSession.formatRefusal(next, format: format) == nil,
              let input = LockVault.normalizeInput(next, format: format), binding.ensureKey() else {
            return nil
        }
        let binder = binding.binder
        let head = LockVault.headerBytes(LockVault.Header(passes: old.passes, memoryKiB: old.memoryKiB,
                                                          salt: primitives.random(LockVault.saltSize),
                                                          binding: binder.binding, format: format))
        let level: UInt8 = main.level == 2 ? 2 : 1
        let key = primitives.random(LockVault.recoveryKeySize)
        let plain = LockVault.slotPlain(kind: LockVault.kindMain, level: level, spaceId: main.spaceId, sk: main.sk)
        guard let slot = sealMain(header: head, input: input, binder: binder, sk: main.sk, level: level),
              let recovery = LockVault.sealSlot(primitives, header: head, kind: LockVault.recovery, index: 0,
                                                key: LockVault.recoverySlotKey(key, index: 0),
                                                nonce: primitives.random(LockVault.nonceSize), plain: plain),
              write(LockVault.buildVault(primitives, header: head, slots: [slot, nil, recovery, nil])) else {
            return nil
        }
        return key
    }

    /**
     The lock taken away: the vault, the wrong tries, the binding's key and the old record; without the vault, the
     record and its wrong tries. Then the lock's folder, when nothing else is in it.
     */
    func remove() {
        if vaultOn {
            try? FileManager.default.removeItem(at: vaultURL)
            // KHANDAQ (task 18, I7): key.bin goes with the lock; the caller writes the device copies first (5.6).
            try? FileManager.default.removeItem(at: keyURL)
            binding.deleteKey()
        }
        // KHANDAQ (task 18, I5): the biometric copy goes with the lock (13.3).
        biometric?.delete()
        state.delete()
        oldPin.clear()
        // KHANDAQ (task 18): the lock's folder goes too once nothing is left in it, so that a lock turned off leaves
        // no folder of one; a lock made again makes it again. A file there that is not the lock's keeps it.
        let folder = vaultURL.deletingLastPathComponent()
        if let left = try? FileManager.default.contentsOfDirectory(atPath: folder.path), left.isEmpty {
            try? FileManager.default.removeItem(at: folder)
        }
    }

    // MARK: - Level 2 (task 18, I7; DESIGN-spaces.md 5.1, 5.6)

    /**
     key.bin of the main space, beside the vault until the spaces have folders of their own (I8): the profile secret
     (the password of the profile, or its key from this device) under the space's SK. It exists only at level 2, so it
     is also what says, before any PIN, that the main space is at level 2: the level in the slot can be read only with
     the PIN. Its file protection is Complete, as the vault's.
     */
    var keyURL: URL {
        return vaultURL.deletingLastPathComponent().appendingPathComponent("key.bin")
    }

    /// The main space is at level 2: the vault in use and key.bin there. Counted by the file, as the vault is.
    var levelTwo: Bool {
        return vaultOn && FileManager.default.fileExists(atPath: keyURL.path)
    }

    /// The profile secret of the main space, from key.bin; nil when there is none or it does not open.
    func profileSecret(_ main: LockVault.Slot) -> Data? {
        guard vaultOn, main.index == 0, let sealed = try? Data(contentsOf: keyURL) else {
            return nil
        }
        return LockVault.openProfileSecret(primitives, sk: main.sk, spaceId: main.spaceId, data: sealed)
    }

    /// key.bin written for the open main space: the profile secret under its SK, read back; false when it could not be.
    func writeProfileSecret(_ main: LockVault.Slot, secret: Data) -> Bool {
        guard vaultOn, main.index == 0, !secret.isEmpty,
              let sealed = LockVault.sealProfileSecret(primitives, sk: main.sk, spaceId: main.spaceId,
                                                       nonce: primitives.random(LockVault.nonceSize),
                                                       secret: secret),
              write(sealed, to: keyURL) else {
            return false
        }
        return profileSecret(main) == secret
    }

    /// key.bin taken away: back at level 1, once a device copy of the secret was written again.
    func removeProfileSecret() {
        try? FileManager.default.removeItem(at: keyURL)
    }

    /**
     The main slot sealed again with `level`, under the same PIN, typed: checked first to open the same space, so a level
     never moves with a PIN that is not the one in force. False when it does not open it, or the binding or the file
     refuses.
     */
    func setLevel(_ main: LockVault.Slot, typed: String, level: UInt8) -> Bool {
        guard let vault = vault(), let header = LockVault.readHeader(vault), main.index == 0,
              main.kind == LockVault.kindMain, level == 1 || level == 2 else {
            return false
        }
        let opening = open(vault, typed: typed)
        guard let check = opening.slot, check.index == 0, check.sk == main.sk,
              let input = LockVault.normalizeInput(typed, format: header.format) else {
            return false
        }
        let head = Data(vault.prefix(LockVault.headerSize))
        guard let slot = sealMain(header: head, input: input, binder: binding.binder, sk: main.sk, level: level) else {
            return false
        }
        // The recovery slot of the main space kept, as in changePin, and with spaces the second space's slots.
        return write(LockVault.buildVault(primitives, header: head, slots: [slot, other(vault, unlock: 1),
                                                                            kept(vault, recovery: 0),
                                                                            other(vault, recovery: 1)]))
    }

    // MARK: - The recovery key (task 18, I11; DESIGN-spaces.md 5.5, 11)

    /**
     A new recovery key for the open main space: 16 random bytes whose recovery slot holds the space's key; the unlock
     slot stays as it is, and the key of before opens nothing any more. The key, to be shown once, or nil when the vault
     or the file refuses.
     */
    func newRecoveryKey(_ main: LockVault.Slot) -> Data? {
        // KHANDAQ (task 18, I9; DESIGN-spaces.md 11): the second space's recovery key goes to its own recovery slot.
        if main.index == 1 {
            return newSecondRecoveryKey(main)
        }
        guard let vault = vault(), main.index == 0, main.kind == LockVault.kindMain else {
            return nil
        }
        let head = Data(vault.prefix(LockVault.headerSize))
        let key = primitives.random(LockVault.recoveryKeySize)
        let plain = LockVault.slotPlain(kind: LockVault.kindMain, level: main.level == 2 ? 2 : 1,
                                        spaceId: main.spaceId, sk: main.sk)
        guard let slot = LockVault.sealSlot(primitives, header: head, kind: LockVault.recovery, index: 0,
                                            key: LockVault.recoverySlotKey(key, index: 0),
                                            nonce: primitives.random(LockVault.nonceSize), plain: plain),
              write(LockVault.buildVault(primitives, header: head,
                                         slots: [kept(vault, unlock: 0), other(vault, unlock: 1), slot,
                                                 other(vault, recovery: 1)])) else {
            return nil
        }
        return key
    }

    /**
     What a recovery key opens (11): both recovery slots tried, without Argon2id and without the binding, so that it
     still works once the key store lost the binding's key. The text is read as LockVault.readRecovery reads it (case,
     spaces and hyphens, O for 0, I and L for 1, Arabic-Indic digits). KHANDAQ (SEC-01): through attemptRecovery, on the
     counter of section 6: a key that opens counts as a right PIN, a key that reads and opens nothing as a wrong one.
     */
    func recover(_ text: String) -> LockVault.Slot? {
        return attemptRecovery(text).result.opened
    }

    /**
     KHANDAQ (SEC-01; DESIGN-spaces.md 6, 11): a recovery key typed at Forgot PIN, as Android's attemptRecovery and the
     desktop's LockSession::attemptRecovery: refused by a wait before it is read, like a PIN; a text that is no recovery
     key (its length, a character or its check byte) is a slip of the keys, said so (notKey) and counted for nothing; a
     key that reads is tried on both recovery slots and counted on the one counter, right or wrong.
     */
    func attemptRecovery(_ text: String) -> (result: Result, notKey: Bool) {
        var lock = state.load()
        let left = lock.show(boot: clock.boot, mono: clock.monotonic, wall: clock.wall)
        if left > 0 {
            state.save(lock)
            return (Result(opened: nil, right: false, refusedByWait: true, noAnswer: false, wait: left, remaining: -1,
                           erase: false), false)
        }
        guard let key = LockVault.readRecovery(text) else {
            state.save(lock)
            return (Result(opened: nil, right: false, refusedByWait: false, noAnswer: false, wait: 0, remaining: -1,
                           erase: false), true)
        }
        let opened = vault().flatMap { LockVault.unlockWithRecovery(primitives, vault: $0, recoveryKey: key) }
        let counted = lock.attempt(boot: clock.boot, mono: clock.monotonic, wall: clock.wall, right: opened != nil)
        state.save(lock)
        return (Result(opened: opened, right: opened != nil, refusedByWait: false, noAnswer: false, wait: counted.wait,
                       remaining: counted.remaining, erase: counted.erase), false)
    }

    /**
     KHANDAQ (SEC-01; DESIGN-spaces.md 6, 11): the profile's password typed at Forgot PIN, as Android's attemptPassword
     and the desktop's LockSession::attemptPassword: refused by a wait before check runs, like a PIN; then its answer is
     counted on the one counter, right or wrong, so a forgotten PIN buys no endless guesses at the password. It opens no
     slot: the lock is made anew after it.
     */
    func attemptPassword(_ check: () -> Bool) -> Result {
        var lock = state.load()
        let left = lock.show(boot: clock.boot, mono: clock.monotonic, wall: clock.wall)
        if left > 0 {
            state.save(lock)
            return Result(opened: nil, right: false, refusedByWait: true, noAnswer: false, wait: left, remaining: -1,
                          erase: false)
        }
        let right = check()
        let counted = lock.attempt(boot: clock.boot, mono: clock.monotonic, wall: clock.wall, right: right)
        state.save(lock)
        return Result(opened: nil, right: right, refusedByWait: false, noAnswer: false, wait: counted.wait,
                      remaining: counted.remaining, erase: counted.erase)
    }

    /**
     KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11, 13.3, D14): a second space to keep when Forgot PIN sets the main
     space's new PIN: spaces on and a folder of one there, as the desktop's LockSetup::renew asks Spaces::present.
     Without one, the lock is made anew.
     */
    var keepsSecondSpace: Bool {
        return LockSession.spacesOn && !spaceFolders.ids().isEmpty
    }

    /**
     KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 7.2, 11): why `next` may not become the new PIN after Forgot PIN, of
     the space a recovery key opened (`slotIndex`) or of the main space after the profile's password (0): as
     changeRefusal while the other space's slots are kept, so that the PIN of one space never opens the other. Nil when
     the lock is made anew, which keeps no other slot: no Argon2id is spent then.
     */
    func forgotRefusal(_ next: String, slotIndex: Int) -> String? {
        guard slotIndex == 1 || keepsSecondSpace else {
            return nil
        }
        return changeRefusal(next, slotIndex: slotIndex)
    }

    /**
     A new PIN for the space a recovery key opened, the PIN of before not known: the unlock slot sealed again under the
     same salt and the space's key, its level kept. As changePin, without asking the PIN in force. KHANDAQ (lock,
     23.12.2026; DESIGN-spaces.md 11): with `recoveryKey` (newRecoveryKeyBytes), the space's recovery slot is sealed
     under it in the same write, as Android's remake and remakeSecond write both at once; the header and the other
     space's slots stay as changePin keeps them. The new PIN comes with its key, or nothing is written and the PIN and
     the key of before still open. With no second space to keep, the main space's lock is made anew instead, with its
     key (make). False when the slot, the vault, the input, the key, the Secure Enclave or the file refuses.
     */
    func setPinAfterRecovery(_ opened: LockVault.Slot, to next: String, recoveryKey: Data? = nil) -> Bool {
        guard let key = recoveryKey else {
            return changePin(opened, to: next)
        }
        let second = opened.index == 1
        let ownSlot = second ? LockSession.spacesOn && opened.kind == LockVault.kindSecond
                             : opened.index == 0 && opened.kind == LockVault.kindMain
        guard ownSlot, key.count == LockVault.recoveryKeySize, let vault = vault(),
              let header = LockVault.readHeader(vault),
              let input = LockVault.normalizeInput(next, format: header.format) else {
            return false
        }
        // KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 5.4, 11): with no second space to keep (spaces off, or no folder
        // of one), the lock is made anew around the space's key, as the desktop's LockSetup::renew: a new salt and a
        // binding key that answers, made again where the key store lost it (the vault restored on another phone), at
        // the level key.bin says. Under the header in force, a binding key lost refused every new PIN.
        if !second, !keepsSecondSpace {
            return make(next, format: header.format, level: levelTwo ? 2 : 1, recoveryKey: key, sk: opened.sk) != nil
        }
        let head = Data(vault.prefix(LockVault.headerSize))
        // The level sealed in both slots stays what it was (I7); the second space's is always 2.
        let level: UInt8 = second || opened.level == 2 ? 2 : 1
        let plain = LockVault.slotPlain(kind: opened.kind, level: level, spaceId: opened.spaceId, sk: opened.sk)
        let unlock = second ? sealSecond(header: head, input: input, plain: plain)
                            : sealMain(header: head, input: input, binder: binding.binder, sk: opened.sk, level: level)
        guard let slot = unlock,
              let recovery = LockVault.sealSlot(primitives, header: head, kind: LockVault.recovery,
                                                index: opened.index,
                                                key: LockVault.recoverySlotKey(key, index: opened.index),
                                                nonce: primitives.random(LockVault.nonceSize), plain: plain) else {
            return false
        }
        // Both slots of the space in one write; the other space's as changePin and changeSecondPin write them.
        let slots: [Data?] = second ? [kept(vault, unlock: 0), slot, kept(vault, recovery: 0), recovery]
                                    : [slot, other(vault, unlock: 1), recovery, other(vault, recovery: 1)]
        return write(LockVault.buildVault(primitives, header: head, slots: slots))
    }

    /**
     KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md 11, 13.3, D14): the main space's new PIN after the profile's password,
     which opens no slot: a new space key at `level`, its recovery slot under `recoveryKey` in the same write. With no
     second space to keep (keepsSecondSpace), or no vault to keep it in, the lock is made anew (make); with one, only
     the main space's slots are sealed again, under the header in force, as the desktop's LockSetup::renew, and the
     second space's stay as they are, so its PIN and its key still open it: Forgot PIN erases no space. The caller asks
     forgotRefusal first. The slot that opens now, or nil when the input, the level, the key, the Secure Enclave or the
     file refuses: nothing is written then, and the Face ID copy stays. KHANDAQ (lock, 23.12.2026; DESIGN-spaces.md
     9.1, 11): once written, the Face ID copy goes, whichever space it opened, as Android's LockBiometric.turnOff after
     the password: a copy of the main space's slot would still open the lock with the key of before, which opens
     nothing else now. Face ID is offered again once the person turns it on. A recovery key keeps the space's key, and
     the copy with it (setPinAfterRecovery).
     */
    func setPinAfterPassword(_ next: String, format: UInt8, level: UInt8, recoveryKey: Data) -> LockVault.Slot? {
        guard let made = writeAfterPassword(next, format: format, level: level, recoveryKey: recoveryKey) else {
            return nil
        }
        dropBiometrics()
        return made
    }

    /// setPinAfterPassword's one write, the Face ID copy as it was.
    private func writeAfterPassword(_ next: String, format: UInt8, level: UInt8, recoveryKey: Data) -> LockVault.Slot? {
        guard keepsSecondSpace, let vault = vault() else {
            return make(next, format: format, level: level, recoveryKey: recoveryKey)
        }
        guard level == 1 || level == 2, recoveryKey.count == LockVault.recoveryKeySize,
              let header = LockVault.readHeader(vault), header.format == format,
              let input = LockVault.normalizeInput(next, format: format) else {
            return nil
        }
        let head = Data(vault.prefix(LockVault.headerSize))
        let made = LockVault.Slot(index: 0, kind: LockVault.kindMain, level: level,
                                  spaceId: Data(count: LockVault.spaceIdSize), sk: primitives.random(LockVault.keySize))
        let plain = LockVault.slotPlain(kind: LockVault.kindMain, level: level, spaceId: made.spaceId, sk: made.sk)
        guard let slot = sealMain(header: head, input: input, binder: binding.binder, sk: made.sk, level: level),
              let recovery = LockVault.sealSlot(primitives, header: head, kind: LockVault.recovery, index: 0,
                                                key: LockVault.recoverySlotKey(recoveryKey, index: 0),
                                                nonce: primitives.random(LockVault.nonceSize), plain: plain) else {
            return nil
        }
        // Both slots of the main space in one write; the second space's as they are.
        let slots: [Data?] = [slot, kept(vault, unlock: 1), recovery, kept(vault, recovery: 1)]
        return write(LockVault.buildVault(primitives, header: head, slots: slots)) ? made : nil
    }

    // MARK: - The second space (task 18, I9; DESIGN-spaces.md 3.1, 5.4, 13.3)

    /**
     A second space made: its space id and SK drawn, its unlock slot sealed under `typed` (kind second, level 2: it is
     always level 2) and its recovery slot under a new recovery key; the main space's slots kept as they are. Any
     second space before is replaced: its slots are written over, which takes its key. The slot, the recovery key to
     show once, or nil when spaces are off, there is no vault, the input is not one of the format, is weak or opens the
     main slot (7.2: the caller says the same words for all), or the binding or the file refuses.
     */
    func makeSecond(_ typed: String) -> (slot: LockVault.Slot, recoveryKey: Data)? {
        guard LockSession.spacesOn, let vault = vault(), let header = LockVault.readHeader(vault),
              let input = LockVault.normalizeInput(typed, format: header.format),
              secondRefusal(typed) == nil else {
            return nil
        }
        let head = Data(vault.prefix(LockVault.headerSize))
        let spaceId = primitives.random(LockVault.spaceIdSize)
        let sk = primitives.random(LockVault.keySize)
        let key = primitives.random(LockVault.recoveryKeySize)
        let plain = LockVault.slotPlain(kind: LockVault.kindSecond, level: 2, spaceId: spaceId, sk: sk)
        guard let unlock = sealSecond(header: head, input: input, plain: plain),
              let recovery = LockVault.sealSlot(primitives, header: head, kind: LockVault.recovery, index: 1,
                                                key: LockVault.recoverySlotKey(key, index: 1),
                                                nonce: primitives.random(LockVault.nonceSize), plain: plain),
              write(LockVault.buildVault(primitives, header: head,
                                         slots: [kept(vault, unlock: 0), unlock, kept(vault, recovery: 0),
                                                 recovery])) else {
            return nil
        }
        return (LockVault.Slot(index: 1, kind: LockVault.kindSecond, level: 2, spaceId: spaceId, sk: sk), key)
    }

    /**
     Why `typed` may not become the second space's PIN (7.2): "weak" for a PIN of the weak list or a password the rule
     refuses, "opens_other" for one that opens the main slot; nil when it may. The same words for all.
     */
    func secondRefusal(_ typed: String) -> String? {
        guard let vault = vault(), let header = LockVault.readHeader(vault) else {
            return "weak"
        }
        if header.format == LockVault.formatPassword && LockVault.passwordProblem(typed) != nil {
            return "weak"
        }
        if header.format != LockVault.formatPassword && LockVault.normalizeInput(typed, format: header.format) == nil {
            return "weak"
        }
        return LockVault.setRefusal(primitives, binder: binding.binder, vault: vault, typed: typed, slotIndex: 1)
    }

    /**
     The second space taken out of the vault (13.3: deleted, or erased with the lock off or another format): its unlock
     and recovery slots drawn anew as empty slots are, the main space's kept. False when the vault or the file refuses.
     */
    func removeSecond() -> Bool {
        guard let vault = vault() else {
            return false
        }
        let head = Data(vault.prefix(LockVault.headerSize))
        return write(LockVault.buildVault(primitives, header: head,
                                          slots: [kept(vault, unlock: 0), nil, kept(vault, recovery: 0), nil]))
    }

    /// key.bin of the second space, in its folder: its profile secret under its SK (5.4).
    func secondKeyURL(_ slot: LockVault.Slot, folders: SpaceFolders = .app) -> URL {
        return folders.folder(slot.spaceId).appendingPathComponent("key.bin")
    }

    /// The second space's profile secret, from key.bin in its folder; nil when there is none or it does not open.
    func secondSecret(_ slot: LockVault.Slot, folders: SpaceFolders = .app) -> Data? {
        guard slot.index == 1, slot.kind == LockVault.kindSecond,
              let sealed = try? Data(contentsOf: secondKeyURL(slot, folders: folders)) else {
            return nil
        }
        return LockVault.openProfileSecret(primitives, sk: slot.sk, spaceId: slot.spaceId, data: sealed)
    }

    /// key.bin written for the second space, read back; false when it could not be.
    func writeSecondSecret(_ slot: LockVault.Slot, secret: Data, folders: SpaceFolders = .app) -> Bool {
        guard slot.index == 1, !secret.isEmpty,
              let sealed = LockVault.sealProfileSecret(primitives, sk: slot.sk, spaceId: slot.spaceId,
                                                       nonce: primitives.random(LockVault.nonceSize), secret: secret),
              write(sealed, to: secondKeyURL(slot, folders: folders), protection: .completeUnlessOpen) else {
            return false
        }
        return secondSecret(slot, folders: folders) == secret
    }

    private func changeSecondPin(_ second: LockVault.Slot, to next: String) -> Bool {
        guard LockSession.spacesOn, let vault = vault(), let header = LockVault.readHeader(vault),
              second.kind == LockVault.kindSecond, let input = LockVault.normalizeInput(next, format: header.format) else {
            return false
        }
        let head = Data(vault.prefix(LockVault.headerSize))
        let plain = LockVault.slotPlain(kind: LockVault.kindSecond, level: 2, spaceId: second.spaceId, sk: second.sk)
        guard let slot = sealSecond(header: head, input: input, plain: plain) else {
            return false
        }
        return write(LockVault.buildVault(primitives, header: head,
                                          slots: [kept(vault, unlock: 0), slot, kept(vault, recovery: 0),
                                                  kept(vault, recovery: 1)]))
    }

    private func newSecondRecoveryKey(_ second: LockVault.Slot) -> Data? {
        guard LockSession.spacesOn, let vault = vault(), second.kind == LockVault.kindSecond else {
            return nil
        }
        let head = Data(vault.prefix(LockVault.headerSize))
        let key = primitives.random(LockVault.recoveryKeySize)
        let plain = LockVault.slotPlain(kind: LockVault.kindSecond, level: 2, spaceId: second.spaceId, sk: second.sk)
        guard let slot = LockVault.sealSlot(primitives, header: head, kind: LockVault.recovery, index: 1,
                                            key: LockVault.recoverySlotKey(key, index: 1),
                                            nonce: primitives.random(LockVault.nonceSize), plain: plain),
              write(LockVault.buildVault(primitives, header: head,
                                         slots: [kept(vault, unlock: 0), kept(vault, unlock: 1),
                                                 kept(vault, recovery: 0), slot])) else {
            return nil
        }
        return key
    }

    private func sealSecond(header: Data, input: Data, plain: Data) -> Data? {
        var full = header
        full.append(Data(count: LockVault.vaultSize - header.count))
        guard let read = LockVault.readHeader(full),
              let x = primitives.argon2id(password: input, salt: read.salt, passes: read.passes,
                                          memoryKiB: read.memoryKiB),
              let y = binding.binder.bind(x) else {
            return nil
        }
        return LockVault.sealSlot(primitives, header: header, kind: LockVault.unlock, index: 1,
                                  key: LockVault.unlockKey(y, index: 1), nonce: primitives.random(LockVault.nonceSize),
                                  plain: plain)
    }

    /**
     A slot of the other space when the main space writes the vault: with spaces on it is kept as it is, since the
     main space cannot seal it again without the other's PIN, whatever it holds, so the file changes the same way
     whether a second space is there or not; with spaces off it is drawn anew, as before.
     */
    private func other(_ vault: Data, unlock index: Int) -> Data? {
        return LockSession.spacesOn ? kept(vault, unlock: index) : nil
    }

    private func other(_ vault: Data, recovery index: Int) -> Data? {
        return LockSession.spacesOn ? kept(vault, recovery: index) : nil
    }

    // MARK: - Private

    /// The sealed bytes of a slot of the vault, to be written again as they are.
    private func kept(_ vault: Data, unlock index: Int) -> Data {
        let at = LockVault.slotOffset(LockVault.unlock, index: index)
        return Data(vault[at..<(at + LockVault.slotSize)])
    }

    private func kept(_ vault: Data, recovery index: Int) -> Data {
        let at = LockVault.slotOffset(LockVault.recovery, index: index)
        return Data(vault[at..<(at + LockVault.slotSize)])
    }

    /// LockVault.unlock, telling a binding that gives no answer from a wrong input: then nothing was checked.
    private func open(_ vault: Data, typed: String) -> (slot: LockVault.Slot?, noAnswer: Bool) {
        guard let header = LockVault.readHeader(vault) else {
            return (nil, true)
        }
        guard let input = LockVault.normalizeInput(typed, format: header.format) else {
            // Not an input of the format: wrong, as every input the vault does not open.
            return (nil, false)
        }
        let binder = binding.binder
        guard binder.binding == header.binding,
              let x = primitives.argon2id(password: input, salt: header.salt, passes: header.passes,
                                          memoryKiB: header.memoryKiB),
              let y = binder.bind(x) else {
            return (nil, true)
        }
        return (LockVault.unlockWithY(primitives, vault: vault, y: y), false)
    }

    private func sealMain(header: Data, input: Data, binder: LockVaultBinder, sk: Data, level: UInt8) -> Data? {
        var full = header
        full.append(Data(count: LockVault.vaultSize - header.count))
        guard let read = LockVault.readHeader(full),
              let x = primitives.argon2id(password: input, salt: read.salt, passes: read.passes,
                                          memoryKiB: read.memoryKiB),
              let y = binder.bind(x) else {
            return nil
        }
        let key = LockVault.unlockKey(y, index: 0)
        let plain = LockVault.slotPlain(kind: LockVault.kindMain, level: level,
                                        spaceId: Data(count: LockVault.spaceIdSize), sk: sk)
        return LockVault.sealSlot(primitives, header: header, kind: LockVault.unlock, index: 0, key: key,
                                  nonce: primitives.random(LockVault.nonceSize), plain: plain)
    }

    /// Written beside and moved over, with the file protection Complete: the old vault or the new one, never half.
    private func write(_ bytes: Data) -> Bool {
        return write(bytes, to: vaultURL)
    }

    private func write(_ bytes: Data, to url: URL, protection: FileProtectionType = .complete) -> Bool {
        do {
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(),
                                                    withIntermediateDirectories: true,
                                                    attributes: [.protectionKey: protection])
            try bytes.write(to: url, options: [.atomic, protection == .complete ? .completeFileProtection
                                                                                 : .completeFileProtectionUnlessOpen])
            return true
        } catch {
            return false
        }
    }
}

/**
 The binding of the app: the Secure Enclave key of I2. KHANDAQ (task 18, I5): a simulator has no Secure Enclave, so a
 build for it binds nothing (binding 0, Y = X, as an unsigned Mac or Linux: 5.3), so that the lock can be made and used
 there by hand; a build for a device never has this branch.
 */
struct EnclaveSessionBinding: LockSessionBinding {
    var binder: LockVaultBinder {
        #if targetEnvironment(simulator)
        return LockVault.noBinding
        #else
        return LockEnclaveBinding.secureEnclave()
        #endif
    }

    func ensureKey() -> Bool {
        #if targetEnvironment(simulator)
        return true
        #else
        return LockEnclaveBinding.ensureKey()
        #endif
    }

    func deleteKey() {
        #if targetEnvironment(simulator)
        return
        #else
        LockEnclaveBinding.deleteKey()
        #endif
    }
}

/// The phone's clocks: kern.bootsessionuuid, mach_continuous_time and the wall clock.
struct DeviceLockClock: LockSessionClock {
    var boot: String {
        return LockStateStore.bootId()
    }

    var monotonic: Int64 {
        return LockStateStore.monotonicSeconds()
    }

    var wall: Int64 {
        return Int64(Date().timeIntervalSince1970)
    }
}
