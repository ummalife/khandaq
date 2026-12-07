package com.zoffcc.applications.trifa;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/**
 * KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 5.4, 5.5, 6, 7.2, 13.3, 14): the lock of this phone as the PIN screen
 * uses it: the vault in files/lock/vault.bin, the wrong tries of lock/state, the binding's key in the key store, and
 * the PIN of the builds before the vault until its first right entry moves it into one.
 *
 * Its work runs off the main thread: Argon2id takes a large part of a second. Every way in and out is given, so that
 * the JVM tests run it on folders of their own with the vectors' primitives, a binding of their own and a clock they
 * set.
 * <p>
 * Without the vault (AppLockHelper.vaultOn off, which only the JVM tests do since A11; DESIGN-spaces.md 14) the PIN
 * record of the builds before is the lock: it is never moved, no vault is made or read and no key is used, and its
 * tries still wait as section 6 says, since lock/state can cost a wait at most, never the lock.
 * <p>
 * KHANDAQ (task 18, A11; docs/DESIGN-spaces.md 11): the way back. Recovery slot 0 holds the main space's SK under a
 * recovery key shown once (make, changeFormat, newRecoveryKey); a recovery key or the profile's password is tried on
 * the same counter as a PIN, and after either the lock is made anew (remake).
 */
final class LockSession
{
    /** The device's clocks (section 6): the boot, its monotonic seconds with sleep, the wall clock's seconds. */
    interface Clock
    {
        String boot();

        long monotonic();

        long wall();
    }

    /** The PIN record of the builds before the vault (AppLockHelper): a salted hash, only to be moved (14). */
    interface OldPin
    {
        boolean has();

        boolean verify(String typed);

        void clear();
    }

    /**
     * The binding's keys (5.1, 5.3). A key made again for its flag is made beside the one in use, the vault is written
     * under it, and only then does it take over; so a change cut short leaves a key that opens the vault.
     */
    interface Binding
    {
        /** The key in use. */
        LockVault.Binder binder();

        /** The keys to try, the one in use first; a second only after a key change was cut short. */
        List<LockVault.Binder> binders();

        /** binders().get(index) opened the vault: that key is the one in use from now on, and any other goes. */
        void opened(int index);

        /** The key in use made when there is none; false when the key store cannot. */
        boolean ensureKey();

        /** The phone has a screen lock now, and the key in use was made without the unlocked-only flag (5.1). */
        boolean dueForFlag();

        /** A new key beside the one in use, with the flag where the phone has a screen lock; null when none made. */
        LockVault.Binder stageKey();

        /** The staged key is the one in use from now on, and the old one goes. */
        void commitStaged();

        /** Every key of the binding taken away. */
        void deleteKeys();
    }

    /** What an attempt gave. */
    static final class Result
    {
        /** The space that opened, or null; null too for a right PIN of the builds before whose vault was not made. */
        final LockVault.Slot opened;
        /** The PIN was right. */
        final boolean right;
        /** A wait refused the try before it was read: it counts for nothing. */
        final boolean refusedByWait;
        /** The key store gave no answer, or the vault is one this binding cannot read: nothing checked or counted. */
        final boolean noAnswer;
        /** The wait now, in seconds; 0 when there is none. */
        final long wait;
        /** Tries left before Erase everything, or -1 when nothing is to be said of it. */
        final int remaining;
        final boolean erase;
        /** What was typed for a recovery key is none (11): nothing was checked or counted. */
        final boolean notRecoveryKey;

        Result(final LockVault.Slot opened, final boolean right, final boolean refusedByWait, final boolean noAnswer,
               final long wait, final int remaining, final boolean erase)
        {
            this(opened, right, refusedByWait, noAnswer, wait, remaining, erase, false);
        }

        Result(final LockVault.Slot opened, final boolean right, final boolean refusedByWait, final boolean noAnswer,
               final long wait, final int remaining, final boolean erase, final boolean notRecoveryKey)
        {
            this.opened = opened;
            this.right = right;
            this.refusedByWait = refusedByWait;
            this.noAnswer = noAnswer;
            this.wait = wait;
            this.remaining = remaining;
            this.erase = erase;
            this.notRecoveryKey = notRecoveryKey;
        }
    }

    /** The profile's password tried off the main thread (11): whether it opens the profile. */
    interface PasswordCheck
    {
        boolean opens();
    }

    private final File vaultFile;
    private final LockStateStore state;
    private final LockVault.Primitives primitives;
    private final Binding binding;
    private final Clock clock;
    private final OldPin oldPin;
    /** The KDF's parameters of a vault made here (5.2): the vault's defaults, smaller in the JVM tests. */
    private final int passes;
    private final int memoryKib;
    /** The vault is in use; without it, the PIN record is the lock. */
    private final boolean vaultOn;

    LockSession(final File vaultFile, final LockStateStore state, final LockVault.Primitives primitives,
                final Binding binding, final Clock clock, final OldPin oldPin)
    {
        this(vaultFile, state, primitives, binding, clock, oldPin, LockVault.DEFAULT_PASSES,
             LockVault.DEFAULT_MEMORY_KIB);
    }

    LockSession(final File vaultFile, final LockStateStore state, final LockVault.Primitives primitives,
                final Binding binding, final Clock clock, final OldPin oldPin, final int passes, final int memoryKib)
    {
        this(vaultFile, state, primitives, binding, clock, oldPin, passes, memoryKib, true);
    }

    LockSession(final File vaultFile, final LockStateStore state, final LockVault.Primitives primitives,
                final Binding binding, final Clock clock, final OldPin oldPin, final int passes, final int memoryKib,
                final boolean vaultOn)
    {
        this.vaultOn = vaultOn;
        this.vaultFile = vaultFile;
        this.state = state;
        this.primitives = primitives;
        this.binding = binding;
        this.clock = clock;
        this.oldPin = oldPin;
        this.passes = passes;
        this.memoryKib = memoryKib;
    }

    /** A vault this version reads, or null; null too without the vault. */
    byte[] vault()
    {
        if (!vaultOn)
        {
            return null;
        }
        try
        {
            final byte[] bytes = vaultFile.isFile() ? Files.readAllBytes(vaultFile.toPath()) : null;
            return LockVault.readHeader(bytes) != null ? bytes : null;
        }
        catch (IOException e)
        {
            return null;
        }
    }

    /** A lock to open: the vault, or the PIN of the builds before it. */
    boolean hasLock()
    {
        return vault() != null || oldPin.has();
    }

    /** The input of the lock: the vault's, or 4 digits for the PIN of the builds before it (14); -1 without a lock. */
    int format()
    {
        final LockVault.Header header = LockVault.readHeader(vault());
        if (header != null)
        {
            return header.format;
        }
        return oldPin.has() ? LockVault.FORMAT_FOUR : -1;
    }

    /** What is left of a wait, in seconds, the lock screen shown or left (section 6: the running clock written). */
    long waitLeft()
    {
        final LockTries.Lock lock = state.load();
        final long left = lock.show(clock.boot(), clock.monotonic(), clock.wall());
        state.save(lock);
        return left;
    }

    /**
     * One try with what was typed: refused by a wait before it is read; else the vault (or the old PIN) asked, and the
     * answer counted on the running clock. A right old PIN makes the vault, format 4 and level 1, and removes the old
     * record (14). The work up to the answer is the same for every input of the format.
     */
    Result attempt(final String typed)
    {
        final LockTries.Lock lock = state.load();
        final long left = lock.show(clock.boot(), clock.monotonic(), clock.wall());
        if (left > 0)
        {
            state.save(lock);
            return new Result(null, false, true, false, left, -1, false);
        }
        final byte[] vault = vault();
        LockVault.Slot opened = null;
        final boolean right;
        if (vault != null)
        {
            final Opening opening = open(vault, typed);
            if (opening.noAnswer)
            {
                state.save(lock);
                return new Result(null, false, false, true, 0, -1, false);
            }
            opened = opening.slot;
            right = opened != null;
        }
        else
        {
            right = oldPin.has() && oldPin.verify(typed);
        }
        final LockTries.Attempt counted = lock.attempt(clock.boot(), clock.monotonic(), clock.wall(), right);
        state.save(lock);
        if (right && vault == null && vaultOn)
        {
            // The first right PIN after the update: the vault of 14, then the old record goes. When the vault cannot be
            // made now, the PIN still opens, and the old record stays for the next try.
            opened = make(typed, LockVault.FORMAT_FOUR);
            if (opened != null)
            {
                oldPin.clear();
            }
        }
        return new Result(opened, right, false, false, counted.wait, counted.remaining, counted.erase);
    }

    /**
     * KHANDAQ (task 18, A5; docs/DESIGN-spaces.md 9.1): the slot biometrics unwrapped (lock/bio.bin, the prompt
     * answered) counts as a right PIN for section 6: the count goes back to 0. During a wait it is refused as a typed
     * PIN is, and counts for nothing; without the vault there is no slot to open.
     */
    Result biometricOpened(final LockVault.Slot slot)
    {
        if (!vaultOn || vault() == null)
        {
            return new Result(null, false, false, true, 0, -1, false);
        }
        final LockTries.Lock lock = state.load();
        final LockTries.Attempt counted = lock.attempt(clock.boot(), clock.monotonic(), clock.wall(), true);
        state.save(lock);
        if (!counted.accepted)
        {
            return new Result(null, false, true, false, counted.wait, -1, false);
        }
        return new Result(slot, true, false, false, 0, -1, false);
    }

    /**
     * A new lock for the main space, level 1: its space key, a salt, the binding's key, the main unlock slot under
     * typed; the other slots random. The slot that opened, or null when the input is not one of the format or the key
     * store or the file refuses.
     */
    LockVault.Slot make(final String typed, final int format)
    {
        return make(typed, format, null);
    }

    /**
     * A new lock as make(typed, format), and recovery slot 0 under recoveryKey (16 bytes, newRecoveryKeyBytes) when
     * it is given: the key the person is shown once (11). Without one, that slot is random bytes like an empty one.
     */
    LockVault.Slot make(final String typed, final int format, final byte[] recoveryKey)
    {
        if (!vaultOn)
        {
            return null;
        }
        final byte[] input = LockVault.normalizeInput(typed, format);
        if (input == null || !binding.ensureKey())
        {
            return null;
        }
        final LockVault.Binder binder = binding.binder();
        final byte[] salt = primitives.random(LockVault.SALT_SIZE);
        final byte[] header = LockVault.headerBytes(new LockVault.Header(passes, memoryKib, salt, binder.binding(),
                                                                         format));
        final byte[] sk = primitives.random(LockVault.KEY_SIZE);
        final byte[] slot = sealMain(header, input, binder, sk, 1);
        Arrays.fill(input, (byte) 0);
        final byte[] recovery = recoveryKey != null ? sealRecovery(header, recoveryKey, sk, 1) : null;
        if (slot == null || (recoveryKey != null && recovery == null)
            || !write(LockVault.buildVault(primitives, header, new byte[][]{slot, null, recovery, null})))
        {
            Arrays.fill(sk, (byte) 0);
            return null;
        }
        return new LockVault.Slot(0, LockVault.KIND_MAIN, 1, new byte[LockVault.SPACE_ID_SIZE], sk);
    }

    /** A new recovery key: 16 random bytes, shown once and kept nowhere but as the key of its slot (11). */
    byte[] newRecoveryKeyBytes()
    {
        return primitives.random(LockVault.RECOVERY_KEY_SIZE);
    }

    /**
     * Why next may not become the PIN of the open main space (7.2): "weak" for a PIN of the weak list or a password
     * the rule refuses, "opens_other" for one that opens the other slot; null when it may. The same words for all.
     */
    String changeRefusal(final String next)
    {
        final byte[] vault = vault();
        final LockVault.Header header = LockVault.readHeader(vault);
        if (header == null)
        {
            return null;
        }
        if (header.format == LockVault.FORMAT_PASSWORD && LockVault.passwordProblem(next) != null)
        {
            return "weak";
        }
        return LockVault.setRefusal(primitives, binding.binder(), vault, next, 0);
    }

    /**
     * The main space's PIN changed to next, the main space open (13.3: its slot sealed again under the same salt).
     * Where the phone has a screen lock now and the key was made without the flag, a new key is made beside the old
     * one, the slot is sealed under it, and it takes over once the vault is written (5.1): with the main slot alone in
     * the vault, nothing else needs the old key. When no new key can be made, the change is made under the old one and
     * the flag waits for the next change. False when the vault, the key store or the file refuses.
     */
    boolean changePin(final LockVault.Slot main, final String next)
    {
        final byte[] vault = vault();
        final LockVault.Header header = LockVault.readHeader(vault);
        if (header == null || main.index != 0 || main.kind != LockVault.KIND_MAIN)
        {
            return false;
        }
        final byte[] input = LockVault.normalizeInput(next, header.format);
        if (input == null)
        {
            return false;
        }
        final LockVault.Binder staged = binding.dueForFlag() ? binding.stageKey() : null;
        final byte[] head = Arrays.copyOf(vault, LockVault.HEADER_SIZE);
        final byte[] slot = sealMain(head, input, staged != null ? staged : binding.binder(), main.sk, main.level);
        Arrays.fill(input, (byte) 0);
        // The main slot sealed again; recovery slot 0 kept as it is, whatever it holds, as only the person knows its
        // key (A11); the second space's slots drawn anew until the second space (A9) passes in what they hold.
        if (slot == null || !write(LockVault.buildVault(primitives, head,
                                                        new byte[][]{slot, null, keptRecovery(vault), null})))
        {
            return false;
        }
        if (staged != null)
        {
            binding.commitStaged();
        }
        return true;
    }

    /**
     * Why next may not become the PIN or password of the open main space in another format (7.2): "weak" for a PIN
     * of the weak list, one that is not a PIN of that format, or a password the rule refuses; null when it may. The
     * vault is made again in the new format (changeFormat), so no other slot can open with it.
     */
    static String formatRefusal(final String next, final int format)
    {
        if (format == LockVault.FORMAT_PASSWORD)
        {
            return LockVault.passwordProblem(next) != null ? "weak" : null;
        }
        if (format != LockVault.FORMAT_FOUR && format != LockVault.FORMAT_SIX)
        {
            return "weak";
        }
        final String pin = LockVault.normalizePin(next, format);
        return pin == null || LockVault.weakReason(pin) != null ? "weak" : null;
    }

    /**
     * KHANDAQ (task 18; docs/DESIGN-spaces.md 7.2, 13.3): another input format for the open main space. Every slot
     * needs its PIN again in the new format, so the vault is made again: a new salt and the format in its header, the
     * main slot sealed under next with the SK and the level it had, so key.bin (level 2) and lock/bio.bin still open
     * with that SK; every other slot drawn anew, as a header that changed leaves no other slot that opens (a second
     * space's would need its own PIN, 13.3). The binding's key is made again for its flag where due, as in changePin.
     * False when the vault, the input, the key store or the file refuses; the vault in force is then left as it was.
     */
    boolean changeFormat(final LockVault.Slot main, final String next, final int format)
    {
        return changeFormat(main, next, format, null);
    }

    /**
     * changeFormat with recovery slot 0 under recoveryKey (A11): the header changed, so the key the person had opens
     * nothing any more and a new one is shown (11). Without one, that slot is random bytes like an empty one.
     */
    boolean changeFormat(final LockVault.Slot main, final String next, final int format, final byte[] recoveryKey)
    {
        final byte[] vault = vault();
        final LockVault.Header header = LockVault.readHeader(vault);
        if (header == null || main.index != 0 || main.kind != LockVault.KIND_MAIN || formatRefusal(next, format) != null)
        {
            return false;
        }
        final byte[] input = LockVault.normalizeInput(next, format);
        if (input == null)
        {
            return false;
        }
        final LockVault.Binder staged = binding.dueForFlag() ? binding.stageKey() : null;
        final LockVault.Binder binder = staged != null ? staged : binding.binder();
        final byte[] head = LockVault.headerBytes(new LockVault.Header(header.passes, header.memoryKib,
                                                                       primitives.random(LockVault.SALT_SIZE),
                                                                       binder.binding(), format));
        final byte[] slot = sealMain(head, input, binder, main.sk, main.level);
        Arrays.fill(input, (byte) 0);
        final byte[] recovery = recoveryKey != null ? sealRecovery(head, recoveryKey, main.sk, main.level) : null;
        if (slot == null || (recoveryKey != null && recovery == null)
            || !write(LockVault.buildVault(primitives, head, new byte[][]{slot, null, recovery, null})))
        {
            return false;
        }
        if (staged != null)
        {
            binding.commitStaged();
        }
        return true;
    }

    // ---- the way back (task 18, A11; docs/DESIGN-spaces.md 11) ----

    /**
     * A new recovery key for the open main space: recovery slot 0 sealed again under it, with the SK and the level of
     * main, so the key the person had opens nothing from then; the main slot is kept as it is. False when the vault or
     * the file refuses.
     */
    boolean newRecoveryKey(final LockVault.Slot main, final byte[] recoveryKey)
    {
        final byte[] vault = vault();
        if (LockVault.readHeader(vault) == null || main.index != 0 || main.kind != LockVault.KIND_MAIN)
        {
            return false;
        }
        final byte[] head = Arrays.copyOf(vault, LockVault.HEADER_SIZE);
        final byte[] recovery = sealRecovery(head, recoveryKey, main.sk, main.level);
        final int at = LockVault.slotOffset(LockVault.UNLOCK, 0);
        return recovery != null && write(LockVault.buildVault(primitives, head, new byte[][]{
                Arrays.copyOfRange(vault, at, at + LockVault.SLOT_SIZE), null, recovery, null}));
    }

    /**
     * A recovery key typed at the lock (11): refused by a wait before it is read, like a PIN; text that is no recovery
     * key (its length, a character or its check) is said so and counts for nothing; a key that reads is tried on both
     * recovery slots and counted, right or wrong, on the one counter of section 6.
     */
    Result attemptRecovery(final String typed)
    {
        final LockTries.Lock lock = state.load();
        final long left = lock.show(clock.boot(), clock.monotonic(), clock.wall());
        if (left > 0)
        {
            state.save(lock);
            return new Result(null, false, true, false, left, -1, false);
        }
        final byte[] key = LockVault.readRecovery(typed);
        if (key == null)
        {
            state.save(lock);
            return new Result(null, false, false, false, 0, -1, false, true);
        }
        final byte[] vault = vault();
        final LockVault.Slot opened = vault != null ? LockVault.unlockWithRecovery(primitives, vault, key) : null;
        Arrays.fill(key, (byte) 0);
        final LockTries.Attempt counted = lock.attempt(clock.boot(), clock.monotonic(), clock.wall(), opened != null);
        state.save(lock);
        return new Result(opened, opened != null, false, false, counted.wait, counted.remaining, counted.erase);
    }

    /**
     * The profile's password typed at the lock (11), where the profile has one: refused by a wait like a PIN, then
     * check runs and its answer is counted on the one counter. It opens no slot: the lock is made anew after it.
     */
    Result attemptPassword(final PasswordCheck check)
    {
        final LockTries.Lock lock = state.load();
        final long left = lock.show(clock.boot(), clock.monotonic(), clock.wall());
        if (left > 0)
        {
            state.save(lock);
            return new Result(null, false, true, false, left, -1, false);
        }
        final boolean right = check.opens();
        final LockTries.Attempt counted = lock.attempt(clock.boot(), clock.monotonic(), clock.wall(), right);
        state.save(lock);
        return new Result(null, right, false, false, counted.wait, counted.remaining, counted.erase);
    }

    /**
     * The lock made anew after a recovery key or the profile's password opened it (11), in the format in force: a new
     * salt, a new key of the binding (the one in use may be what was lost, 16.9), the main slot under typed at level,
     * recovery slot 0 under recoveryKey, the other slots drawn anew; the PIN record of the builds before goes. sk is
     * the space key the recovery slot gave, so key.bin and lock/bio.bin open as before; null after the profile's
     * password, which opens no slot: a new one is drawn. The slot that opens now, or null when the input is refused
     * (7.2) or the key store or the file refuses; the lock in force is then left as it was.
     */
    LockVault.Slot remake(final byte[] sk, final int level, final String typed, final byte[] recoveryKey)
    {
        final int format = format();
        if (!vaultOn || format < 0 || (level != 1 && level != 2) || formatRefusal(typed, format) != null)
        {
            return null;
        }
        final byte[] input = LockVault.normalizeInput(typed, format);
        LockVault.Binder staged = binding.stageKey();
        final LockVault.Binder binder = staged != null ? staged : binding.ensureKey() ? binding.binder() : null;
        if (input == null || binder == null)
        {
            return null;
        }
        final LockVault.Header old = LockVault.readHeader(vault());
        final byte[] header = LockVault.headerBytes(new LockVault.Header(old != null ? old.passes : passes,
                                                                         old != null ? old.memoryKib : memoryKib,
                                                                         primitives.random(LockVault.SALT_SIZE),
                                                                         binder.binding(), format));
        final byte[] key = sk != null ? Arrays.copyOf(sk, sk.length) : primitives.random(LockVault.KEY_SIZE);
        final byte[] slot = sealMain(header, input, binder, key, level);
        Arrays.fill(input, (byte) 0);
        final byte[] recovery = recoveryKey != null ? sealRecovery(header, recoveryKey, key, level) : null;
        if (slot == null || (recoveryKey != null && recovery == null)
            || !write(LockVault.buildVault(primitives, header, new byte[][]{slot, null, recovery, null})))
        {
            Arrays.fill(key, (byte) 0);
            return null;
        }
        if (staged != null)
        {
            binding.commitStaged();
        }
        oldPin.clear();
        return new LockVault.Slot(0, LockVault.KIND_MAIN, level, new byte[LockVault.SPACE_ID_SIZE], key);
    }

    /** Recovery slot 0 of the main space under header: SK and level under the key recoveryKey gives; null if not. */
    private byte[] sealRecovery(final byte[] header, final byte[] recoveryKey, final byte[] sk, final int level)
    {
        if (recoveryKey == null || recoveryKey.length != LockVault.RECOVERY_KEY_SIZE)
        {
            return null;
        }
        final byte[] key = LockVault.recoverySlotKey(recoveryKey, 0);
        final byte[] plain = LockVault.slotPlain(LockVault.KIND_MAIN, level, new byte[LockVault.SPACE_ID_SIZE], sk);
        final byte[] slot = LockVault.sealSlot(primitives, header, LockVault.RECOVERY, 0, key,
                                               primitives.random(LockVault.NONCE_SIZE), plain);
        Arrays.fill(key, (byte) 0);
        Arrays.fill(plain, (byte) 0);
        return slot;
    }

    /** Recovery slot 0 as vault holds it: kept when another slot is written, since only the person knows its key. */
    private static byte[] keptRecovery(final byte[] vault)
    {
        final int at = LockVault.slotOffset(LockVault.RECOVERY, 0);
        return Arrays.copyOfRange(vault, at, at + LockVault.SLOT_SIZE);
    }

    // ---- level 2 (task 18, A7; docs/DESIGN-spaces.md 5.1, 5.6) ----

    /**
     * key.bin of the main space, beside the vault until the spaces have folders of their own (A8): the profile secret
     * (the database key) under the space's SK. It exists only at level 2, so it is also what says, before any PIN,
     * that the main space is at level 2: the level in the slot can be read only with the PIN.
     */
    File keyFile()
    {
        return new File(vaultFile.getParentFile(), "key.bin");
    }

    /** The main space is at level 2: the vault in use and key.bin there. */
    boolean levelTwo()
    {
        return vaultOn && keyFile().isFile();
    }

    /** The profile secret of the open main space, from key.bin; null when there is none or it does not open. */
    byte[] profileSecret(final LockVault.Slot main)
    {
        if (!vaultOn || main.index != 0)
        {
            return null;
        }
        try
        {
            final File file = keyFile();
            return file.isFile() ? LockVault.openProfileSecret(primitives, main.sk, main.spaceId,
                                                                Files.readAllBytes(file.toPath())) : null;
        }
        catch (IOException e)
        {
            return null;
        }
    }

    /** key.bin written for the open main space: the profile secret under its SK; false when it could not be. */
    boolean writeProfileSecret(final LockVault.Slot main, final byte[] secret)
    {
        if (!vaultOn || main.index != 0 || secret == null || secret.length == 0)
        {
            return false;
        }
        final byte[] sealed = LockVault.sealProfileSecret(primitives, main.sk, main.spaceId,
                                                          primitives.random(LockVault.NONCE_SIZE), secret);
        return sealed != null && writeFile(keyFile(), sealed);
    }

    /** key.bin taken away: back at level 1, once a device copy of the secret is written again. */
    void removeProfileSecret()
    {
        // noinspection ResultOfMethodCallIgnored
        keyFile().delete();
    }

    /**
     * The main slot sealed again with level, under the same PIN, typed: checked first to open the same space, so
     * a level never moves with a PIN that is not the one in force. False when it does not open it, or the key store or
     * the file refuses.
     */
    boolean setLevel(final LockVault.Slot main, final String typed, final int level)
    {
        final byte[] vault = vault();
        final LockVault.Header header = LockVault.readHeader(vault);
        if (header == null || main.index != 0 || main.kind != LockVault.KIND_MAIN || (level != 1 && level != 2))
        {
            return false;
        }
        final LockVault.Slot check = LockVault.unlock(primitives, binding.binder(), vault, typed);
        final boolean same = check != null && check.index == 0 && Arrays.equals(check.sk, main.sk);
        if (check != null)
        {
            check.wipe();
        }
        final byte[] input = same ? LockVault.normalizeInput(typed, header.format) : null;
        if (input == null)
        {
            return false;
        }
        final byte[] head = Arrays.copyOf(vault, LockVault.HEADER_SIZE);
        final byte[] slot = sealMain(head, input, binding.binder(), main.sk, level);
        Arrays.fill(input, (byte) 0);
        // Recovery slot 0 kept, the second space's slots drawn anew, as in changePin.
        return slot != null && write(LockVault.buildVault(primitives, head,
                                                          new byte[][]{slot, null, keptRecovery(vault), null}));
    }

    /**
     * The lock taken away: the vault, the wrong tries, the binding's keys and the old record; without the vault, the
     * record and its wrong tries.
     */
    void remove()
    {
        if (vaultOn)
        {
            // noinspection ResultOfMethodCallIgnored
            vaultFile.delete();
            // noinspection ResultOfMethodCallIgnored
            keyFile().delete();
            binding.deleteKeys();
        }
        state.delete();
        oldPin.clear();
    }

    /** What the vault said to an input: the slot it opened, or that the key store gave no answer. */
    private static final class Opening
    {
        final LockVault.Slot slot;
        final boolean noAnswer;

        Opening(final LockVault.Slot slot, final boolean noAnswer)
        {
            this.slot = slot;
            this.noAnswer = noAnswer;
        }
    }

    /**
     * LockVault.unlock with every key of the binding: Argon2id once, then each key's Y on both unlock slots, the key in
     * use first. Without any key that answers, nothing was checked.
     */
    private Opening open(final byte[] vault, final String typed)
    {
        final LockVault.Header header = LockVault.readHeader(vault);
        final byte[] input = LockVault.normalizeInput(typed, header.format);
        if (input == null)
        {
            // Not an input of the format: wrong, as every input the vault does not open.
            return new Opening(null, false);
        }
        final byte[] x = primitives.argon2id(input, header.salt, header.passes, header.memoryKib);
        Arrays.fill(input, (byte) 0);
        if (x == null)
        {
            return new Opening(null, true);
        }
        try
        {
            final List<LockVault.Binder> binders = binding.binders();
            boolean answered = false;
            for (int i = 0; i < binders.size(); i++)
            {
                final LockVault.Binder binder = binders.get(i);
                if (binder.binding() != header.binding)
                {
                    continue;
                }
                final byte[] y = binder.bind(x);
                if (y == null)
                {
                    continue;
                }
                answered = true;
                final LockVault.Slot slot = LockVault.unlockWithY(primitives, vault, y);
                Arrays.fill(y, (byte) 0);
                if (slot != null)
                {
                    if (binders.size() > 1)
                    {
                        binding.opened(i);
                    }
                    return new Opening(slot, false);
                }
            }
            return new Opening(null, !answered);
        }
        finally
        {
            Arrays.fill(x, (byte) 0);
        }
    }

    private byte[] sealMain(final byte[] header, final byte[] input, final LockVault.Binder binder, final byte[] sk,
                            final int level)
    {
        final LockVault.Header read = LockVault.readHeader(Arrays.copyOf(header, LockVault.VAULT_SIZE));
        if (read == null)
        {
            return null;
        }
        final byte[] x = primitives.argon2id(input, read.salt, read.passes, read.memoryKib);
        if (x == null)
        {
            return null;
        }
        final byte[] y = binder.bind(x);
        Arrays.fill(x, (byte) 0);
        if (y == null)
        {
            return null;
        }
        final byte[] key = LockVault.unlockKey(y, 0);
        Arrays.fill(y, (byte) 0);
        final byte[] plain = LockVault.slotPlain(LockVault.KIND_MAIN, level, new byte[LockVault.SPACE_ID_SIZE], sk);
        final byte[] slot = LockVault.sealSlot(primitives, header, LockVault.UNLOCK, 0, key,
                                               primitives.random(LockVault.NONCE_SIZE), plain);
        Arrays.fill(key, (byte) 0);
        Arrays.fill(plain, (byte) 0);
        return slot;
    }

    /** Written beside, synced, then renamed over: a crash leaves the old vault or the new one, never half. */
    private boolean write(final byte[] bytes)
    {
        return writeFile(vaultFile, bytes);
    }

    private static boolean writeFile(final File target, final byte[] bytes)
    {
        final File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs())
        {
            return false;
        }
        final File next = new File(target.getPath() + ".new");
        try (FileOutputStream out = new FileOutputStream(next))
        {
            out.write(bytes);
            out.getFD().sync();
        }
        catch (IOException e)
        {
            return false;
        }
        return next.renameTo(target);
    }
}
