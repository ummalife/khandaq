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

    init(vaultURL: URL, state: LockStateStore, primitives: LockVaultPrimitives, binding: LockSessionBinding,
         clock: LockSessionClock, oldPin: LockOldPin, vaultOn: Bool, passes: UInt32 = LockVault.defaultPasses,
         memoryKiB: UInt32 = LockVault.defaultMemoryKiB, biometric: LockBiometricStore? = nil) {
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
    }

    /// The folder of the vault and lock/state: `Application Support/lock`.
    static func lockFolder() -> URL {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return support.appendingPathComponent("lock", isDirectory: true)
    }

    /// The lock of this phone, with the PIN record of the profile that is open.
    static func app(oldPin: LockOldPin) -> LockSession {
        return LockSession(vaultURL: lockFolder().appendingPathComponent("vault.bin"),
                           state: LockStateStore.app(eraseOn: false), primitives: SodiumLockPrimitives(),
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
     A new lock for the main space, level 1: its space key, a salt, the binding's key, the main unlock slot under typed;
     the other slots random. The slot that opened, or nil when the input is not one of the format, or the Secure Enclave
     or the file refuses, or the vault is off.
     */
    func make(_ typed: String, format: UInt8) -> LockVault.Slot? {
        guard vaultOn, let input = LockVault.normalizeInput(typed, format: format), binding.ensureKey() else {
            return nil
        }
        let binder = binding.binder
        let header = LockVault.headerBytes(LockVault.Header(passes: passes, memoryKiB: memoryKiB,
                                                            salt: primitives.random(LockVault.saltSize),
                                                            binding: binder.binding, format: format))
        let sk = primitives.random(LockVault.keySize)
        guard let slot = sealMain(header: header, input: input, binder: binder, sk: sk, level: 1),
              write(LockVault.buildVault(primitives, header: header, slots: [slot, nil, nil, nil])) else {
            return nil
        }
        return LockVault.Slot(index: 0, kind: LockVault.kindMain, level: 1, spaceId: Data(count: LockVault.spaceIdSize),
                              sk: sk)
    }

    /**
     Why next may not become the PIN of the open main space (7.2): "weak" for a PIN of the weak list or a password the
     rule refuses, "opens_other" for one that opens the other slot; nil when it may. The same words for all.
     */
    func changeRefusal(_ next: String) -> String? {
        guard let vault = vault(), let header = LockVault.readHeader(vault) else {
            return nil
        }
        if header.format == LockVault.formatPassword && LockVault.passwordProblem(next) != nil {
            return "weak"
        }
        return LockVault.setRefusal(primitives, binder: binding.binder, vault: vault, typed: next, slotIndex: 0)
    }

    /**
     The main space's PIN changed to next, the main space open (13.3: its slot sealed again under the same salt and
     the same key). Until the second space (I9) and the recovery keys (I11) the vault holds the main slot alone; those
     steps pass in the slots that hold something. False when the vault, the Secure Enclave or the file refuses.
     */
    func changePin(_ main: LockVault.Slot, to next: String) -> Bool {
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
        // file changes the same way whatever it holds.
        return write(LockVault.buildVault(primitives, header: head, slots: [slot, nil, kept(vault, recovery: 0), nil]))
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
        // The recovery slot of the main space kept, as in changePin; the slots of a second space come with I9.
        return write(LockVault.buildVault(primitives, header: head, slots: [slot, nil, kept(vault, recovery: 0), nil]))
    }

    // MARK: - The recovery key (task 18, I11; DESIGN-spaces.md 5.5, 11)

    /**
     A new recovery key for the open main space: 16 random bytes whose recovery slot holds the space's key; the unlock
     slot stays as it is, and the key of before opens nothing any more. The key, to be shown once, or nil when the vault
     or the file refuses.
     */
    func newRecoveryKey(_ main: LockVault.Slot) -> Data? {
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
                                         slots: [kept(vault, unlock: 0), nil, slot, nil])) else {
            return nil
        }
        return key
    }

    /**
     What a recovery key opens (11): both recovery slots tried, without Argon2id and without the binding, so that it
     still works once the key store lost the binding's key. The text is read as LockVault.readRecovery reads it (case,
     spaces and hyphens, O for 0, I and L for 1, Arabic-Indic digits). A recovery key that opens counts as a right PIN for
     section 6; one that does not opens nothing and counts for nothing, as it has 128 bits of its own.
     */
    func recover(_ text: String) -> LockVault.Slot? {
        guard let vault = vault(), let key = LockVault.readRecovery(text),
              let slot = LockVault.unlockWithRecovery(primitives, vault: vault, recoveryKey: key) else {
            return nil
        }
        var lock = state.load()
        _ = lock.attempt(boot: clock.boot, mono: clock.monotonic, wall: clock.wall, right: true)
        state.save(lock)
        return slot
    }

    /**
     A new PIN for the space a recovery key opened, the PIN of before not known: the unlock slot sealed again under the
     same salt and the space's key, its level kept. As changePin, without asking the PIN in force.
     */
    func setPinAfterRecovery(_ opened: LockVault.Slot, to next: String) -> Bool {
        return changePin(opened, to: next)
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

    private func write(_ bytes: Data, to url: URL) -> Bool {
        do {
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(),
                                                    withIntermediateDirectories: true,
                                                    attributes: [.protectionKey: FileProtectionType.complete])
            try bytes.write(to: url, options: [.atomic, .completeFileProtection])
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
