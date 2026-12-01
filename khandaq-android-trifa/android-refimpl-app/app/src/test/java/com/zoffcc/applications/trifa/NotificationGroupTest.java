package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.res.Resources;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;

import androidx.core.app.NotificationCompat;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.KhandaqPush;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowNotificationManager;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (02.12.2026): the group of the app's own that its messages, requests and invitations stand in on Android 16,
 * and the summary over it. Robolectric has no Android 16 here, so the number of the version is put in by hand.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class, shadows = NotificationGroupTest.Shade.class)
public class NotificationGroupTest
{
    /** The notifications of the phone: the list of them may lag behind what the app did, or not come at all. */
    @Implements(NotificationManager.class)
    public static class Shade extends ShadowNotificationManager
    {
        static StatusBarNotification[] listed;
        static boolean unreadable;

        @Implementation
        @Override
        public StatusBarNotification[] getActiveNotifications()
        {
            if (unreadable)
            {
                throw new SecurityException("no list");
            }
            return (listed != null) ? listed : super.getActiveNotifications();
        }
    }

    private static final String LOUD = "loud";
    private static final String PLAIN = "plain";
    private static final String QUIET = "quiet";
    private static final String PERSON_A = "A0A0A0A0";
    private static final String PERSON_B = "B0B0B0B0";

    private Context context;
    private NotificationManager nm;
    private int sdkBefore;
    private Context contextBefore;
    private Handler handlerBefore;

    @Before
    public void setUp()
    {
        sdkBefore = Build.VERSION.SDK_INT;
        Shade.listed = null;
        Shade.unreadable = false;
        ReflectionHelpers.setStaticField(NotificationGroup.class, "posted_ms", -NotificationGroup.SETTLE_MS);
        ReflectionHelpers.<Map<String, Long>>getStaticField(NotificationGroup.class, "taken_ms").clear();
        context = context();
        nm = context.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(LOUD, LOUD, NotificationManager.IMPORTANCE_HIGH));
        nm.createNotificationChannel(new NotificationChannel(PLAIN, PLAIN, NotificationManager.IMPORTANCE_DEFAULT));
        nm.createNotificationChannel(new NotificationChannel(QUIET, QUIET, NotificationManager.IMPORTANCE_LOW));
        contextBefore = MainActivity.context_s;
        handlerBefore = MainActivity.main_handler_s;
        MainActivity.context_s = context;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        android(36);
    }

    @After
    public void tearDown()
    {
        android(sdkBefore);
        MainActivity.context_s = contextBefore;
        MainActivity.main_handler_s = handlerBefore;
    }

    private static void android(final int sdk)
    {
        ReflectionHelpers.setStaticField(Build.VERSION.class, "SDK_INT", sdk);
    }

    private Notification on(final String channel)
    {
        return NotificationGroup.builder(context, nm, channel).setSmallIcon(R.drawable.ic_stat_khandaq)
                                .setContentTitle("Amina").setContentText("Secret words").build();
    }

    private void comes(final String key, final String channel)
    {
        HelperMsgNotification.post_msg_notification(context, nm, key, on(channel));
    }

    private void isRead(final String key)
    {
        HelperMsgNotification.remove_msg_notification(key);
        ShadowLooper.shadowMainLooper().idle();
    }

    private static void passes(final long ms)
    {
        ShadowLooper.shadowMainLooper().idleFor(ms, TimeUnit.MILLISECONDS);
    }

    private Notification shown(final String key)
    {
        return shadowOf(nm).getNotification(HelperMsgNotification.msg_notification_tag(key),
                                            HelperMsgNotification.MSG_NOTIFICATION_ID);
    }

    private Notification summary()
    {
        return shadowOf(nm).getNotification(NotificationGroup.SUMMARY_TAG, NotificationGroup.SUMMARY_ID);
    }

    private static boolean isSummary(final Notification n)
    {
        return (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0;
    }

    // ---- who joins ----

    @Test
    public void before_android_16_nothing_is_grouped()
    {
        for (final int sdk : new int[]{26, 34, 35})
        {
            android(sdk);
            assertNull(on(LOUD).getGroup());
            comes(PERSON_A, LOUD);
            comes(PERSON_B, LOUD);
            assertNotNull(shown(PERSON_A));
            assertNotNull(shown(PERSON_B));
            assertNull(summary());
            isRead(PERSON_A);
            assertNull(shown(PERSON_A));
            assertNotNull(shown(PERSON_B));
            isRead(null);
            assertEquals(0, shadowOf(nm).getAllNotifications().size());
            passes(NotificationGroup.SETTLE_MS);
        }
    }

    @Test
    public void what_may_alert_joins_and_alerts_by_itself()
    {
        for (final String channel : new String[]{LOUD, PLAIN})
        {
            final Notification n = on(channel);
            assertEquals(channel, NotificationGroup.KEY, n.getGroup());
            assertEquals(channel, Notification.GROUP_ALERT_CHILDREN, n.getGroupAlertBehavior());
            assertFalse(channel, isSummary(n));
            assertEquals(channel, n.getChannelId());
        }
    }

    @Test
    public void a_silent_one_joins_and_stays_silent()
    {
        final Notification n = NotificationGroup.builder(context, nm, LOUD).setSmallIcon(R.drawable.ic_stat_khandaq)
                                                .setSilent(true).build();
        assertEquals(NotificationGroup.KEY, n.getGroup());
        // In a group whose summary is the one to alert, it does not.
        assertEquals(Notification.GROUP_ALERT_SUMMARY, n.getGroupAlertBehavior());
    }

    @Test
    public void a_channel_made_quiet_by_the_person_is_left_out()
    {
        comes(PERSON_A, QUIET);
        assertNull(shown(PERSON_A).getGroup());
        assertEquals(Notification.GROUP_ALERT_ALL, shown(PERSON_A).getGroupAlertBehavior());
        assertNull(summary());
        assertNull(on("no such channel").getGroup());
    }

    // ---- the summary ----

    @Test
    public void the_summary_stands_over_one_and_over_two()
    {
        comes(PERSON_A, LOUD);
        assertSummaryOn(LOUD);
        assertEquals(2, shadowOf(nm).getAllNotifications().size());
        comes(PERSON_B, PLAIN);
        assertSummaryOn(PLAIN);
        assertEquals(3, shadowOf(nm).getAllNotifications().size());
        assertEquals(NotificationGroup.KEY, shown(PERSON_A).getGroup());
        assertEquals(NotificationGroup.KEY, shown(PERSON_B).getGroup());
    }

    private void assertSummaryOn(final String channel)
    {
        final Notification n = summary();
        assertNotNull(n);
        assertTrue(isSummary(n));
        assertEquals(NotificationGroup.KEY, n.getGroup());
        assertEquals(Notification.GROUP_ALERT_CHILDREN, n.getGroupAlertBehavior());
        assertEquals(channel, n.getChannelId());
        assertTrue((n.flags & Notification.FLAG_AUTO_CANCEL) != 0);
    }

    @Test
    public void the_summary_names_nobody_and_says_nothing()
    {
        comes(PERSON_A, LOUD);
        final Notification n = summary();
        assertEquals("Khandaq", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString());
        for (final String said : new String[]{Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT,
                Notification.EXTRA_SUB_TEXT, Notification.EXTRA_SUMMARY_TEXT, Notification.EXTRA_TITLE_BIG})
        {
            assertNull(said, n.extras.getCharSequence(said));
        }
        assertNull(n.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES));
        assertNull(n.getLargeIcon());
        assertNull(n.tickerText);
        assertFalse(n.extras.containsKey(Notification.EXTRA_PEOPLE_LIST));
    }

    @Test
    public void a_tap_on_the_summary_opens_the_app_and_empties_the_list()
    {
        comes(PERSON_A, LOUD);
        assertTrue(shadowOf(summary().contentIntent).isActivityIntent());
        final Intent opens = shadowOf(summary().contentIntent).getSavedIntent();
        assertEquals(StartMainActivityWrapper.class.getName(), opens.getComponent().getClassName());
        assertEquals("1", opens.getStringExtra("CLEAR_NEW_MESSAGE_NOTIFICATION"));
        assertFalse(opens.hasExtra(HelperMsgNotification.EXTRA_OPEN_CHAT_KEY));
    }

    @Test
    public void the_summary_goes_with_the_last_one()
    {
        comes(PERSON_A, LOUD);
        comes(PERSON_B, LOUD);
        passes(NotificationGroup.SETTLE_MS);
        isRead(PERSON_A);
        assertNull(shown(PERSON_A));
        assertNotNull(summary());
        passes(5 * NotificationGroup.SETTLE_MS);
        assertNotNull(summary());
        assertNotNull(shown(PERSON_B));
        isRead(PERSON_B);
        assertEquals(0, shadowOf(nm).getAllNotifications().size());
    }

    @Test
    public void the_summary_goes_when_all_are_taken_away_at_once()
    {
        comes(PERSON_A, LOUD);
        comes(PERSON_B, LOUD);
        comes(null, LOUD);
        assertEquals(4, shadowOf(nm).getAllNotifications().size());
        passes(NotificationGroup.SETTLE_MS);
        isRead(null);
        assertEquals(0, shadowOf(nm).getAllNotifications().size());
    }

    @Test
    public void one_without_a_chat_stands_in_the_group_too()
    {
        comes(null, LOUD);
        assertEquals(NotificationGroup.KEY,
                     shadowOf(nm).getNotification(MainActivity.Notification_new_message_ID).getGroup());
        assertNotNull(summary());
    }

    @Test
    public void one_that_leaves_the_group_takes_the_summary_with_it()
    {
        comes(PERSON_A, LOUD);
        passes(NotificationGroup.SETTLE_MS);
        comes(PERSON_A, QUIET);
        assertNull(shown(PERSON_A).getGroup());
        assertNull(summary());
    }

    @Test
    public void what_is_not_of_the_group_keeps_no_summary()
    {
        final Notification call = new NotificationCompat.Builder(context, LOUD)
                .setSmallIcon(R.drawable.ic_stat_khandaq).build();
        nm.notify(1, call);
        comes(PERSON_A, LOUD);
        passes(NotificationGroup.SETTLE_MS);
        isRead(PERSON_A);
        assertNull(summary());
        assertEquals(1, shadowOf(nm).getAllNotifications().size());
    }

    @Test
    public void what_an_earlier_process_posted_counts()
    {
        comes(PERSON_A, LOUD);
        comes(PERSON_B, LOUD);
        passes(NotificationGroup.SETTLE_MS);
        ReflectionHelpers.setStaticField(NotificationGroup.class, "posted_ms", -NotificationGroup.SETTLE_MS);
        isRead(PERSON_A);
        assertNotNull(summary());
        isRead(PERSON_B);
        assertNull(summary());
    }

    // ---- the list of the phone lags ----

    @Test
    public void the_summary_waits_while_one_just_posted_may_not_be_listed()
    {
        comes(PERSON_A, LOUD);
        passes(NotificationGroup.SETTLE_MS);
        Shade.listed = nm.getActiveNotifications();
        comes(PERSON_B, LOUD);
        // The phone does not list B yet, and with the summary it would take B away.
        isRead(PERSON_A);
        assertNotNull(summary());
        Shade.listed = null;
        passes(NotificationGroup.SETTLE_MS);
        assertNotNull(summary());
        assertNotNull(shown(PERSON_B));
        isRead(PERSON_B);
        assertNull(summary());
    }

    @Test
    public void one_taken_away_at_once_takes_the_summary_a_moment_later()
    {
        comes(PERSON_A, LOUD);
        isRead(PERSON_A);
        assertNotNull(summary());
        passes(NotificationGroup.SETTLE_MS - 1);
        assertNotNull(summary());
        passes(1);
        assertNull(summary());
    }

    @Test
    public void one_posted_while_waiting_keeps_the_summary()
    {
        comes(PERSON_A, LOUD);
        isRead(PERSON_A);
        passes(NotificationGroup.SETTLE_MS / 2);
        comes(PERSON_B, LOUD);
        Shade.listed = new StatusBarNotification[0];
        passes(NotificationGroup.SETTLE_MS / 2);
        assertNotNull(summary());
        Shade.listed = null;
        passes(5 * NotificationGroup.SETTLE_MS);
        assertNotNull(summary());
        isRead(PERSON_B);
        assertNull(summary());
    }

    @Test
    public void one_just_taken_away_does_not_count_though_the_phone_lists_it()
    {
        comes(PERSON_A, LOUD);
        comes(PERSON_B, LOUD);
        passes(NotificationGroup.SETTLE_MS);
        Shade.listed = nm.getActiveNotifications();
        isRead(PERSON_A);
        assertNotNull(summary());
        isRead(PERSON_B);
        assertNull(summary());
    }

    @Test
    public void one_that_came_again_after_it_was_taken_away_counts()
    {
        comes(PERSON_A, LOUD);
        comes(PERSON_B, LOUD);
        passes(NotificationGroup.SETTLE_MS);
        isRead(PERSON_A);
        comes(PERSON_A, LOUD);
        ReflectionHelpers.setStaticField(NotificationGroup.class, "posted_ms", -NotificationGroup.SETTLE_MS);
        isRead(PERSON_B);
        assertNotNull(summary());
        assertNotNull(shown(PERSON_A));
    }

    @Test
    public void what_the_person_put_away_is_looked_at_again_once_the_list_has_settled()
    {
        comes(PERSON_A, LOUD);
        comes(PERSON_B, LOUD);
        passes(NotificationGroup.SETTLE_MS);
        Shade.listed = nm.getActiveNotifications();
        // The person swiped B away, and the phone still lists it.
        nm.cancel(HelperMsgNotification.msg_notification_tag(PERSON_B), HelperMsgNotification.MSG_NOTIFICATION_ID);
        isRead(PERSON_A);
        assertNotNull(summary());
        Shade.listed = null;
        passes(NotificationGroup.SETTLE_MS);
        assertNull(summary());
    }

    @Test
    public void taken_away_long_ago_and_listed_is_one_that_stands()
    {
        comes(PERSON_A, LOUD);
        comes(PERSON_B, LOUD);
        passes(NotificationGroup.SETTLE_MS);
        final StatusBarNotification[] both = nm.getActiveNotifications();
        isRead(PERSON_A);
        passes(NotificationGroup.SETTLE_MS);
        Shade.listed = both;
        isRead(PERSON_B);
        assertNotNull(summary());
    }

    @Test
    public void a_list_that_does_not_come_keeps_the_summary()
    {
        comes(PERSON_A, LOUD);
        passes(NotificationGroup.SETTLE_MS);
        Shade.unreadable = true;
        isRead(PERSON_A);
        passes(5 * NotificationGroup.SETTLE_MS);
        assertNotNull(summary());
    }

    // ---- the others that come through the group ----

    @Test
    public void a_wake_with_tox_down_stands_in_the_group_until_the_app_opens()
    {
        final boolean startedBefore = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = false;
        try
        {
            MainApplication.ensureFcmNotificationChannel(context);
            WakePush.onWake(context, true);
        }
        finally
        {
            TrifaToxService.is_tox_started = startedBefore;
        }
        final Notification n = shadowOf(nm).getNotification(WakePush.WAITING_NOTIFICATION_TAG,
                                                            WakePush.WAITING_NOTIFICATION_ID);
        assertNotNull(n);
        assertEquals(KhandaqPush.FCM_WAKE_CHANNEL_ID, n.getChannelId());
        assertEquals(NotificationGroup.KEY, n.getGroup());
        assertSummaryOn(KhandaqPush.FCM_WAKE_CHANNEL_ID);
        passes(NotificationGroup.SETTLE_MS);
        WakePush.cancelWaiting(context);
        assertEquals(0, shadowOf(nm).getAllNotifications().size());
    }

    @Test
    public void every_notification_that_may_alert_comes_through_the_group() throws Exception
    {
        final String messages = code("HelperMsgNotification.java");
        assertEquals(2, count(messages, "NotificationGroup.builder("));
        assertEquals(3, count(messages, "NotificationGroup.post("));
        assertEquals(4, count(messages, "NotificationGroup.cancel("));
        assertEquals(1, count(messages, "post_msg_notification(context_s, nm, nf_key, notification3);"));
        final String previews = code("PushPreviewReceiver.java");
        assertEquals(1, count(previews, "NotificationGroup.builder("));
        assertEquals(1, count(previews,
                              "HelperMsgNotification.post_msg_notification(context, nm, chatKey, notification);"));
        final String wakes = code("WakePush.java");
        assertEquals(1, count(wakes, "NotificationGroup.builder("));
        assertEquals(1, count(wakes, "NotificationGroup.post("));
        assertEquals(1, count(wakes, "NotificationGroup.cancel("));
        for (final String code : new String[]{messages, previews, wakes})
        {
            assertFalse(code.contains("new NotificationCompat.Builder("));
            assertFalse(code.contains(".notify("));
            assertFalse(code.contains("nm.cancel("));
            assertFalse(code.contains("notificationManager.cancel("));
        }
    }

    private static String code(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final File file = new File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return AntispamOnRequestTest.code(new String(Files.readAllBytes(file.toPath()),
                                                             StandardCharsets.UTF_8));
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    private static int count(final String text, final String what)
    {
        int n = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
        {
            n++;
        }
        return n;
    }

    /** No resources of the app are in Robolectric's here: this string is as values/strings.xml has it. */
    private static Context context()
    {
        final Context base = ApplicationProvider.getApplicationContext();
        final Resources real = base.getResources();
        final Resources strings = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                return (id == R.string.notification_app_title) ? "Khandaq" : "string " + id;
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
}
