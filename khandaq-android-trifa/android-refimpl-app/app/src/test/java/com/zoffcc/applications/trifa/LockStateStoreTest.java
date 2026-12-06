package com.zoffcc.applications.trifa;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 6, "Where it is kept"): lock/state and its copy, as the desktop's
 * LockStore keeps them: what was saved reads back; a record that fails counts as n = 5; the copy keeps the count and
 * the wait from going back when the record is set back, deleted or broken. The Keystore's key is a test key here.
 */
public class LockStateStoreTest
{
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static final LockTries.Signer SIGNER = body -> {
        try
        {
            final Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(new byte[]{9, 9, 9, 9}, "HmacSHA256"));
            return mac.doFinal(body);
        }
        catch (Exception e)
        {
            return null;
        }
    };

    private LockStateStore store(final File record, final File copy)
    {
        return new LockStateStore(record, copy, SIGNER, false);
    }

    private static LockTries.Lock sixWrong()
    {
        // Five wrong tries in a row, then a sixth once the wait of 30 seconds after the fifth is over.
        final LockTries.Lock lock = new LockTries.Lock(false);
        for (final long mono : new long[]{100, 101, 102, 103, 104, 140})
        {
            lock.attempt("boot-1", mono, 0, false);
        }
        assertEquals(6, lock.tries.n);
        return lock;
    }

    @Test
    public void nothing_kept_is_a_fresh_count_and_what_was_saved_reads_back() throws Exception
    {
        final File record = new File(folder.getRoot(), "lock/state");
        final File copy = new File(folder.getRoot(), "no_backup/lock-state-copy");
        assertEquals(0, store(record, copy).load().tries.n);
        final LockTries.Lock lock = sixWrong();
        assertTrue(store(record, copy).save(lock));
        assertTrue(record.isFile() && copy.isFile());
        final LockTries.Lock read = store(record, copy).load();
        assertEquals(6, read.tries.n);
        assertEquals(lock.tries.until, read.tries.until);
        assertEquals(lock.clock.written, read.clock.written);
        assertEquals(lock.tries.wrongTimes, read.tries.wrongTimes);
    }

    @Test
    public void a_broken_or_missing_record_counts_as_five_and_keeps_the_copys_count() throws Exception
    {
        final File record = new File(folder.getRoot(), "lock/state");
        final File copy = new File(folder.getRoot(), "no_backup/lock-state-copy");
        final LockTries.Lock two = new LockTries.Lock(false);
        two.attempt("boot-1", 100, 0, false);
        two.attempt("boot-1", 101, 0, false);
        assertTrue(store(record, copy).save(two));

        final byte[] bytes = Files.readAllBytes(record.toPath());
        bytes[10] ^= 1;
        Files.write(record.toPath(), bytes);
        assertEquals("a record that fails is n = 5", LockTries.FAILED_N, store(record, copy).load().tries.n);

        assertTrue(store(record, copy).save(sixWrong()));
        assertTrue(record.delete());
        assertEquals("deleted: the copy's 6 over the 5 of a failed record", 6, store(record, copy).load().tries.n);
    }

    @Test
    public void a_record_set_back_does_not_set_the_count_back() throws Exception
    {
        final File record = new File(folder.getRoot(), "lock/state");
        final File copy = new File(folder.getRoot(), "no_backup/lock-state-copy");
        final LockTries.Lock six = sixWrong();
        assertTrue(store(record, copy).save(six));
        final byte[] copyOfSix = Files.readAllBytes(copy.toPath());
        // The record of a fresh count, signed as the app signs it, with the copy of six beside it.
        assertTrue(store(record, copy).save(new LockTries.Lock(false)));
        Files.write(copy.toPath(), copyOfSix);
        final LockTries.Lock read = store(record, copy).load();
        assertEquals(6, read.tries.n);
        assertEquals(six.tries.until, read.tries.until);
    }

    @Test
    public void delete_takes_both_away() throws Exception
    {
        final File record = new File(folder.getRoot(), "lock/state");
        final File copy = new File(folder.getRoot(), "no_backup/lock-state-copy");
        final LockStateStore store = store(record, copy);
        assertTrue(store.save(sixWrong()));
        store.delete();
        assertTrue(!record.exists() && !copy.exists());
        assertEquals(0, store.load().tries.n);
    }
}
