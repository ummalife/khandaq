package com.zoffcc.applications.trifa;

import android.app.Application;
import android.media.AudioManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.EnumSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (sounds v2, 30.11): the vibration of message notifications (docs/SOUNDS.md, rule 12): the setting, its
 * first start from the old switch, the ringer mode with Only in silent mode, the channel variants and the decision.
 * Robolectric, since the setting turns MainActivity's old switch.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class KhandaqVibrationTest
{
    private String settingBefore;
    private boolean switchBefore;

    @Before
    public void setUp()
    {
        settingBefore = KhandaqVibration.setting;
        switchBefore = MainActivity.PREF__notification_vibrate;
    }

    @After
    public void tearDown()
    {
        KhandaqVibration.setting = settingBefore;
        MainActivity.PREF__notification_vibrate = switchBefore;
    }

    @Test
    public void the_values_are_always_silent_and_never_and_anything_else_is_always()
    {
        assertEquals(Arrays.asList("always", "silent", "never"), KhandaqVibration.ALL);
        assertEquals("khandaq_vibration", KhandaqVibration.KEY);
        assertEquals("silent", KhandaqVibration.of("silent"));
        assertEquals("always", KhandaqVibration.of("sometimes"));
        assertEquals("always", KhandaqVibration.of(null));
    }

    @Test
    public void the_first_start_takes_the_old_switch_once_and_keeps_it_as_a_boolean()
    {
        final MemoryPreferences off = new MemoryPreferences();
        off.values.put(KhandaqVibration.OLD_KEY, false);
        assertEquals("never", KhandaqVibration.load(off));
        assertEquals("never", off.values.get(KhandaqVibration.KEY));
        assertFalse(MainActivity.PREF__notification_vibrate);
        assertEquals(false, off.values.get(KhandaqVibration.OLD_KEY));

        final MemoryPreferences on = new MemoryPreferences();
        on.values.put(KhandaqVibration.OLD_KEY, true);
        assertEquals("always", KhandaqVibration.load(on));
        assertTrue(MainActivity.PREF__notification_vibrate);

        final MemoryPreferences none = new MemoryPreferences();
        assertEquals("always", KhandaqVibration.load(none));
        assertEquals("always", none.values.get(KhandaqVibration.KEY));

        // Once made, the setting is read, whatever the old switch says.
        final MemoryPreferences made = new MemoryPreferences();
        made.values.put(KhandaqVibration.KEY, "silent");
        made.values.put(KhandaqVibration.OLD_KEY, false);
        final int commits = made.commits;
        assertEquals("silent", KhandaqVibration.load(made));
        assertEquals(commits, made.commits);
        assertTrue(MainActivity.PREF__notification_vibrate);
    }

    @Test
    public void a_choice_is_kept_with_the_old_switch_beside_it()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        KhandaqVibration.choose(prefs, "never");
        assertEquals("never", prefs.values.get(KhandaqVibration.KEY));
        assertEquals(false, prefs.values.get(KhandaqVibration.OLD_KEY));
        assertEquals("never", KhandaqVibration.setting);
        assertFalse(MainActivity.PREF__notification_vibrate);
        KhandaqVibration.choose(prefs, "silent");
        assertEquals(true, prefs.values.get(KhandaqVibration.OLD_KEY));
        assertEquals("silent", KhandaqVibration.setting);
        assertTrue(KhandaqVibration.concerns(KhandaqVibration.KEY));
        assertTrue(KhandaqVibration.concerns(null));
        assertFalse(KhandaqVibration.concerns("khandaq_sound_set"));
    }

    @Test
    public void always_vibrates_never_does_not_and_only_in_silent_mode_with_the_ringer_on_vibrate()
    {
        final int[] ringers = {AudioManager.RINGER_MODE_NORMAL, AudioManager.RINGER_MODE_VIBRATE,
                AudioManager.RINGER_MODE_SILENT};
        for (final int ringer : ringers)
        {
            assertTrue(KhandaqVibration.vibrates("always", ringer));
            assertFalse(KhandaqVibration.vibrates("never", ringer));
        }
        assertFalse(KhandaqVibration.vibrates("silent", AudioManager.RINGER_MODE_NORMAL));
        assertTrue(KhandaqVibration.vibrates("silent", AudioManager.RINGER_MODE_VIBRATE));
        // Fully silent: Android itself does not vibrate, and the still channel posts.
        assertFalse(KhandaqVibration.vibrates("silent", AudioManager.RINGER_MODE_SILENT));
    }

    @Test
    public void the_channel_variants_are_one_for_always_and_never_and_both_for_only_in_silent_mode()
    {
        assertEquals(EnumSet.of(SoundPolicy.Variant.VIBRATE), KhandaqVibration.variants("always"));
        assertEquals(EnumSet.of(SoundPolicy.Variant.STILL), KhandaqVibration.variants("never"));
        assertEquals(EnumSet.of(SoundPolicy.Variant.VIBRATE, SoundPolicy.Variant.STILL),
                     KhandaqVibration.variants("silent"));
    }

    @Test
    public void the_decision_vibrates_and_picks_the_variant_by_the_setting_and_the_ringer()
    {
        final Object[][] cases = {
                {"always", AudioManager.RINGER_MODE_NORMAL, true},
                {"silent", AudioManager.RINGER_MODE_NORMAL, false},
                {"silent", AudioManager.RINGER_MODE_VIBRATE, true},
                {"silent", AudioManager.RINGER_MODE_SILENT, false},
                {"never", AudioManager.RINGER_MODE_VIBRATE, false},
        };
        for (final Object[] c : cases)
        {
            final SoundPolicy.Decision decision = SoundPolicy.decision(
                    SoundPolicy.Event.MESSAGE_ARRIVED,
                    new SoundPolicy.Facts().systemNotification(true).vibration((String) c[0])
                                           .ringerMode((Integer) c[1]).nowMs(600_000L));
            assertEquals(c[0] + " " + c[1], c[2], decision.vibrates);
            assertEquals(c[0] + " " + c[1], SoundPolicy.Variant.of((Boolean) c[2]), decision.variant);
        }
        // Vibrate only of a chat wins over Never.
        assertTrue(SoundPolicy.decision(SoundPolicy.Event.MESSAGE_ARRIVED,
                                        new SoundPolicy.Facts().systemNotification(true).vibration("never")
                                                               .chatSound("vibrate").nowMs(600_000L)).vibrates);
    }
}
