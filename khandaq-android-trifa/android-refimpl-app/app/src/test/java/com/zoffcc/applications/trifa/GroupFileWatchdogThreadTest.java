package com.zoffcc.applications.trifa;

import android.os.Looper;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 5): the receive watchdog of group files has a thread of its own, at a
 * background priority, not the main one (HelperGroup.arm_ngc_incoming_file_timeout; where it posts is held against
 * the source in GroupFileSendWiringTest).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34)
public class GroupFileWatchdogThreadTest
{
    @Test
    public void the_watchdog_has_a_thread_of_its_own()
    {
        final Looper looper = HelperGroup.ngc_watchdog_looper();
        assertNotSame(Looper.getMainLooper(), looper);
        assertEquals("kq-ngc-watchdog", looper.getThread().getName());
        assertSame("one thread for every file", looper, HelperGroup.ngc_watchdog_looper());
    }
}
