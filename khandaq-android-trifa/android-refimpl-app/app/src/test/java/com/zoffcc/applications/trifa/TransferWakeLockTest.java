package com.zoffcc.applications.trifa;

import android.app.Application;
import android.os.Looper;
import android.os.PowerManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPowerManager;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 5): a partial wake lock while the bytes of a file move
 * (TransferWakeLock): asked of the system at most once in 5 s, held 20 s past the last ask, so it goes by itself after
 * the last byte; on every path of a file, with the battery-saving mark of a group file (the source, comments left
 * out).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TransferWakeLockTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_system_is_asked_at_most_once_in_5_s_while_the_bytes_move()
    {
        final List<Long> holds = new ArrayList<>();
        final TransferWakeLock lock = new TransferWakeLock(holds::add);
        assertTrue(lock.moved(1_000L));
        assertFalse(lock.moved(1_001L));
        assertFalse(lock.moved(5_999L));
        assertTrue(lock.moved(6_000L));
        assertEquals(2, holds.size());
        assertEquals(TransferWakeLock.HOLD_MS, (long) holds.get(0));

        // The chunks of an hour, 500 a second: 720 asks, one each 5 s.
        final TransferWakeLock busy = new TransferWakeLock(ms -> { });
        int asks = 0;
        for (long t = 0L; t < 3_600_000L; t += 2L)
        {
            asks += busy.moved(t) ? 1 : 0;
        }
        assertEquals(720, asks);
        // Each ask holds it past the next one, so it never lapses while the bytes move.
        assertTrue(TransferWakeLock.HOLD_MS > TransferWakeLock.REARM_MS);
    }

    @Test
    public void it_goes_by_itself_20_s_after_the_last_byte()
    {
        final List<Long> holds = new ArrayList<>();
        final TransferWakeLock lock = new TransferWakeLock(holds::add);
        lock.moved(0L);
        // Stalled for a minute: nothing asks it again, and its last hold was for 20 s.
        assertEquals(1, holds.size());
        assertEquals(20_000L, (long) holds.get(0));
        // The bytes come back: it is asked again at once.
        assertTrue(lock.moved(60_000L));
        // A clock that went back asks again rather than waiting.
        assertTrue(lock.moved(59_000L));
    }

    @Test
    public void the_system_lock_is_held_for_its_time()
    {
        final Application app = RuntimeEnvironment.getApplication();
        final TransferWakeLock.SystemLock lock = new TransferWakeLock.SystemLock(() -> app);
        lock.hold(TransferWakeLock.HOLD_MS);
        final PowerManager.WakeLock held = ShadowPowerManager.getLatestWakeLock();
        assertNotNull(held);
        assertTrue(held.isHeld());
        assertEquals("khandaq:file_transfer", shadowOf(held).getTag());
        assertFalse(shadowOf(held).isReferenceCounted());
        // 5 s on, the next hold extends the same lock to 25 s; it goes then by itself.
        idle(5_000L);
        lock.hold(TransferWakeLock.HOLD_MS);
        assertSame(held, ShadowPowerManager.getLatestWakeLock());
        idle(16_000L);
        assertTrue("21 s: held by the second hold", held.isHeld());
        idle(5_000L);
        assertFalse("26 s: gone by itself", held.isHeld());
        // No context yet: nothing, and no crash.
        new TransferWakeLock.SystemLock(() -> null).hold(TransferWakeLock.HOLD_MS);
    }

    @Test
    public void every_path_of_a_file_holds_it() throws Exception
    {
        final String main = flat(code("MainActivity.java"));
        assertTrue(body(main, "static void android_tox_callback_file_chunk_request_cb_method(").contains(
                "global_last_activity_outgoung_ft_ts = System.currentTimeMillis(); TransferWakeLock.moved();"));
        assertTrue(body(main, "static void android_tox_callback_file_recv_chunk_cb_method(").contains(
                "global_last_activity_incoming_ft_ts = System.currentTimeMillis(); TransferWakeLock.moved();"));
        final String ngc = flat(code("NgcGroupFileTransfer.java"));
        // A chunk of a group file that comes, and each packet of one that goes, also keep the battery-saving mode
        // from sleeping, as the chunks of a person's file do.
        assertTrue(ngc.contains("global_last_activity_incoming_ft_ts = System.currentTimeMillis();"
                                + " global_last_activity_for_battery_savings_ts = asm.lastChunkTs;"
                                + " TransferWakeLock.moved();"));
        assertTrue(body(ngc, "static void spendPace(").contains(
                "lastPacketSentMs = System.currentTimeMillis(); global_last_activity_for_battery_savings_ts ="
                + " lastPacketSentMs; TransferWakeLock.moved();"));
        // Robolectric keeps no level of a wake lock: the source says it is partial.
        final String lock = flat(code("TransferWakeLock.java"));
        assertTrue(lock.contains(
                "wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, \"khandaq:file_transfer\");"));
        assertTrue(lock.contains("wakeLock.setReferenceCounted(false);"));
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private static String flat(final String text)
    {
        return text.replaceAll("\\s+", " ");
    }

    private static String code(final String file) throws Exception
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + JAVA + file);
            if (f.isFile())
            {
                return AntispamOnRequestTest.code(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            }
        }
        throw new AssertionError(file + " not found from " + new File("").getAbsolutePath());
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            if (text.charAt(i) == '{')
            {
                depth++;
            }
            else if (text.charAt(i) == '}' && --depth == 0)
            {
                return text.substring(at, i + 1);
            }
        }
        throw new AssertionError(head + " has no end");
    }
}
