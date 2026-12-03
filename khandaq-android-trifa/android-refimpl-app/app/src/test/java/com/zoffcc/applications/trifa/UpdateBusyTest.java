package com.zoffcc.applications.trifa;

import android.app.Application;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 15): a file that moves keeps the update waiting (docs/UPDATES.md section 7): a chunk of a one-to-one
 * file within 8 s, either way, or a packet of a group file. A clock set back far does not keep it waiting for hours.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class UpdateBusyTest
{
    private final long outgoing = TRIFAGlobals.global_last_activity_outgoung_ft_ts;
    private final long incoming = TRIFAGlobals.global_last_activity_incoming_ft_ts;

    @After
    public void restore()
    {
        TRIFAGlobals.global_last_activity_outgoung_ft_ts = outgoing;
        TRIFAGlobals.global_last_activity_incoming_ft_ts = incoming;
    }

    @Test
    public void aStampIsRecentWithinEightSecondsEitherWay()
    {
        final long now = 1_796_183_600_000L;
        assertFalse("no transfer yet", UpdateBusy.recent(-1L, now));
        assertTrue(UpdateBusy.recent(now, now));
        assertTrue(UpdateBusy.recent(now - UpdateBusy.FILE_IDLE_MS + 1, now));
        assertFalse(UpdateBusy.recent(now - UpdateBusy.FILE_IDLE_MS, now));
        assertTrue("the clock set back a little", UpdateBusy.recent(now + 1_000L, now));
        assertFalse("the clock set back by hours", UpdateBusy.recent(now + 3_600_000L, now));
    }

    @Test
    public void aMovingFileOfAChatOrAGroupKeepsTheUpdateWaiting()
    {
        final long now = System.currentTimeMillis();
        TRIFAGlobals.global_last_activity_outgoung_ft_ts = -1;
        TRIFAGlobals.global_last_activity_incoming_ft_ts = -1;
        assertFalse(UpdateBusy.filesMoving(now + 60_000L));
        TRIFAGlobals.global_last_activity_incoming_ft_ts = now;
        assertTrue(UpdateBusy.filesMoving(now + 1_000L));
        assertFalse(UpdateBusy.filesMoving(now + UpdateBusy.FILE_IDLE_MS + 60_000L));
        TRIFAGlobals.global_last_activity_incoming_ft_ts = -1;
        TRIFAGlobals.global_last_activity_outgoung_ft_ts = now;
        assertTrue(UpdateBusy.filesMoving(now + 1_000L));
        TRIFAGlobals.global_last_activity_outgoung_ft_ts = -1;
        // A group file: its packets stamp in NgcGroupFileTransfer.spendPace, which also spends the shared upload
        // pace, so it is not called here; sending reads the stamp with the same window.
        assertFalse(NgcGroupFileTransfer.sending(now + 3_600_000L));
    }

    @Test
    public void nothingIsRecordedWhenNoVoiceNoteIs()
    {
        assertFalse(VoiceNoteRecorder.active());
    }
}
