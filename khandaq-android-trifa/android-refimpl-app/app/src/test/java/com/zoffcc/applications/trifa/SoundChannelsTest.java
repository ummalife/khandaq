package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.KhandaqPush;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (sounds, 29.11): the Khandaq notification sound is the default of the channels that ring (docs/SOUNDS.md,
 * rule 7): the two message channels, requests and the wake notifications. Their sound cannot change once they exist,
 * so they come under new ids, take over what the old channels had and delete them. A sound picked in the app stays,
 * and the picker lists Khandaq first. A plain Application, so that only these tests make channels.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SoundChannelsTest
{
    private static final Uri PICKED = Uri.parse("content://media/internal/audio/media/42");
    private static final Uri SET_IN_PHONE = Uri.parse("content://media/internal/audio/media/77");

    private Context context;
    private NotificationManager nm;
    private SharedPreferences prefs;
    private Uri khandaq;
    private Uri phoneDefault;

    /**
     * The app's own strings are not in Robolectric's resources here (the unit tests do not include the Android
     * resources): the two these tests read are given as values/strings.xml has them, any other as its id.
     */
    private static Context context()
    {
        final Context base = ApplicationProvider.getApplicationContext();
        final Resources real = base.getResources();
        final Resources strings = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                if (id == R.string.notification_app_title)
                {
                    return "Khandaq";
                }
                if (id == R.string.pref_ringtone_silent)
                {
                    return "Silent";
                }
                return "string " + id;
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return strings;
            }
        };
    }

    @Before
    public void setUp()
    {
        context = context();
        nm = context.getSystemService(NotificationManager.class);
        prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().clear().commit();
        khandaq = HelperMsgNotification.khandaq_notification_sound_uri(context);
        phoneDefault = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
    }

    private void makeChannels()
    {
        HelperMsgNotification.ensure_notification_channels(context, nm);
        MainApplication.ensureFcmNotificationChannel(context);
    }

    private static final String[] RINGING = {HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE,
            HelperMsgNotification.CHANNEL_ID_MSG_SOUND, HelperMsgNotification.CHANNEL_ID_REQUESTS,
            KhandaqPush.FCM_WAKE_CHANNEL_ID};
    private static final String[] LEGACY = {HelperMsgNotification.LEGACY_CHANNEL_ID_MSG_SOUND_AND_VIBRATE,
            HelperMsgNotification.LEGACY_CHANNEL_ID_MSG_SOUND, HelperMsgNotification.LEGACY_CHANNEL_ID_REQUESTS,
            KhandaqPush.LEGACY_FCM_WAKE_CHANNEL_ID};

    private NotificationChannel legacy(final String id, final int importance, @androidx.annotation.Nullable final Uri sound)
    {
        final NotificationChannel channel = new NotificationChannel(id, id, importance);
        channel.setSound(sound, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build());
        nm.createNotificationChannel(channel);
        return nm.getNotificationChannel(id);
    }

    @Test
    public void the_sound_is_res_raw_khandaq_notification_by_its_name()
    {
        assertEquals("android.resource://" + context.getPackageName() + "/raw/khandaq_notification",
                     khandaq.toString());
        // R.raw names the file; the URI names it the same way.
        assertTrue(R.raw.khandaq_notification != 0);
        assertEquals("khandaq_notification", HelperMsgNotification.KHANDAQ_NOTIFICATION_SOUND);
    }

    @Test
    public void a_new_install_rings_with_the_khandaq_sound()
    {
        makeChannels();
        for (final String id : RINGING)
        {
            final NotificationChannel channel = nm.getNotificationChannel(id);
            assertEquals(id, khandaq, channel.getSound());
            assertEquals(id, NotificationManager.IMPORTANCE_HIGH, channel.getImportance());
            assertEquals(id, AudioAttributes.USAGE_NOTIFICATION, channel.getAudioAttributes().getUsage());
        }
        assertTrue(nm.getNotificationChannel(HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE).shouldVibrate());
        assertFalse(nm.getNotificationChannel(HelperMsgNotification.CHANNEL_ID_MSG_SOUND).shouldVibrate());
        // The channels without a sound keep their ids.
        assertNull(nm.getNotificationChannel("khandaq_msg_vibrate_v2").getSound());
        assertNull(nm.getNotificationChannel("khandaq_msg_silent_v2").getSound());
        assertEquals(HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE,
                     HelperMsgNotification.message_channel_id(context, nm, true, true));
        assertEquals(HelperMsgNotification.CHANNEL_ID_MSG_SOUND,
                     HelperMsgNotification.message_channel_id(context, nm, true, false));
        for (final String id : LEGACY)
        {
            assertNull(id, nm.getNotificationChannel(id));
        }
    }

    @Test
    public void an_update_carries_importance_and_vibration_over_and_deletes_the_old_channels()
    {
        final NotificationChannel soundAndVibrate = legacy(LEGACY[0], NotificationManager.IMPORTANCE_LOW, phoneDefault);
        soundAndVibrate.setVibrationPattern(new long[]{0, 700, 200, 700});
        final NotificationChannel soundOnly = legacy(LEGACY[1], NotificationManager.IMPORTANCE_DEFAULT, phoneDefault);
        soundOnly.enableVibration(true);
        final NotificationChannel requests = legacy(LEGACY[2], NotificationManager.IMPORTANCE_HIGH, phoneDefault);
        requests.enableVibration(false);
        legacy(LEGACY[3], NotificationManager.IMPORTANCE_MIN, phoneDefault).enableVibration(false);

        makeChannels();

        final NotificationChannel a = nm.getNotificationChannel(RINGING[0]);
        assertEquals(NotificationManager.IMPORTANCE_LOW, a.getImportance());
        assertTrue(a.shouldVibrate());
        assertArrayEquals(new long[]{0, 700, 200, 700}, a.getVibrationPattern());
        final NotificationChannel b = nm.getNotificationChannel(RINGING[1]);
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, b.getImportance());
        assertTrue(b.shouldVibrate());
        final NotificationChannel c = nm.getNotificationChannel(RINGING[2]);
        assertEquals(NotificationManager.IMPORTANCE_HIGH, c.getImportance());
        assertFalse(c.shouldVibrate());
        final NotificationChannel d = nm.getNotificationChannel(RINGING[3]);
        assertEquals(NotificationManager.IMPORTANCE_MIN, d.getImportance());
        assertFalse(d.shouldVibrate());
        for (final String id : RINGING)
        {
            // The phone's default was only what nothing picked gave: the Khandaq sound takes its place.
            assertEquals(id, khandaq, nm.getNotificationChannel(id).getSound());
        }
        for (final String id : LEGACY)
        {
            assertNull(id, nm.getNotificationChannel(id));
            assertTrue(id, shadowOf(nm).isChannelDeleted(id));
        }
    }

    @Test
    public void a_sound_picked_in_the_app_is_kept()
    {
        prefs.edit().putString(NotificationRingtoneSettingsActivity.PREF_NOTIFICATION_RINGTONE, PICKED.toString())
             .commit();
        // Picked before the channels were made, so the old ones have it; or picked after, so they had the default.
        legacy(LEGACY[0], NotificationManager.IMPORTANCE_HIGH, PICKED);
        legacy(LEGACY[1], NotificationManager.IMPORTANCE_HIGH, phoneDefault);

        makeChannels();

        for (final String id : RINGING)
        {
            assertEquals(id, PICKED, nm.getNotificationChannel(id).getSound());
        }
        assertEquals(PICKED, HelperMsgNotification.get_message_notification_sound_uri(context));
    }

    @Test
    public void a_sound_set_in_the_phone_settings_is_kept_none_included()
    {
        legacy(LEGACY[0], NotificationManager.IMPORTANCE_HIGH, SET_IN_PHONE);
        legacy(LEGACY[1], NotificationManager.IMPORTANCE_HIGH, null);

        makeChannels();

        assertEquals(SET_IN_PHONE, nm.getNotificationChannel(RINGING[0]).getSound());
        assertNull(nm.getNotificationChannel(RINGING[1]).getSound());
        assertEquals(khandaq, nm.getNotificationChannel(RINGING[2]).getSound());
    }

    @Test
    public void a_silent_pick_keeps_the_sound_the_old_channel_rang_with()
    {
        // The old picker saved Silent for being opened, and the channels it found rang on.
        prefs.edit().putString(NotificationRingtoneSettingsActivity.PREF_NOTIFICATION_RINGTONE, "").commit();
        legacy(LEGACY[0], NotificationManager.IMPORTANCE_HIGH, phoneDefault);

        makeChannels();

        assertEquals(phoneDefault, nm.getNotificationChannel(RINGING[0]).getSound());
        // Without an old channel Silent is Silent.
        assertNull(nm.getNotificationChannel(RINGING[1]).getSound());
        assertNull(HelperMsgNotification.get_message_notification_sound_uri(context));
    }

    @Test
    public void it_takes_over_once_and_leaves_what_the_person_changes_since()
    {
        legacy(LEGACY[0], NotificationManager.IMPORTANCE_LOW, phoneDefault);
        makeChannels();
        // Changed in the phone's settings after the update.
        nm.getNotificationChannel(RINGING[0]).setImportance(NotificationManager.IMPORTANCE_DEFAULT);

        makeChannels();
        makeChannels();

        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, nm.getNotificationChannel(RINGING[0]).getImportance());
        for (final String id : LEGACY)
        {
            assertNull(id, nm.getNotificationChannel(id));
        }
        assertEquals(Arrays.asList(RINGING).size() + 2, nm.getNotificationChannels().size());
    }

    @Test
    public void a_new_channel_that_exists_already_takes_nothing_over_and_the_old_one_still_goes()
    {
        legacy(LEGACY[0], NotificationManager.IMPORTANCE_LOW, SET_IN_PHONE);
        legacy(RINGING[0], NotificationManager.IMPORTANCE_HIGH, khandaq);

        makeChannels();

        assertEquals(NotificationManager.IMPORTANCE_HIGH, nm.getNotificationChannel(RINGING[0]).getImportance());
        assertEquals(khandaq, nm.getNotificationChannel(RINGING[0]).getSound());
        assertNull(nm.getNotificationChannel(LEGACY[0]));
    }

    // ---- the picker ----

    @Test
    public void the_picker_lists_khandaq_first_and_shows_what_was_saved()
    {
        final java.util.List<String> rows = Arrays.asList(khandaq.toString(), null, PICKED.toString(),
                                                          SET_IN_PHONE.toString());
        assertEquals(0, NotificationRingtoneSettingsActivity.KHANDAQ_ROW);
        assertEquals(1, NotificationRingtoneSettingsActivity.SILENT_ROW);
        assertEquals(NotificationRingtoneSettingsActivity.KHANDAQ_ROW,
                     NotificationRingtoneSettingsActivity.savedRow(null, rows));
        assertEquals(NotificationRingtoneSettingsActivity.SILENT_ROW,
                     NotificationRingtoneSettingsActivity.savedRow("", rows));
        assertEquals(3, NotificationRingtoneSettingsActivity.savedRow(SET_IN_PHONE.toString(), rows));
        // A sound the phone no longer has: no row is checked, and nothing is saved over it.
        assertEquals(-1, NotificationRingtoneSettingsActivity.savedRow("content://media/internal/audio/media/9",
                                                                      rows));
    }

    @Test
    public void the_summary_says_khandaq_when_nothing_was_picked_and_silent_for_silent()
    {
        assertEquals("Khandaq", NotificationRingtoneSettingsActivity.ringtoneSummary(context, prefs));
        prefs.edit().putString(NotificationRingtoneSettingsActivity.PREF_NOTIFICATION_RINGTONE, "").commit();
        assertEquals("Silent", NotificationRingtoneSettingsActivity.ringtoneSummary(context, prefs));
        prefs.edit().remove(NotificationRingtoneSettingsActivity.PREF_NOTIFICATION_RINGTONE).commit();
        assertEquals(khandaq, HelperMsgNotification.get_message_notification_sound_uri(context));
    }
}
