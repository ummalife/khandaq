package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.global_last_activity_incoming_ft_ts;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_last_activity_outgoung_ft_ts;

/**
 * KHANDAQ (task 15): what an update never cuts or covers (docs/UPDATES.md section 7): a call (ours, a group's voice
 * chat or the phone's own), a voice note being recorded, a file that is moving, and the screens that are no place for
 * it (the PIN, first launch, the crash screen, the call). While one of them holds, the window waits, the update
 * action is disabled, and Play's restart into a downloaded version waits too.
 */
final class UpdateBusy
{
    /** A file moves while its chunks went or came within this long, the group files' stall window. */
    static final long FILE_IDLE_MS = 8_000L;

    private UpdateBusy()
    {
    }

    /** Busy now; front is the screen in front, or null. Main thread (it reads the screen). */
    static boolean busy(final Context context, @Nullable final Activity front)
    {
        if (KhandaqSounds.inCall(context) || VoiceNoteRecorder.active() || filesMoving(System.currentTimeMillis()))
        {
            return true;
        }
        if (front == null || front instanceof AirUpdateRequiredActivity)
        {
            return false;
        }
        final AirBandRule.Screen screen = AirBand.screenOf(front);
        return screen == AirBandRule.Screen.GATE || screen == AirBandRule.Screen.CALL;
    }

    /**
     * A file of a one-to-one chat (the chunks Tox asked for or brought, stamped in MainActivity's callbacks) or of a
     * group (NgcGroupFileTransfer) moved within FILE_IDLE_MS. Any thread.
     */
    static boolean filesMoving(final long nowMs)
    {
        return recent(global_last_activity_outgoung_ft_ts, nowMs) || recent(global_last_activity_incoming_ft_ts, nowMs)
               || NgcGroupFileTransfer.sending(nowMs);
    }

    /**
     * A stamp of the file transfers (-1 for none) within FILE_IDLE_MS either way: a clock set back by more than that
     * does not keep an update waiting until it has caught up, and a file still moving stamps again at once.
     */
    static boolean recent(final long stampMs, final long nowMs)
    {
        final long since = nowMs - stampMs;
        return stampMs > -1L && since > -FILE_IDLE_MS && since < FILE_IDLE_MS;
    }
}
