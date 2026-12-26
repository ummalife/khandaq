package com.zoffcc.applications.trifa;

import android.app.Application;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;

import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.bare;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.source;
import static com.zoffcc.applications.trifa.ToxThreadTasksTest.count;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ: battery saving, which only a debug build has (a row of its developer settings). The loop of the tox service
 * sleeps 5 to 120 minutes with no tox_iterate, and battery_saving_can_sleep() lets it sleep again only once the time
 * our node went online and the last activity are both SECONDS_TO_STAY_ONLINE_IN_BATTERY_SAVINGS_MODE old. Right after
 * a sleep toxcore still says what it said before it, so the time our node went online is that of before the sleep. A
 * wake by the alarm, a push, the keepalive or an opened chat marks the activity, and so does the end of the sleep
 * itself, whatever ended it: after each sleep the node stays online 3 minutes before the next.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class BatterySavingWakeTest
{
    private static final String BACK = "append_logger_msg(TAG+\"::\"+\"finishBATTERYSAVINGSMODE,connectingagain\");";
    private static final String MARK = "global_last_activity_for_battery_savings_ts=System.currentTimeMillis();";

    private boolean messageViewBefore;
    private boolean groupViewBefore;
    private int callBefore;
    private boolean audioGroupBefore;
    private boolean audioNgcGroupBefore;
    private long onlineBefore;
    private long activityBefore;

    @Before
    public void setUp()
    {
        messageViewBefore = TRIFAGlobals.global_showing_messageview;
        groupViewBefore = TRIFAGlobals.global_showing_anygroupview;
        callBefore = Callstate.state;
        audioGroupBefore = Callstate.audio_group_active;
        audioNgcGroupBefore = Callstate.audio_ngc_group_active;
        onlineBefore = TRIFAGlobals.global_self_last_went_online_timestamp;
        activityBefore = TRIFAGlobals.global_last_activity_for_battery_savings_ts;
    }

    @After
    public void tearDown()
    {
        TRIFAGlobals.global_showing_messageview = messageViewBefore;
        TRIFAGlobals.global_showing_anygroupview = groupViewBefore;
        Callstate.state = callBefore;
        Callstate.audio_group_active = audioGroupBefore;
        Callstate.audio_ngc_group_active = audioNgcGroupBefore;
        TRIFAGlobals.global_self_last_went_online_timestamp = onlineBefore;
        TRIFAGlobals.global_last_activity_for_battery_savings_ts = activityBefore;
    }

    @Test
    public void the_end_of_a_sleep_keeps_the_node_online_180_s_before_the_next_sleep() throws IOException
    {
        // The return from the sleep, whatever ended it, marks the activity first, before anything of it may throw.
        final String service = bare(AntispamOnRequestTest.code(source("TrifaToxService.java")));
        final int back = service.indexOf(BACK);
        assertTrue(back > 0);
        final String ret = service.substring(back, service.indexOf("else{PowerSignals.sleeper.sleep(", back));
        assertTrue(ret, ret.startsWith(BACK + MARK));
        assertEquals(1, count(ret, "global_last_activity_for_battery_savings_ts="));

        // A sleep that ran out: our node went online and the last activity came 8 minutes ago, before the sleep; no
        // chat is open and no call goes. Unmarked, the loop sleeps again at its next pass.
        TRIFAGlobals.global_showing_messageview = false;
        TRIFAGlobals.global_showing_anygroupview = false;
        Callstate.state = 0;
        Callstate.audio_group_active = false;
        Callstate.audio_ngc_group_active = false;
        final long wake = System.currentTimeMillis();
        TRIFAGlobals.global_self_last_went_online_timestamp = wake - 490_000L;
        TRIFAGlobals.global_last_activity_for_battery_savings_ts = wake - 498_000L;
        assertTrue("unmarked, it sleeps again at once", HelperGeneric.battery_saving_can_sleep());

        // Marked as the return marks it: online until 180 s are gone, and no longer.
        TRIFAGlobals.global_last_activity_for_battery_savings_ts = System.currentTimeMillis();
        assertFalse("just back", HelperGeneric.battery_saving_can_sleep());
        TRIFAGlobals.global_last_activity_for_battery_savings_ts = System.currentTimeMillis() - 179_000L;
        assertFalse("179 s after the end of the sleep", HelperGeneric.battery_saving_can_sleep());
        TRIFAGlobals.global_last_activity_for_battery_savings_ts = System.currentTimeMillis() - 181_000L;
        assertTrue("181 s after the end of the sleep", HelperGeneric.battery_saving_can_sleep());
    }
}
