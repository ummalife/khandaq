package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;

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
 * exist with the switch on whatever space runs, so their presence says nothing.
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
