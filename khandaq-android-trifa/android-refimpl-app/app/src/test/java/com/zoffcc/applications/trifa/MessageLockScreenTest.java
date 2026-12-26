package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C12; decided 17.12.2026): while the phone hides sensitive content, the lock screen shows of a
 * message "Khandaq" and "New message" only, as the kit's hidden card: no name, photo, text or count. The card itself
 * says what the notification level lets it say, and at Off nothing is posted, so there is no lock screen version
 * either.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class MessageLockScreenTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String CHANNEL = "khandaq_chat_x";
    private static final int ACCENT = 0xFF2F6B4F;

    /** The app's words for these ids (Robolectric here has no resources of the app). */
    private static final SpaceNotifications.Words WORDS = resource -> {
        if (resource == R.string.notification_app_title)
        {
            return "Khandaq";
        }
        return resource == R.string.air_band_new_message ? "New message" : "string " + resource;
    };

    private Context app;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        app.getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Ali", NotificationManager.IMPORTANCE_HIGH));
    }

    private Notification message()
    {
        return new Notification.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_stat_khandaq).setColor(ACCENT)
                .setContentTitle("Ali").setContentText("See you at five")
                .setStyle(new Notification.BigTextStyle().bigText("See you at five"))
                .setLargeIcon(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)).setNumber(3).build();
    }

    @Test
    public void the_lock_screen_says_only_khandaq_and_new_message()
    {
        final Notification n = message();
        HelperMsgNotification.with_lock_screen_version(app, WORDS, n);

        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility);
        final Notification shown = n.publicVersion;
        assertNotNull(shown);
        assertEquals("Khandaq", shown.extras.getString(Notification.EXTRA_TITLE));
        assertEquals("New message", String.valueOf(shown.extras.getCharSequence(Notification.EXTRA_TEXT)));
        assertNull(shown.extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
        assertNull(shown.getLargeIcon());
        assertEquals(0, shown.number);
        assertEquals(R.drawable.ic_stat_khandaq, shown.getSmallIcon().getResId());
        assertEquals(ACCENT, shown.color);
        assertFalse(says(shown.extras, "Ali"));
        assertFalse(says(shown.extras, "See you"));

        // The card itself is as the level made it.
        assertEquals("Ali", n.extras.getString(Notification.EXTRA_TITLE));
        assertEquals(3, n.number);
    }

    @Test
    public void both_message_paths_post_through_it_and_nothing_else_does()
    {
        final String helper = read(JAVA + "HelperMsgNotification.java");
        assertTrue(bare(body(helper, "static void post_msg_notification(")).startsWith(
                "{with_lock_screen_version(context,n);"));
        assertTrue(bare(read(JAVA + "PushPreviewReceiver.java")).contains(
                "HelperMsgNotification.post_msg_notification(context,nm,placeKey,notification);"));
        // Calls and requests keep what they had.
        assertFalse(bare(body(helper, "static void notify_incoming_request(")).contains("with_lock_screen_version"));
        assertFalse(bare(body(helper, "static void notify_group_invite(")).contains("with_lock_screen_version"));
    }

    @Test
    public void at_off_no_card_is_posted_so_no_lock_screen_version_either()
    {
        final String helper = read(JAVA + "HelperMsgNotification.java");
        assertTrue(bare(body(helper, "if (NotificationPreference.notificationsOn())")).contains(
                "post_msg_notification(context_s,nm,nf_key,notification3);"));
        assertInOrder(bare(read(JAVA + "PushPreviewReceiver.java")),
                      "||(NotificationPreference.level(settings)==NotifyLevel.OFF)",
                      "returnOutcome.NOTIFICATIONS_OFF;",
                      "post(context,nm,settings,chatKey,shown,event,");
    }

    private static boolean says(final Bundle extras, final String words)
    {
        for (final String key : extras.keySet())
        {
            final Object value = extras.get(key);
            if (value != null && String.valueOf(value).contains(words))
            {
                return true;
            }
        }
        return false;
    }
}
