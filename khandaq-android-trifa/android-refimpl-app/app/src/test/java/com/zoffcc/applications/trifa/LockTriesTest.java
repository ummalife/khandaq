package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 6, 13.1): the wrong tries, the running clock and auto-lock against the
 * cases every client reads (tools/spaces/spaces_vectors.json: "delay", "clocks", "autolock"), as the desktop's
 * locktries_test does; then the record of section 6 and its copy.
 */
public class LockTriesTest
{
    private static JsonObject vectors;

    @BeforeClass
    public static void readVectors() throws Exception
    {
        vectors = JsonParser.parseString(new String(Files.readAllBytes(
                new File("../../../tools/spaces/spaces_vectors.json").toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
    }

    private static int remainingOf(final JsonElement value)
    {
        return value.isJsonNull() ? -1 : value.getAsInt();
    }

    private static void assertAttempt(final String name, final JsonObject want, final LockTries.Attempt got)
    {
        assertEquals(name, want.get("accepted").getAsBoolean(), got.accepted);
        assertEquals(name, want.get("n").getAsInt(), got.n);
        assertEquals(name, want.get("wait").getAsLong(), got.wait);
        assertEquals(name, want.get("erase").getAsBoolean(), got.erase);
        assertEquals(name, remainingOf(want.get("remaining")), got.remaining);
    }

    @Test
    public void the_waits_and_the_budget_are_the_vectors()
    {
        for (final JsonElement element : vectors.getAsJsonArray("delay"))
        {
            final JsonObject c = element.getAsJsonObject();
            final LockTries.Tries tries = new LockTries.Tries(c.get("erase_on").getAsBoolean());
            int step = 0;
            for (final JsonElement t : c.getAsJsonArray("tries"))
            {
                final JsonObject want = t.getAsJsonObject();
                assertAttempt(c.get("name").getAsString() + " #" + step++, want,
                              tries.attempt(want.get("at").getAsLong(), want.get("right").getAsBoolean()));
            }
        }
    }

    @Test
    public void the_running_clock_is_the_vectors()
    {
        for (final JsonElement element : vectors.getAsJsonArray("clocks"))
        {
            final JsonObject c = element.getAsJsonObject();
            final LockTries.Lock lock = new LockTries.Lock(c.get("erase_on").getAsBoolean());
            int step = 0;
            for (final JsonElement s : c.getAsJsonArray("steps"))
            {
                final JsonObject want = s.getAsJsonObject();
                final String name = c.get("name").getAsString() + " #" + step++;
                final String boot = want.get("boot").getAsString();
                final long mono = want.get("mono").getAsLong();
                final long wall = want.get("wall").getAsLong();
                if ("show".equals(want.get("do").getAsString()))
                {
                    assertEquals(name, want.get("left").getAsLong(), lock.show(boot, mono, wall));
                    assertEquals(name, want.get("running").getAsLong(), lock.clock.written);
                }
                else
                {
                    final LockTries.Attempt got = lock.attempt(boot, mono, wall,
                                                               "right".equals(want.get("do").getAsString()));
                    assertAttempt(name, want, got);
                    assertEquals(name, want.get("running").getAsLong(), got.running);
                }
            }
        }
    }

    @Test
    public void auto_lock_is_due_as_the_vectors_say()
    {
        for (final JsonElement element : vectors.getAsJsonArray("autolock"))
        {
            final JsonObject c = element.getAsJsonObject();
            assertEquals(c.toString(), c.get("due").getAsBoolean(), LockTries.autolockDue(
                    c.get("interval").getAsInt(), c.get("left_wall").getAsLong(),
                    c.get("left_mono").isJsonNull() ? null : c.get("left_mono").getAsLong(),
                    c.get("now_wall").getAsLong(),
                    c.get("now_mono").isJsonNull() ? null : c.get("now_mono").getAsLong(),
                    c.get("screen_off").getAsBoolean(), c.get("lock_at_screen_off").getAsBoolean()));
        }
        // An interval the settings do not offer locks at once.
        assertTrue(LockTries.autolockDue(45, 0, 0L, 1, 1L, false, false));
    }

    private static LockTries.Signer signer(final byte b)
    {
        return body -> {
            try
            {
                final Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(new byte[]{b, b, b, b}, "HmacSHA256"));
                return mac.doFinal(body);
            }
            catch (Exception e)
            {
                return null;
            }
        };
    }

    /** Section 6: the record reads back as itself under its key, and under another key or changed it is no record. */
    @Test
    public void the_record_reads_back_only_under_its_key()
    {
        final LockTries.Lock lock = new LockTries.Lock(true);
        for (int i = 0; i < 6; i++)
        {
            lock.attempt("boot-a", 1000 + 40 * i, 0, false);
        }
        lock.show("boot-a", 1400, 0);
        final byte[] record = LockTries.serialize(lock, signer((byte) 1));
        assertNotNull(record);

        final LockTries.Lock read = new LockTries.Lock(true);
        assertTrue(LockTries.deserialize(record, signer((byte) 1), read));
        assertEquals(lock.tries.n, read.tries.n);
        assertEquals(lock.tries.until, read.tries.until);
        assertEquals(lock.tries.wrongTimes, read.tries.wrongTimes);
        assertEquals(lock.clock.boot, read.clock.boot);
        assertEquals(lock.clock.monoBase, read.clock.monoBase);
        assertEquals(lock.clock.written, read.clock.written);

        assertFalse("another key", LockTries.deserialize(record, signer((byte) 2), new LockTries.Lock(true)));
        final byte[] changed = record.clone();
        changed[12] ^= 1;
        assertFalse("a changed byte", LockTries.deserialize(changed, signer((byte) 1), new LockTries.Lock(true)));
        assertFalse("no record", LockTries.deserialize(new byte[40], signer((byte) 1), new LockTries.Lock(true)));
        assertEquals(LockTries.FAILED_N, LockTries.failedRecord(true).tries.n);
    }

    /** Section 6: the copy keeps n and the wait from going back, and the running time from going forward. */
    @Test
    public void the_copy_takes_the_larger_count_and_wait_and_the_smaller_time()
    {
        final LockTries.Lock copied = new LockTries.Lock(false);
        copied.tries.n = 7;
        copied.tries.until = 5000;
        copied.clock.written = 4000;
        final byte[] copy = LockTries.copyBytes(copied);

        // A record set back (n and the wait lowered, the running time raised): the copy wins on all three.
        final LockTries.Lock record = new LockTries.Lock(false);
        record.tries.n = 2;
        record.tries.until = 100;
        record.clock.written = 9000;
        assertTrue(LockTries.takeCopy(copy, record, true));
        assertEquals(7, record.tries.n);
        assertEquals(5000, record.tries.until);
        assertEquals(4000, record.clock.written);

        // No record to read: the copy's running time as it is.
        final LockTries.Lock failed = LockTries.failedRecord(false);
        assertTrue(LockTries.takeCopy(copy, failed, false));
        assertEquals(7, failed.tries.n);
        assertEquals(4000, failed.clock.written);

        assertFalse(LockTries.takeCopy(new byte[27], new LockTries.Lock(false), true));
        assertArrayEquals(copy, LockTries.copyBytes(record));
    }
}
