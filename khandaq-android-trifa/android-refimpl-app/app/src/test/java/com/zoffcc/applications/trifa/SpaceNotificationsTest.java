package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;

import androidx.core.app.NotificationCompat;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A10; docs/DESIGN-spaces.md 9.2, 9.3, 10): what the second space posts is private on the lock
 * screen with "Khandaq", "New message", on a channel of a neutral name without a badge, never a chat's, under a tag of
 * its own that the space takes away when it closes; the main space's notifications are as they were. The two channels
 * exist with the switch on whatever space runs, so their presence says nothing. KHANDAQ (SEC-05, A4): the notification
 * of a call under way, or of a group's audio, is private there too, with its own words, "Call in progress" or "Group
 * video in progress", on the service's own channel, each time it is built again.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SpaceNotificationsTest
{
    private static final String ID = "0f1e2d3c4b5a69788796a5b4c3d2e1f0";

    /** The app's words for these ids (Robolectric here has no resources of the app). */
    private static final SpaceNotifications.Words WORDS = resource -> {
        if (resource == R.string.notification_app_title)
        {
            return "Khandaq";
        }
        if (resource == R.string.air_band_new_message)
        {
            return "New message";
        }
        if (resource == R.string.notification_call_text)
        {
            return "Call in progress";
        }
        if (resource == R.string.notification_group_video_text)
        {
            return "Group video in progress";
        }
        return resource == R.string.air_channel_unbadged ? "Notifications without a badge"
                                                          : "Silent notifications without a badge";
    };

    private Context app;
    private NotificationManager nm;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        nm = app.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("khandaq_chat_x", "Ali", NotificationManager.IMPORTANCE_HIGH));
    }

    @After
    public void tearDown()
    {
        Spaces.runMain();
        Spaces.spacesOn = Spaces.SPACES;
    }

    private void runSecond()
    {
        Spaces.spacesOn = true;
        Spaces.run(new Spaces.Live(ID, "secret", new SpacePreferencesTest.MemoryStore()));
    }

    private Notification message()
    {
        return new Notification.Builder(app, "khandaq_chat_x").setSmallIcon(R.drawable.ic_stat_khandaq)
                .setContentTitle("Ali").setContentText("See you at five").setNumber(3).setGroup("khandaq_alerts")
                .build();
    }

    @Test
    public void the_main_space_posts_as_before()
    {
        Spaces.spacesOn = true;
        final Notification n = message();
        assertSame(n, SpaceNotifications.forSpace(app, WORDS, n, false));
        assertEquals("khandaq_msg:AB", SpaceNotifications.tag("khandaq_msg:AB"));
        assertNull(SpaceNotifications.tag(null));
    }

    @Test
    public void the_second_space_posts_privately_on_a_neutral_channel_without_a_badge()
    {
        runSecond();
        final Notification n = SpaceNotifications.forSpace(app, WORDS, message(), false);
        assertEquals(SpaceNotifications.CHANNEL, n.getChannelId());
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility);
        assertNotNull(n.publicVersion);
        assertEquals("Khandaq", n.publicVersion.extras.getString(Notification.EXTRA_TITLE));
        assertEquals("New message", String.valueOf(n.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT)));
        assertEquals(0, n.number);
        assertNull(n.getGroup());
        final NotificationChannel channel = nm.getNotificationChannel(SpaceNotifications.CHANNEL);
        assertFalse(channel.canShowBadge());
        assertEquals(Notification.VISIBILITY_PRIVATE, channel.getLockscreenVisibility());
        assertEquals("Notifications without a badge", channel.getName().toString());
        // A call keeps the call's channel, private all the same.
        final Notification call = SpaceNotifications.forSpace(app, WORDS, message(), true);
        assertEquals("khandaq_chat_x", call.getChannelId());
        assertEquals(Notification.VISIBILITY_PRIVATE, call.visibility);
        assertEquals("kq_space:khandaq_msg:AB", SpaceNotifications.tag("khandaq_msg:AB"));
        assertEquals("kq_space:", SpaceNotifications.tag(null));
    }

    @Test
    public void a_silent_choice_stays_silent()
    {
        runSecond();
        final NotificationChannel quiet = new NotificationChannel("khandaq_msg_silent_v2", "Silent",
                                                                  NotificationManager.IMPORTANCE_LOW);
        quiet.setSound(null, null);
        nm.createNotificationChannel(quiet);
        final Notification n = SpaceNotifications.forSpace(
                app, WORDS, new Notification.Builder(app, "khandaq_msg_silent_v2").setSmallIcon(R.drawable.ic_stat_khandaq)
                        .setContentTitle("x").build(), false);
        assertEquals(SpaceNotifications.CHANNEL_SILENT, n.getChannelId());
    }

    @Test
    public void closing_the_second_space_takes_away_its_notifications_only()
    {
        runSecond();
        nm.notify(SpaceNotifications.tag("khandaq_msg:AB"), 20100,
                  SpaceNotifications.forSpace(app, WORDS, message(), false));
        nm.notify(SpaceNotifications.tag(null), 886681, SpaceNotifications.forSpace(app, WORDS, message(), true));
        Spaces.runMain();
        nm.notify("khandaq_wake_waiting", 1, message());
        assertEquals(3, nm.getActiveNotifications().length);
        SpaceNotifications.removeAll(app);
        assertEquals(1, nm.getActiveNotifications().length);
        assertEquals("khandaq_wake_waiting", nm.getActiveNotifications()[0].getTag());
    }

    /** The builder of a notification of something under way, as its service makes it (buildNotification). */
    private NotificationCompat.Builder underWay(final String channel, final int words)
    {
        nm.createNotificationChannel(new NotificationChannel(channel, "Ongoing", NotificationManager.IMPORTANCE_LOW));
        final NotificationCompat.Builder b = new NotificationCompat.Builder(app, channel)
                .setSmallIcon(R.drawable.ic_stat_khandaq).setContentTitle("...").setContentText("Call in progress")
                .setOngoing(true).setVisibility(NotificationCompat.VISIBILITY_PUBLIC);
        SpaceNotifications.underWay(app, WORDS, b, words);
        return b;
    }

    @Test
    public void a_call_under_way_in_the_second_space_is_private_on_its_own_channel_each_time_it_is_built()
    {
        runSecond();
        final NotificationCompat.Builder call = underWay("trifa_call_audio_play", R.string.notification_call_text);
        // Built again from the same builder, as the service does for each change (the microphone, the photo).
        for (int built = 0; built < 2; built++)
        {
            final Notification n = call.build();
            assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility);
            assertNotNull(n.publicVersion);
            assertEquals("Khandaq", n.publicVersion.extras.getString(Notification.EXTRA_TITLE));
            assertEquals("Call in progress",
                         String.valueOf(n.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT)));
            assertEquals("trifa_call_audio_play", n.getChannelId());
        }
        final Notification group = underWay("trifa_ngc_audio_play", R.string.notification_group_video_text).build();
        assertEquals(Notification.VISIBILITY_PRIVATE, group.visibility);
        assertEquals("Khandaq", group.publicVersion.extras.getString(Notification.EXTRA_TITLE));
        assertEquals("Group video in progress",
                     String.valueOf(group.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT)));
        assertEquals("trifa_ngc_audio_play", group.getChannelId());
    }

    @Test
    public void a_call_under_way_in_the_main_space_is_public_on_the_lock_screen_as_before()
    {
        Spaces.spacesOn = true;
        final Notification n = underWay("trifa_call_audio_play", R.string.notification_call_text).build();
        assertEquals(Notification.VISIBILITY_PUBLIC, n.visibility);
        assertNull(n.publicVersion);
        assertEquals("trifa_call_audio_play", n.getChannelId());
    }

    @Test
    public void the_channels_exist_with_the_switch_whatever_space_runs()
    {
        Spaces.spacesOn = false;
        SpaceNotifications.ensureChannels(app, WORDS);
        assertNull(nm.getNotificationChannel(SpaceNotifications.CHANNEL));
        Spaces.spacesOn = true;
        SpaceNotifications.ensureChannels(app, WORDS);
        assertNotNull(nm.getNotificationChannel(SpaceNotifications.CHANNEL));
        assertNotNull(nm.getNotificationChannel(SpaceNotifications.CHANNEL_SILENT));
        assertTrue(SpaceNotifications.applies() == Spaces.secondLive());
    }
}
