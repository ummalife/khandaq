package com.zoffcc.applications.trifa;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 6, 13.1): the wrong tries of the lock and the clocks they run on, as the
 * desktop's LockTries and tools/spaces/spaces_reference.py (Tries, RunningClock, Lock, autolock_due) have them, held to
 * the same vectors ("delay", "clocks", "autolock").
 *
 * The counter runs on the device's running time, never the wall clock: n goes back to 0 only with a right PIN (or the
 * erase), and the budget's day is 24 hours of running time. The record of the counter, with an HMAC under a key that
 * needs no PIN, and a copy of what must not go back are kept by LockStateStore (lock/state, section 6).
 */
final class LockTries
{
    static final int KEPT_WRONG_TIMES = 20;
    static final int BUDGET_TRIES = 20;
    static final long BUDGET_WINDOW = 24 * 3600;
    static final long LONG_WAIT = 3600;
    static final int ERASE_AFTER = 10;
    static final int REMAINING_FROM = 7;
    /** What a record that fails its HMAC counts as (section 6). */
    static final int FAILED_N = 5;
    /** The intervals of auto-lock the settings offer, in seconds (13.1). */
    static final int[] AUTOLOCK_INTERVALS = {0, 60, 300, 900, 1800, 3600};

    private static final byte[] RECORD_MAGIC = "KHQLST1".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] COPY_MAGIC = "KHQLSC1".getBytes(StandardCharsets.US_ASCII);
    private static final int RECORD_VERSION = 1;
    private static final int MAC_SIZE = 32;

    private LockTries()
    {
    }

    /** The wait after the n-th wrong try in a row. */
    static long stepWait(final int n)
    {
        switch (n)
        {
            case 0:
            case 1:
            case 2:
            case 3:
            case 4:
                return 0;
            case 5:
                return 30;
            case 6:
                return 60;
            case 7:
                return 300;
            case 8:
                return 900;
            case 9:
                return 1800;
            default:
                return LONG_WAIT;
        }
    }

    /** What an attempt gave. remaining is -1 when nothing is to be said of it. */
    static final class Attempt
    {
        final boolean accepted;
        final int n;
        final long wait;
        final boolean erase;
        final int remaining;
        final long running;

        Attempt(final boolean accepted, final int n, final long wait, final boolean erase, final int remaining,
                final long running)
        {
            this.accepted = accepted;
            this.n = n;
            this.wait = wait;
            this.erase = erase;
            this.remaining = remaining;
            this.running = running;
        }
    }

    /** The device's counter: n in a row, the times of the last 20 wrong ones, and the end of the wait. */
    static final class Tries
    {
        final boolean eraseOn;
        int n = 0;
        final List<Long> wrongTimes = new ArrayList<>();
        long until = 0;

        Tries(final boolean eraseOn)
        {
            this.eraseOn = eraseOn;
        }

        Attempt attempt(final long at, final boolean right)
        {
            if (at < until)
            {
                // Refused before the PIN is even read: it counts for nothing.
                return new Attempt(false, n, until - at, false, -1, at);
            }
            if (right)
            {
                n = 0;
                until = 0;
                return new Attempt(true, 0, 0, false, -1, at);
            }
            n++;
            wrongTimes.add(at);
            while (wrongTimes.size() > KEPT_WRONG_TIMES)
            {
                wrongTimes.remove(0);
            }
            int inWindow = 0;
            for (final long when : wrongTimes)
            {
                if (at - when < BUDGET_WINDOW)
                {
                    inWindow++;
                }
            }
            long wait = stepWait(n);
            if (inWindow >= BUDGET_TRIES)
            {
                wait = Math.max(wait, LONG_WAIT);
            }
            final boolean erase = eraseOn && n >= ERASE_AFTER;
            final int remaining = remaining();
            final Attempt made = new Attempt(true, n, wait, erase, remaining, at);
            if (erase)
            {
                // Every space, the vault and the keys go; the counter starts again with the lock made next.
                n = 0;
                wrongTimes.clear();
                until = 0;
            }
            else
            {
                until = at + wait;
            }
            return made;
        }

        /**
         * The tries left before the erase after the wrong tries counted so far: from the seventh in a row with erasing
         * on, else -1 (section 6). The lock screen says it for the whole wait (DESIGN-spaces.md 7.3), also when it
         * shows again during that wait.
         */
        int remaining()
        {
            return (eraseOn && n >= REMAINING_FROM && n < ERASE_AFTER) ? ERASE_AFTER - n : -1;
        }
    }

    /**
     * The device's running time in seconds: what the monotonic clock of each boot counted (one that counts sleep),
     * boots one after another. A boot id that changed, or a monotonic time below the start of this boot's count, is a
     * new boot: the count goes on from the running time written last.
     */
    static final class RunningClock
    {
        String boot = null;
        long monoBase = 0;
        long base = 0;
        long written = 0;

        long now(final String bootId, final long mono)
        {
            if (!bootId.equals(boot) || mono < monoBase)
            {
                boot = bootId;
                monoBase = mono;
                base = written;
            }
            return Math.max(written, base + mono - monoBase);
        }

        /** At every try, each time the lock screen shows or leaves, and about once a minute while it is up. */
        long write(final String bootId, final long mono)
        {
            written = now(bootId, mono);
            return written;
        }
    }

    /** The counter on the running clock. The wall time is taken and not used: moving it changes nothing. */
    static final class Lock
    {
        final RunningClock clock = new RunningClock();
        final Tries tries;

        Lock(final boolean eraseOn)
        {
            tries = new Tries(eraseOn);
        }

        Attempt attempt(final String boot, final long mono, final long wall, final boolean right)
        {
            return tries.attempt(clock.write(boot, mono), right);
        }

        /** The lock screen shown, or its minute tick: what is left of the wait. */
        long show(final String boot, final long mono, final long wall)
        {
            final long at = clock.write(boot, mono);
            return Math.max(0, tries.until - at);
        }
    }

    /**
     * Whether a space that went to the background at (leftWall, leftMono) is locked now: when either clock counted the
     * interval, at screen off when that locks, and always on a new boot (a monotonic time that is not known, null).
     * An interval the settings do not offer locks at once.
     */
    static boolean autolockDue(final int interval, final long leftWall, final Long leftMono, final long nowWall,
                               final Long nowMono, final boolean screenOff, final boolean lockAtScreenOff)
    {
        boolean offered = false;
        for (final int each : AUTOLOCK_INTERVALS)
        {
            offered |= each == interval;
        }
        if (!offered || leftMono == null || nowMono == null)
        {
            return true;
        }
        if (screenOff && lockAtScreenOff)
        {
            return true;
        }
        return nowMono - leftMono >= interval || nowWall - leftWall >= interval;
    }

    // ---- the record (section 6) ----

    /** HMAC-SHA256 under the record's key (the Keystore's in the app). */
    interface Signer
    {
        /** The 32-byte HMAC of body; null when the key store refuses. */
        byte[] mac(byte[] body);
    }

    /** The lock as bytes, with an HMAC under the signer's key; null when the signer refuses. */
    static byte[] serialize(final Lock lock, final Signer signer)
    {
        try
        {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            final DataOutputStream out = new DataOutputStream(bytes);
            out.write(RECORD_MAGIC);
            out.writeByte(RECORD_VERSION);
            out.writeInt(lock.tries.n);
            out.writeLong(lock.tries.until);
            out.writeInt(lock.tries.wrongTimes.size());
            for (final long when : lock.tries.wrongTimes)
            {
                out.writeLong(when);
            }
            out.writeBoolean(lock.clock.boot != null);
            out.writeUTF(lock.clock.boot == null ? "" : lock.clock.boot);
            out.writeLong(lock.clock.monoBase);
            out.writeLong(lock.clock.base);
            out.writeLong(lock.clock.written);
            out.flush();
            final byte[] body = bytes.toByteArray();
            final byte[] mac = signer.mac(body);
            if (mac == null || mac.length != MAC_SIZE)
            {
                return null;
            }
            final byte[] record = Arrays.copyOf(body, body.length + MAC_SIZE);
            System.arraycopy(mac, 0, record, body.length, MAC_SIZE);
            return record;
        }
        catch (IOException e)
        {
            return null;
        }
    }

    /**
     * The lock read from a record into lock; false when it is no record or its HMAC does not hold. A record that fails
     * counts as n = 5 (section 6): the caller does that with {@link #failedRecord}.
     */
    static boolean deserialize(final byte[] record, final Signer signer, final Lock lock)
    {
        if (record == null || record.length <= RECORD_MAGIC.length + MAC_SIZE
            || !Arrays.equals(Arrays.copyOf(record, RECORD_MAGIC.length), RECORD_MAGIC))
        {
            return false;
        }
        final byte[] body = Arrays.copyOf(record, record.length - MAC_SIZE);
        final byte[] mac = signer.mac(body);
        if (mac == null || !MessageDigest.isEqual(mac, Arrays.copyOfRange(record, body.length, record.length)))
        {
            return false;
        }
        try
        {
            final DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
            in.skipBytes(RECORD_MAGIC.length);
            final int version = in.readUnsignedByte();
            final int n = in.readInt();
            final long until = in.readLong();
            final int count = in.readInt();
            if (version != RECORD_VERSION || n < 0 || count < 0 || count > KEPT_WRONG_TIMES)
            {
                return false;
            }
            final List<Long> wrongTimes = new ArrayList<>();
            for (int i = 0; i < count; i++)
            {
                wrongTimes.add(in.readLong());
            }
            final boolean hasBoot = in.readBoolean();
            final String boot = in.readUTF();
            final long monoBase = in.readLong();
            final long base = in.readLong();
            final long written = in.readLong();
            if (in.available() != 0)
            {
                return false;
            }
            lock.tries.n = n;
            lock.tries.until = until;
            lock.tries.wrongTimes.clear();
            lock.tries.wrongTimes.addAll(wrongTimes);
            lock.clock.boot = hasBoot ? boot : null;
            lock.clock.monoBase = monoBase;
            lock.clock.base = base;
            lock.clock.written = written;
            return true;
        }
        catch (IOException e)
        {
            return false;
        }
    }

    /** What stands for a record that failed its HMAC: n = 5, nothing else known. */
    static Lock failedRecord(final boolean eraseOn)
    {
        final Lock lock = new Lock(eraseOn);
        lock.tries.n = FAILED_N;
        return lock;
    }

    /** The copy kept in a second place: n, the end of the wait and the running time written last. */
    static byte[] copyBytes(final Lock lock)
    {
        final byte[] out = Arrays.copyOf(COPY_MAGIC, COPY_MAGIC.length + 4 + 8 + 8);
        int at = COPY_MAGIC.length;
        for (int i = 3; i >= 0; i--)
        {
            out[at++] = (byte) (lock.tries.n >>> (8 * i));
        }
        for (int i = 7; i >= 0; i--)
        {
            out[at++] = (byte) (lock.tries.until >>> (8 * i));
        }
        for (int i = 7; i >= 0; i--)
        {
            out[at++] = (byte) (lock.clock.written >>> (8 * i));
        }
        return out;
    }

    /**
     * The copy taken into the lock read from the record: the larger n and end of the wait, and the smaller running time
     * written last. When there was no record to read (none, or one that failed), the copy's running time is taken as
     * it is: a failed record knows no time, and counting from 0 against the copy's end of the wait would make a wait as
     * long as all the running time before it. False when the copy is no copy.
     */
    static boolean takeCopy(final byte[] copy, final Lock lock, final boolean recordRead)
    {
        if (copy == null || copy.length != COPY_MAGIC.length + 20
            || !Arrays.equals(Arrays.copyOf(copy, COPY_MAGIC.length), COPY_MAGIC))
        {
            return false;
        }
        int at = COPY_MAGIC.length;
        int n = 0;
        for (int i = 0; i < 4; i++)
        {
            n = (n << 8) | (copy[at++] & 0xFF);
        }
        long until = 0;
        for (int i = 0; i < 8; i++)
        {
            until = (until << 8) | (copy[at++] & 0xFF);
        }
        long written = 0;
        for (int i = 0; i < 8; i++)
        {
            written = (written << 8) | (copy[at++] & 0xFF);
        }
        if (n < 0)
        {
            return false;
        }
        lock.tries.n = Math.max(lock.tries.n, n);
        lock.tries.until = Math.max(lock.tries.until, until);
        lock.clock.written = recordRead ? Math.min(lock.clock.written, written) : written;
        return true;
    }
}
