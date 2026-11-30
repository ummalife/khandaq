package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.RingtoneManager;
import android.net.Uri;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.KhandaqPush;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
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
    private String setBefore;
    private boolean vibrateBefore;
    private String vibrationBefore;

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
        setBefore = SoundSet.chosen;
        SoundSet.chosen = SoundSet.DROPS;
        // The app's own sound follows the channel that posts: the still one here (vibration Never, rule 12).
        vibrateBefore = MainActivity.PREF__notification_vibrate;
        MainActivity.PREF__notification_vibrate = false;
        vibrationBefore = KhandaqVibration.setting;
        KhandaqVibration.setting = KhandaqVibration.NEVER;
    }

    @After
    public void tearDown()
    {
        SoundSet.chosen = setBefore;
        MainActivity.PREF__notification_vibrate = vibrateBefore;
        KhandaqVibration.setting = vibrationBefore;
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
    // ---- version 2, rule 13: a channel per set and variant ----

    private static final EnumSet<SoundPolicy.Variant> VIBRATE = EnumSet.of(SoundPolicy.Variant.VIBRATE);
    private static final EnumSet<SoundPolicy.Variant> STILL = EnumSet.of(SoundPolicy.Variant.STILL);

    private Uri setSound(final String set)
    {
        return Uri.parse("android.resource://" + context.getPackageName() + "/raw/"
                         + SoundSet.rawName(set, SoundPolicy.Sound.NOTIFICATION));
    }

    /** The ids of the channels SoundChannels made, by the serial number in them. */
    private List<String> madeIds()
    {
        final List<String> ids = new ArrayList<>();
        for (final NotificationChannel channel : nm.getNotificationChannels())
        {
            if (SoundChannels.parse(channel.getId()) != null)
            {
                ids.add(channel.getId());
            }
        }
        ids.sort((a, b) -> Long.compare(SoundChannels.parse(a).serial, SoundChannels.parse(b).serial));
        return ids;
    }

    @Test
    public void until_the_first_change_drops_posts_on_the_channels_of_version_1_and_uses_no_serial()
    {
        makeChannels();
        assertEquals(HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE,
                     SoundChannels.channel(context, nm, SoundChannels.Kind.MESSAGES, "drops",
                                           SoundPolicy.Variant.VIBRATE));
        assertEquals(HelperMsgNotification.CHANNEL_ID_MSG_SOUND,
                     SoundChannels.channel(context, nm, SoundChannels.Kind.MESSAGES, "drops",
                                           SoundPolicy.Variant.STILL));
        // Version 1 had one request channel, and it stands for both.
        assertEquals(HelperMsgNotification.CHANNEL_ID_REQUESTS,
                     SoundChannels.channel(context, nm, SoundChannels.Kind.REQUESTS, "drops",
                                           SoundPolicy.Variant.STILL));
        assertEquals(HelperMsgNotification.CHANNEL_ID_REQUESTS,
                     SoundChannels.channel(context, nm, SoundChannels.Kind.REQUESTS, "drops",
                                           SoundPolicy.Variant.VIBRATE));
        assertFalse(SoundChannels.moved(nm, SoundChannels.Kind.MESSAGES));
        assertFalse(prefs.contains(SoundChannels.KEY_SERIAL));
        assertTrue(madeIds().isEmpty());
        assertEquals(RINGING.length + 2, nm.getNotificationChannels().size());
    }

    @Test
    public void the_ids_say_kind_set_variant_and_serial()
    {
        assertEquals("khandaq_msg_wood_vibrate_7",
                     SoundChannels.id(SoundChannels.Kind.MESSAGES, "wood", SoundPolicy.Variant.VIBRATE, 7L));
        assertEquals("khandaq_requests_paper_still_12",
                     SoundChannels.id(SoundChannels.Kind.REQUESTS, "paper", SoundPolicy.Variant.STILL, 12L));
        final SoundChannels.Made made = SoundChannels.parse("khandaq_requests_paper_still_12");
        assertEquals(SoundChannels.Kind.REQUESTS, made.kind);
        assertEquals("paper", made.set);
        assertEquals(SoundPolicy.Variant.STILL, made.variant);
        assertEquals(12L, made.serial);
        for (final String other : new String[]{HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE,
                HelperMsgNotification.CHANNEL_ID_REQUESTS, "khandaq_msg_vibrate_v2", "khandaq_msg_silent_v2",
                KhandaqPush.FCM_WAKE_CHANNEL_ID, "khandaq_msg_wood_loud_3", "khandaq_msg_wood_vibrate_",
                "khandaq_msg_wood_vibrate_99999999999999999999", null})
        {
            assertNull(other, SoundChannels.parse(other));
        }
    }

    @Test
    public void a_set_change_makes_the_new_channels_from_the_old_ones_and_deletes_them()
    {
        makeChannels();
        final NotificationChannel old = nm.getNotificationChannel(HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE);
        old.setImportance(NotificationManager.IMPORTANCE_LOW);
        old.setLockscreenVisibility(android.app.Notification.VISIBILITY_SECRET);
        old.setShowBadge(false);
        old.setVibrationPattern(new long[]{0, 700, 200, 700});
        final NotificationChannel oldRequests = nm.getNotificationChannel(HelperMsgNotification.CHANNEL_ID_REQUESTS);
        oldRequests.setImportance(NotificationManager.IMPORTANCE_DEFAULT);
        oldRequests.setLockscreenVisibility(android.app.Notification.VISIBILITY_PRIVATE);

        SoundChannels.setChanged(context, nm, "wood", VIBRATE);

        assertEquals(Arrays.asList("khandaq_msg_wood_vibrate_1", "khandaq_requests_wood_vibrate_2"), madeIds());
        final NotificationChannel wood = nm.getNotificationChannel("khandaq_msg_wood_vibrate_1");
        assertEquals(setSound("wood"), wood.getSound());
        assertEquals(AudioAttributes.USAGE_NOTIFICATION, wood.getAudioAttributes().getUsage());
        assertEquals(NotificationManager.IMPORTANCE_LOW, wood.getImportance());
        assertEquals(android.app.Notification.VISIBILITY_SECRET, wood.getLockscreenVisibility());
        assertFalse(wood.canShowBadge());
        assertTrue(wood.shouldVibrate());
        assertArrayEquals(new long[]{0, 700, 200, 700}, wood.getVibrationPattern());
        final NotificationChannel requests = nm.getNotificationChannel("khandaq_requests_wood_vibrate_2");
        assertEquals(setSound("wood"), requests.getSound());
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, requests.getImportance());
        assertEquals(android.app.Notification.VISIBILITY_PRIVATE, requests.getLockscreenVisibility());
        assertTrue(requests.shouldVibrate());

        // The channels of version 1 went, both variants, and do not come back on the next start.
        for (final String id : new String[]{HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE,
                HelperMsgNotification.CHANNEL_ID_MSG_SOUND, HelperMsgNotification.CHANNEL_ID_REQUESTS})
        {
            assertNull(id, nm.getNotificationChannel(id));
            assertTrue(id, shadowOf(nm).isChannelDeleted(id));
        }
        makeChannels();
        for (final String id : new String[]{HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE,
                HelperMsgNotification.CHANNEL_ID_MSG_SOUND, HelperMsgNotification.CHANNEL_ID_REQUESTS})
        {
            assertNull(id, nm.getNotificationChannel(id));
        }
        // The channels without a sound and FCM's stay as they were.
        assertNull(nm.getNotificationChannel("khandaq_msg_vibrate_v2").getSound());
        assertNull(nm.getNotificationChannel("khandaq_msg_silent_v2").getSound());
        assertEquals(khandaq, nm.getNotificationChannel(KhandaqPush.FCM_WAKE_CHANNEL_ID).getSound());

        SoundSet.chosen = "wood";
        assertEquals("khandaq_msg_wood_vibrate_1", HelperMsgNotification.message_channel_id(context, nm, true, true));
        assertEquals("khandaq_requests_wood_vibrate_2",
                     SoundChannels.channel(context, nm, SoundChannels.Kind.REQUESTS, "wood",
                                           SoundPolicy.Variant.VIBRATE));
        assertEquals(2, madeIds().size());
    }

    @Test
    public void a_set_change_takes_the_vibration_the_person_set_on_the_old_channel()
    {
        makeChannels();
        nm.getNotificationChannel(HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE).enableVibration(false);

        SoundChannels.setChanged(context, nm, "clicks", VIBRATE);

        final NotificationChannel clicks = nm.getNotificationChannel(madeIds().get(0));
        assertEquals("khandaq_msg_clicks_vibrate_1", clicks.getId());
        assertFalse(clicks.shouldVibrate());
    }

    @Test
    public void the_still_variant_is_made_from_the_still_channel()
    {
        makeChannels();
        nm.getNotificationChannel(HelperMsgNotification.CHANNEL_ID_MSG_SOUND).setImportance(
                NotificationManager.IMPORTANCE_DEFAULT);

        SoundChannels.setChanged(context, nm, "paper", STILL);

        final NotificationChannel paper = nm.getNotificationChannel("khandaq_msg_paper_still_1");
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, paper.getImportance());
        assertFalse(paper.shouldVibrate());
        assertEquals(setSound("paper"), paper.getSound());
        // The request channel of version 1 vibrated: the still one is made from it without its vibration.
        assertFalse(nm.getNotificationChannel("khandaq_requests_paper_still_2").shouldVibrate());
        assertNull(nm.getNotificationChannel(HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE));
    }

    @Test
    public void serial_numbers_only_grow_and_no_id_ever_comes_back()
    {
        makeChannels();
        final List<String> seen = new ArrayList<>();
        for (final String set : new String[]{"wood", "drops", "wood", "bubbles", "drops"})
        {
            SoundChannels.setChanged(context, nm, set, VIBRATE);
            seen.addAll(madeIds());
        }
        assertEquals(seen.size(), new HashSet<>(seen).size());
        assertEquals(10, seen.size());
        long last = 0L;
        for (final String id : seen)
        {
            final long serial = SoundChannels.parse(id).serial;
            assertTrue(id, serial > last);
            last = serial;
        }
        assertEquals(10L, prefs.getLong(SoundChannels.KEY_SERIAL, 0L));
        // Back on Drops: a channel of its own, not the one of version 1 again.
        assertEquals("khandaq_msg_drops_vibrate_9", madeIds().get(0));
        assertNull(nm.getNotificationChannel(HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE));
    }

    @Test
    public void the_next_serial_is_above_the_kept_one_and_above_every_channel_that_exists()
    {
        // Preferences cleared, a channel of ours still there.
        legacy("khandaq_msg_wood_vibrate_7", NotificationManager.IMPORTANCE_HIGH, khandaq);
        assertEquals(8L, SoundChannels.nextSerial(context, nm));
        assertEquals(8L, prefs.getLong(SoundChannels.KEY_SERIAL, 0L));
        // The channel deleted, the kept number still counts.
        nm.deleteNotificationChannel("khandaq_msg_wood_vibrate_7");
        assertEquals(9L, SoundChannels.nextSerial(context, nm));
        prefs.edit().putLong(SoundChannels.KEY_SERIAL, 40L).commit();
        assertEquals(41L, SoundChannels.nextSerial(context, nm));
    }

    @Test
    public void the_other_variant_of_a_set_is_made_when_first_needed_with_the_set_s_sound()
    {
        makeChannels();
        SoundChannels.setChanged(context, nm, "wood", VIBRATE);
        nm.getNotificationChannel("khandaq_msg_wood_vibrate_1").setImportance(NotificationManager.IMPORTANCE_LOW);
        SoundSet.chosen = "wood";

        final String still = HelperMsgNotification.message_channel_id(context, nm, true, false);

        assertEquals("khandaq_msg_wood_still_3", still);
        final NotificationChannel channel = nm.getNotificationChannel(still);
        assertEquals(setSound("wood"), channel.getSound());
        assertFalse(channel.shouldVibrate());
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.getImportance());
        // Asked again, the same one.
        assertEquals(still, HelperMsgNotification.message_channel_id(context, nm, true, false));
    }

    @Test
    public void a_sound_set_in_the_phone_settings_is_kept_by_the_set_s_other_variant_and_shown_until_a_set_is_picked()
    {
        makeChannels();
        assertNull(SoundChannels.phoneSound(context, nm, "drops", SoundPolicy.Variant.VIBRATE));
        nm.getNotificationChannel(HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE).setSound(
                SET_IN_PHONE, HelperMsgNotification.notification_sound_attributes());
        assertEquals(SET_IN_PHONE, SoundChannels.phoneSound(context, nm, "drops", SoundPolicy.Variant.VIBRATE).sound);
        assertNull(SoundChannels.phoneSound(context, nm, "drops", SoundPolicy.Variant.STILL));

        SoundChannels.setChanged(context, nm, "wood", VIBRATE);
        nm.getNotificationChannel("khandaq_msg_wood_vibrate_1").setSound(
                SET_IN_PHONE, HelperMsgNotification.notification_sound_attributes());
        // The other variant of the same set keeps it.
        final String still = SoundChannels.channel(context, nm, SoundChannels.Kind.MESSAGES, "wood",
                                                   SoundPolicy.Variant.STILL);
        assertEquals(SET_IN_PHONE, nm.getNotificationChannel(still).getSound());
        assertEquals(SET_IN_PHONE, SoundChannels.phoneSound(context, nm, "wood", SoundPolicy.Variant.STILL).sound);

        // Picking a set, the same one too, replaces it.
        SoundChannels.setChanged(context, nm, "wood", VIBRATE);
        assertNull(SoundChannels.phoneSound(context, nm, "wood", SoundPolicy.Variant.VIBRATE));
        assertEquals(setSound("wood"), nm.getNotificationChannel(madeIds().get(0)).getSound());
    }

    @Test
    public void a_sound_of_the_old_in_app_picker_counts_as_one_of_the_phone_until_a_set_is_picked()
    {
        makeChannels();
        prefs.edit().putString(SoundChannels.KEY_LEGACY_PICK, PICKED.toString()).commit();
        assertEquals(PICKED, SoundChannels.phoneSound(context, nm, "drops", SoundPolicy.Variant.VIBRATE).sound);
        assertEquals(PICKED, HelperMsgNotification.app_sound_uri(context));

        SoundChannels.setChanged(context, nm, "bubbles", VIBRATE);

        assertFalse(prefs.contains(SoundChannels.KEY_LEGACY_PICK));
        assertNull(SoundChannels.phoneSound(context, nm, "bubbles", SoundPolicy.Variant.VIBRATE));
    }

    @Test
    public void the_app_plays_the_chosen_set_s_notification_itself()
    {
        makeChannels();
        assertEquals(khandaq, HelperMsgNotification.app_sound_uri(context));
        SoundSet.chosen = "wood";
        SoundChannels.setChanged(context, nm, "wood", VIBRATE);
        assertEquals(setSound("wood"), HelperMsgNotification.app_sound_uri(context));
        assertTrue(SoundChannels.isKhandaqSound(context, setSound("wood")));
        assertFalse(SoundChannels.isKhandaqSound(context, SET_IN_PHONE));
        assertFalse(SoundChannels.isKhandaqSound(context, null));
    }

    @Test
    public void an_id_it_does_not_know_posts_on_drops()
    {
        makeChannels();
        assertEquals(HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE,
                     SoundChannels.channel(context, nm, SoundChannels.Kind.MESSAGES, "glass",
                                           SoundPolicy.Variant.VIBRATE));
        SoundChannels.setChanged(context, nm, "glass", VIBRATE);
        assertEquals(Arrays.asList("khandaq_msg_drops_vibrate_1", "khandaq_requests_drops_vibrate_2"), madeIds());
    }

    @Test
    public void back_on_drops_the_other_variant_is_made_new_and_never_the_channel_of_version_1_again()
    {
        makeChannels();
        SoundChannels.setChanged(context, nm, "wood", VIBRATE);
        SoundChannels.setChanged(context, nm, "drops", VIBRATE);
        assertNull(nm.getNotificationChannel(HelperMsgNotification.CHANNEL_ID_MSG_SOUND));

        final String still = SoundChannels.channel(context, nm, SoundChannels.Kind.MESSAGES, "drops",
                                                   SoundPolicy.Variant.STILL);

        // A deleted id made again would come back with the settings it had (rule 13).
        assertEquals("khandaq_msg_drops_still_5", still);
        assertNull(nm.getNotificationChannel(HelperMsgNotification.CHANNEL_ID_MSG_SOUND));
        assertEquals(setSound("drops"), nm.getNotificationChannel(still).getSound());
    }

    // ---- version 2, rule 13: a chat's own channel (KHANDAQ, sounds v2, 30.11) ----

    private static final String FRIEND = "AB0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCD";
    private static final String GROUP = "cd0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcd";

    private String post(final boolean sound, final boolean vibrate, final String chatKey, final String name,
                        final String chatSound)
    {
        return HelperMsgNotification.message_channel_id(context, nm, sound, vibrate, chatKey, name, chatSound);
    }

    /** The chats' channels, by the serial number in them. */
    private List<String> chatIds()
    {
        final List<String> ids = new ArrayList<>();
        for (final NotificationChannel channel : nm.getNotificationChannels())
        {
            if (SoundChannels.parseChat(channel.getId()) != null)
            {
                ids.add(channel.getId());
            }
        }
        ids.sort((a, b) -> Long.compare(SoundChannels.parseChat(a).serial, SoundChannels.parseChat(b).serial));
        return ids;
    }

    @Test
    public void a_chat_with_a_set_of_its_own_posts_on_its_own_channel_named_after_it()
    {
        makeChannels();
        final String part = SoundChannels.chatPart(FRIEND);
        assertTrue(part.matches("[0-9a-f]{8}"));
        assertEquals(part, SoundChannels.chatPart(FRIEND.toLowerCase(java.util.Locale.ROOT)));
        assertFalse(part.equals(SoundChannels.chatPart(GROUP)));

        final String id = post(true, false, FRIEND, "Amina", "wood");
        assertEquals("khandaq_chat_" + part + "_wood_still_1", id);
        final NotificationChannel channel = nm.getNotificationChannel(id);
        assertEquals("Amina", channel.getName().toString());
        assertEquals(setSound("wood"), channel.getSound());
        assertFalse(channel.shouldVibrate());
        final SoundChannels.ChatMade made = SoundChannels.parseChat(id);
        assertEquals(part, made.chat);
        assertEquals("wood", made.set);
        assertEquals(SoundPolicy.Variant.STILL, made.variant);
        assertEquals(1L, made.serial);
        assertNull(SoundChannels.parse(id));
        assertNull(SoundChannels.parseChat("khandaq_msg_wood_still_1"));

        // Found again, not made again, and renamed with the chat.
        assertEquals(id, post(true, false, FRIEND, "Amina K.", "wood"));
        assertEquals("Amina K.", nm.getNotificationChannel(id).getName().toString());
        assertEquals(Arrays.asList(id), chatIds());
        // Default posts on the global channel, here Drops of version 1; the store deletes the chat's own (below).
        assertEquals(HelperMsgNotification.CHANNEL_ID_MSG_SOUND, post(true, false, FRIEND, "Amina", ""));
        // With the sound switched off in the app the chat's set does not ring either.
        assertEquals("khandaq_msg_silent_v2", post(false, false, FRIEND, "Amina", "wood"));
    }

    @Test
    public void no_sound_and_vibrate_only_post_on_the_channels_that_exist_for_them()
    {
        makeChannels();
        assertEquals("khandaq_msg_silent_v2", post(true, true, FRIEND, "A", "none"));
        assertEquals("khandaq_msg_silent_v2", post(false, true, FRIEND, "A", "none"));
        assertEquals("khandaq_msg_vibrate_v2", post(true, false, FRIEND, "A", "vibrate"));
        assertEquals("khandaq_msg_vibrate_v2", post(false, false, FRIEND, "A", "vibrate"));
        assertTrue(chatIds().isEmpty());
        assertNull(nm.getNotificationChannel("khandaq_msg_silent_v2").getSound());
        assertFalse(nm.getNotificationChannel("khandaq_msg_silent_v2").shouldVibrate());
        assertNull(nm.getNotificationChannel("khandaq_msg_vibrate_v2").getSound());
        assertTrue(nm.getNotificationChannel("khandaq_msg_vibrate_v2").shouldVibrate());
    }

    @Test
    public void a_chat_s_channel_goes_when_its_set_or_variant_changes_when_it_goes_back_to_default_or_is_deleted()
    {
        makeChannels();
        final String part = SoundChannels.chatPart(FRIEND);
        final String wood = post(true, false, FRIEND, "A", "wood");
        // Another set: a new id, and the old channel is gone for good.
        final String paper = post(true, false, FRIEND, "A", "paper");
        assertEquals("khandaq_chat_" + part + "_paper_still_2", paper);
        assertNull(nm.getNotificationChannel(wood));
        assertTrue(shadowOf(nm).isChannelDeleted(wood));
        // The other variant (vibration Always now, rule 12): a new id again.
        KhandaqVibration.setting = KhandaqVibration.ALWAYS;
        final String vibrating = post(true, true, FRIEND, "A", "paper");
        assertEquals("khandaq_chat_" + part + "_paper_vibrate_3", vibrating);
        assertNull(nm.getNotificationChannel(paper));
        // Another chat's channel is its own and stays.
        final String group = post(true, true, GROUP, "Family", "paper");
        assertEquals("khandaq_chat_" + SoundChannels.chatPart(GROUP) + "_paper_vibrate_4", group);
        assertEquals(Arrays.asList(vibrating, group), chatIds());

        // The store: a set change keeps the new set's channels only.
        SoundChannels.chatChanged(nm, FRIEND, "paper");
        assertNotNull(nm.getNotificationChannel(vibrating));
        SoundChannels.chatChanged(nm, FRIEND, "bubbles");
        assertNull(nm.getNotificationChannel(vibrating));
        // Back to Default, Vibrate only or No sound: none of its own.
        post(true, true, FRIEND, "A", "bubbles");
        SoundChannels.chatChanged(nm, FRIEND, "");
        assertEquals(Arrays.asList(group), chatIds());
        // Deleted, in either case of its key.
        SoundChannels.chatChanged(nm, GROUP.toUpperCase(java.util.Locale.ROOT), null);
        assertTrue(chatIds().isEmpty());
        // No id came back.
        assertEquals("khandaq_chat_" + part + "_wood_still_6", post(true, false, FRIEND, "A", "wood"));
    }

    @Test
    public void a_chat_s_channel_is_made_as_the_global_channel_of_its_variant_stands_on_one_serial_sequence()
    {
        makeChannels();
        final NotificationChannel global = nm.getNotificationChannel(
                HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE);
        global.setImportance(NotificationManager.IMPORTANCE_LOW);
        global.setLockscreenVisibility(android.app.Notification.VISIBILITY_SECRET);
        global.setShowBadge(false);
        global.setVibrationPattern(new long[]{0, 900});

        final NotificationChannel bubbles = nm.getNotificationChannel(post(true, true, FRIEND, "A", "bubbles"));
        assertEquals(setSound("bubbles"), bubbles.getSound());
        assertEquals(NotificationManager.IMPORTANCE_LOW, bubbles.getImportance());
        assertEquals(android.app.Notification.VISIBILITY_SECRET, bubbles.getLockscreenVisibility());
        assertFalse(bubbles.canShowBadge());
        assertTrue(bubbles.shouldVibrate());
        assertArrayEquals(new long[]{0, 900}, bubbles.getVibrationPattern());
        // The global channels go on from the chat's serial, and the next serial counts both.
        SoundChannels.setChanged(context, nm, "wood", VIBRATE);
        assertEquals(Arrays.asList("khandaq_msg_wood_vibrate_2", "khandaq_requests_wood_vibrate_3"), madeIds());
        assertEquals(1, chatIds().size());
        prefs.edit().remove(SoundChannels.KEY_SERIAL).commit();
        assertEquals(4L, SoundChannels.nextSerial(context, nm));
        // A set change of the app leaves a chat's own set as it is.
        assertEquals(setSound("bubbles"), nm.getNotificationChannel(chatIds().get(0)).getSound());
    }

    @Test
    public void the_app_plays_a_chat_s_own_set_itself_and_nothing_for_no_sound_or_vibrate_only()
    {
        makeChannels();
        assertEquals(setSound("paper"), HelperMsgNotification.app_sound_uri(context, "paper"));
        assertEquals(HelperMsgNotification.app_sound_uri(context), HelperMsgNotification.app_sound_uri(context, ""));
        assertEquals(HelperMsgNotification.app_sound_uri(context),
                     HelperMsgNotification.app_sound_uri(context, "drums"));
    }

    // ---- version 2, rules 12 and 13: the vibration (KHANDAQ, sounds v2, 30.11) ----

    private static final EnumSet<SoundPolicy.Variant> BOTH = EnumSet.of(SoundPolicy.Variant.VIBRATE,
                                                                        SoundPolicy.Variant.STILL);

    @Test
    public void a_vibration_change_carries_the_phone_s_sound_and_the_channel_s_settings_and_deletes_the_old_one()
    {
        makeChannels();
        // Always: the vibrating channel of version 1 posts, with a sound set in the phone's settings.
        final NotificationChannel old = nm.getNotificationChannel(HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE);
        old.setSound(SET_IN_PHONE, HelperMsgNotification.notification_sound_attributes());
        old.setImportance(NotificationManager.IMPORTANCE_LOW);
        old.setLockscreenVisibility(android.app.Notification.VISIBILITY_SECRET);
        old.setShowBadge(false);

        SoundChannels.vibrationChanged(context, nm, "drops", STILL, VIBRATE);

        assertEquals(Arrays.asList("khandaq_msg_drops_still_1", "khandaq_requests_drops_still_2"), madeIds());
        final NotificationChannel still = nm.getNotificationChannel("khandaq_msg_drops_still_1");
        assertEquals(SET_IN_PHONE, still.getSound());
        assertEquals(NotificationManager.IMPORTANCE_LOW, still.getImportance());
        assertEquals(android.app.Notification.VISIBILITY_SECRET, still.getLockscreenVisibility());
        assertFalse(still.canShowBadge());
        assertFalse(still.shouldVibrate());
        for (final String id : new String[]{HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE,
                HelperMsgNotification.CHANNEL_ID_MSG_SOUND, HelperMsgNotification.CHANNEL_ID_REQUESTS})
        {
            assertNull(id, nm.getNotificationChannel(id));
        }
        // And back: a new id, the sound still the phone's, vibrating; the still one goes.
        SoundChannels.vibrationChanged(context, nm, "drops", VIBRATE, STILL);
        assertEquals(Arrays.asList("khandaq_msg_drops_vibrate_3", "khandaq_requests_drops_vibrate_4"), madeIds());
        final NotificationChannel vibrating = nm.getNotificationChannel("khandaq_msg_drops_vibrate_3");
        assertEquals(SET_IN_PHONE, vibrating.getSound());
        assertTrue(vibrating.shouldVibrate());
        assertEquals(NotificationManager.IMPORTANCE_LOW, vibrating.getImportance());
    }

    @Test
    public void only_in_silent_mode_keeps_both_variants_and_each_notification_picks_one_by_the_ringer()
    {
        makeChannels();
        SoundChannels.setChanged(context, nm, "wood", VIBRATE);
        KhandaqVibration.setting = KhandaqVibration.SILENT;
        SoundChannels.vibrationChanged(context, nm, "wood", BOTH, VIBRATE);
        // The vibrating channel it used stays; the still one is new, from it, with its sound.
        assertEquals(Arrays.asList("khandaq_msg_wood_vibrate_1", "khandaq_requests_wood_vibrate_2",
                                   "khandaq_msg_wood_still_3", "khandaq_requests_wood_still_4"), madeIds());
        assertEquals(setSound("wood"), nm.getNotificationChannel("khandaq_msg_wood_still_3").getSound());

        SoundSet.chosen = "wood";
        final AudioManager audio = context.getSystemService(AudioManager.class);
        audio.setRingerMode(AudioManager.RINGER_MODE_VIBRATE);
        assertTrue(KhandaqVibration.vibratesNow(context));
        assertEquals("khandaq_msg_wood_vibrate_1", HelperMsgNotification.message_channel_id(
                context, nm, true, KhandaqVibration.vibratesNow(context)));
        audio.setRingerMode(AudioManager.RINGER_MODE_NORMAL);
        assertFalse(KhandaqVibration.vibratesNow(context));
        assertEquals("khandaq_msg_wood_still_3", HelperMsgNotification.message_channel_id(
                context, nm, true, KhandaqVibration.vibratesNow(context)));
        audio.setRingerMode(AudioManager.RINGER_MODE_SILENT);
        assertEquals("khandaq_msg_wood_still_3", HelperMsgNotification.message_channel_id(
                context, nm, true, KhandaqVibration.vibratesNow(context)));
        // No channel was made for a notification: both were there.
        assertEquals(4, madeIds().size());
        // A chat's own set keeps both of its variants too.
        final String chatStill = post(true, false, FRIEND, "A", "paper");
        final String chatVibrate = post(true, true, FRIEND, "A", "paper");
        assertNotNull(nm.getNotificationChannel(chatStill));
        assertNotNull(nm.getNotificationChannel(chatVibrate));

        // Never: the vibrating channels go, the chat's included.
        KhandaqVibration.setting = KhandaqVibration.NEVER;
        SoundChannels.vibrationChanged(context, nm, "wood", STILL, BOTH);
        assertEquals(Arrays.asList("khandaq_msg_wood_still_3", "khandaq_requests_wood_still_4"), madeIds());
        assertNull(nm.getNotificationChannel(chatVibrate));
        assertNotNull(nm.getNotificationChannel(chatStill));
    }

    @Test
    public void a_vibration_change_of_a_set_made_at_first_need_does_not_keep_a_channel_it_did_not_use()
    {
        makeChannels();
        SoundChannels.setChanged(context, nm, "paper", STILL);
        // The vibrating variant made once at first need, then a sound set in the phone's settings on the still one.
        SoundChannels.channel(context, nm, SoundChannels.Kind.MESSAGES, "paper", SoundPolicy.Variant.VIBRATE);
        nm.getNotificationChannel("khandaq_msg_paper_still_1").setSound(SET_IN_PHONE,
                                                                        HelperMsgNotification.notification_sound_attributes());
        SoundChannels.vibrationChanged(context, nm, "paper", VIBRATE, STILL);
        final List<String> ids = madeIds();
        assertEquals(2, ids.size());
        final NotificationChannel vibrating = nm.getNotificationChannel(ids.get(0));
        assertEquals("paper", SoundChannels.parse(ids.get(0)).set);
        assertEquals(SoundPolicy.Variant.VIBRATE, SoundChannels.parse(ids.get(0)).variant);
        assertFalse("not the one made at first need", "khandaq_msg_paper_vibrate_3".equals(ids.get(0)));
        assertEquals(SET_IN_PHONE, vibrating.getSound());
    }
}
