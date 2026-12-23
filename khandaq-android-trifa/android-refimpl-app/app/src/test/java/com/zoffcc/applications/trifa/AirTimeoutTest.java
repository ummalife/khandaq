package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.view.accessibility.AccessibilityManager;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAccessibilityManager;

import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-05 and A-15, WCAG 2.2.1 Timing Adjustable): what goes by itself stays the time someone
 * asked the system for ("Time to take action", Android 10 and later: one time for reading, one for acting). The words
 * under a field take the time for reading, with Details the time for acting too; a video's controls take the time
 * for acting, and while TalkBack is on they stay. With nothing asked each keeps its own time: 6 s for the words, 12 s
 * with Details, Media3's 5 s for the controls. Before Android 10 nothing can be asked, and a notice with Details stays
 * while TalkBack is on, as Material's Snackbar has it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AirTimeoutTest
{
    /** Media3's own time for the controls of a video (PlayerControlView.DEFAULT_SHOW_TIMEOUT_MS). */
    private static final long CONTROLS_MS = 5000L;

    private Context app;
    private AccessibilityManager accessibility;

    @Before
    public void setUp() throws Exception
    {
        app = ApplicationProvider.getApplicationContext();
        accessibility = ShadowAccessibilityManager.getInstance(app);
    }

    @After
    public void tearDown()
    {
        talkBack(false);
    }

    @Test
    public void with_nothing_asked_each_keeps_its_own_time()
    {
        assertEquals(6000L, AirComposerNotice.stayMs(app, false));
        assertEquals(12000L, AirComposerNotice.stayMs(app, true));
        assertEquals(CONTROLS_MS, AirTimeout.controlsMs(app, CONTROLS_MS));
        assertEquals(4500L, AirTimeout.recommendedMs(app, AirBandRule.BAND_MS, true));
    }

    @Test
    public void the_words_take_the_time_asked_for_reading_and_details_the_time_asked_for_acting()
    {
        shadowOf(accessibility).setNonInteractiveUiTimeout(30_000);
        shadowOf(accessibility).setInteractiveUiTimeout(120_000);
        assertEquals(30_000L, AirComposerNotice.stayMs(app, false));
        assertEquals(120_000L, AirComposerNotice.stayMs(app, true));
        assertEquals(30_000L, AirTimeout.recommendedMs(app, 6000L, false));
        assertEquals(120_000L, AirTimeout.recommendedMs(app, AirBandRule.BAND_MS, true));

        // Details are words too: a time asked for reading that is longer than the one for acting holds them.
        shadowOf(accessibility).setInteractiveUiTimeout(0);
        assertEquals(30_000L, AirComposerNotice.stayMs(app, true));

        // A shorter time asked takes nothing away.
        shadowOf(accessibility).setNonInteractiveUiTimeout(3000);
        shadowOf(accessibility).setInteractiveUiTimeout(3000);
        assertEquals(6000L, AirComposerNotice.stayMs(app, false));
        assertEquals(12000L, AirComposerNotice.stayMs(app, true));
        assertEquals(CONTROLS_MS, AirTimeout.controlsMs(app, CONTROLS_MS));
    }

    @Test
    public void a_videos_controls_stay_while_talkback_is_on_and_take_the_time_asked_otherwise()
    {
        shadowOf(accessibility).setInteractiveUiTimeout(60_000);
        assertEquals(60_000L, AirTimeout.controlsMs(app, CONTROLS_MS));

        talkBack(true);
        assertEquals(AirTimeout.STAYS, AirTimeout.controlsMs(app, CONTROLS_MS));
        // From Android 10 a notice keeps to the time asked under TalkBack too, as Material's Snackbar does.
        assertEquals(60_000L, AirComposerNotice.stayMs(app, true));
        assertEquals(6000L, AirComposerNotice.stayMs(app, false));

        talkBack(false);
        assertEquals(60_000L, AirTimeout.controlsMs(app, CONTROLS_MS));
    }

    @Test
    @Config(sdk = 27)
    public void before_android_10_a_notice_with_details_and_a_videos_controls_stay_while_talkback_is_on()
    {
        assertEquals(12000L, AirComposerNotice.stayMs(app, true));
        assertEquals(CONTROLS_MS, AirTimeout.controlsMs(app, CONTROLS_MS));

        talkBack(true);
        assertEquals(AirTimeout.STAYS, AirComposerNotice.stayMs(app, true));
        assertEquals(AirTimeout.STAYS, AirTimeout.controlsMs(app, CONTROLS_MS));
        // Words alone, and a band, keep their own time.
        assertEquals(6000L, AirComposerNotice.stayMs(app, false));
        assertEquals(4500L, AirTimeout.recommendedMs(app, AirBandRule.BAND_MS, true));
    }

    private void talkBack(final boolean on)
    {
        shadowOf(accessibility).setEnabled(on);
        shadowOf(accessibility).setTouchExplorationEnabled(on);
    }
}
