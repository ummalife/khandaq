package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.service.notification.StatusBarNotification;

import androidx.test.core.app.ApplicationProvider;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.KhandaqPush;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SEC-05, A5; docs/WAKE.md 2.1 P9): what a wake that no key of the second space opened posts while the second
 * space runs, by the levels of both spaces, run through SpaceNotifications.wakeWithoutPreview and mainWake on the
 * vectors "placing" of this process (it knows both levels, and no key opened the wake): the main space's generic
 * notification under its own tag and channel, which the second space leaves when it closes; the second space's under
 * its own tag on its neutral channel, private on the lock screen with "Khandaq", "New message"; or nothing.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SpaceWakeTest
{
    private static final String ID = "0f1e2d3c4b5a69788796a5b4c3d2e1f0";
    private static final String SECOND_TAG = SpaceNotifications.TAG_PREFIX + WakePush.WAITING_NOTIFICATION_TAG;

    private Context app;
    private NotificationManager nm;
    private boolean notifyBefore;
    private int levelBefore;
    private boolean coreBefore;

    @Before
    public void setUp()
    {
        // The app's words: the wake's notification takes its title and text from the resources.
        app = new GroupRelayedHistoryTest.AppStrings(ApplicationProvider.getApplicationContext());
        nm = app.getSystemService(NotificationManager.class);
        notifyBefore = MainActivity.PREF__notification;
        levelBefore = MainActivity.PREF__notification_level;
        coreBefore = TrifaToxService.is_tox_started;
        // The second space's core stopped: its wake shows its notification, where a running core would be woken in
        // its place (WakePush.decide, WakePushTest); the flag is static, and other classes set it too.
        TrifaToxService.is_tox_started = false;
        Spaces.spacesOn = true;
        Spaces.run(new Spaces.Live(ID, "secret", new SpacePreferencesTest.MemoryStore()));
    }

    @After
    public void tearDown()
    {
        nm.cancelAll();
        Spaces.devicePreferences(app).edit().clear().commit();
        Spaces.runMain();
        Spaces.spacesOn = Spaces.SPACES;
        MainActivity.PREF__notification = notifyBefore;
        MainActivity.PREF__notification_level = levelBefore;
        TrifaToxService.is_tox_started = coreBefore;
    }

    /** The main space's level, the device's, and the second space's, this process's own, with both switched on. */
    private void levels(final int main, final int second)
    {
        Spaces.devicePreferences(app).edit().putBoolean(NotificationPreference.KEY_NOTIFY, true)
              .putInt(NotificationPreference.KEY_LEVEL, main).commit();
        MainActivity.PREF__notification = true;
        MainActivity.PREF__notification_level = second;
    }

    /** What stands in the shade now, by its tag. */
    private StatusBarNotification shown(final String tag)
    {
        for (final StatusBarNotification n : nm.getActiveNotifications())
        {
            if (tag.equals(n.getTag()))
            {
                return n;
            }
        }
        return null;
    }

    private void assertMainWake(final String why)
    {
        assertEquals(why, 1, nm.getActiveNotifications().length);
        final StatusBarNotification waiting = shown(WakePush.WAITING_NOTIFICATION_TAG);
        assertNotNull(why + ": the main space's, under its own tag", waiting);
        final Notification n = waiting.getNotification();
        assertEquals(why, KhandaqPush.FCM_WAKE_CHANNEL_ID, n.getChannelId());
        assertEquals(why, "Khandaq", n.extras.getString(Notification.EXTRA_TITLE));
        assertEquals(why, GroupRelayedHistoryTest.AppStrings.value("notification_fcm_wake_waiting"),
                     String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TEXT)));
        assertNull(why + ": none of the second space's public version", n.publicVersion);
    }

    private void assertSecondWake(final String why)
    {
        assertEquals(why, 1, nm.getActiveNotifications().length);
        final StatusBarNotification waiting = shown(SECOND_TAG);
        assertNotNull(why + ": the second space's, under its tag", waiting);
        final Notification n = waiting.getNotification();
        assertEquals(why, SpaceNotifications.CHANNEL, n.getChannelId());
        assertEquals(why, Notification.VISIBILITY_PRIVATE, n.visibility);
        assertNotNull(why, n.publicVersion);
        assertEquals(why, "Khandaq", n.publicVersion.extras.getString(Notification.EXTRA_TITLE));
        assertEquals(why, "New message",
                     String.valueOf(n.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT)));
    }

    @Test
    public void a_wake_without_a_preview_posts_what_the_levels_of_both_spaces_place() throws Exception
    {
        int cases = 0;
        for (final JsonElement element : vectors().getAsJsonArray("placing"))
        {
            final JsonObject vector = element.getAsJsonObject();
            // This process knows both levels, and the wake opened under no key of it.
            if (vector.get("second").isJsonNull() || !vector.get("opensUnder").isJsonNull())
            {
                continue;
            }
            nm.cancelAll();
            levels(level(vector.get("main").getAsString()), level(vector.get("second").getAsString()));
            SpaceNotifications.wakeWithoutPreview(app, true);
            final String why = vector.toString();
            switch (vector.get("shows").getAsString())
            {
                case "nothing":
                    assertEquals(why, 0, nm.getActiveNotifications().length);
                    break;
                case "generic-main":
                    assertMainWake(why);
                    break;
                case "generic-second":
                    assertSecondWake(why);
                    break;
                default:
                    throw new AssertionError("no such place in " + why);
            }
            cases++;
        }
        assertEquals(16, cases);
    }

    @Test
    public void the_second_space_s_notifications_switched_off_count_as_off()
    {
        levels(NotifyLevel.NORMAL, NotifyLevel.NORMAL);
        MainActivity.PREF__notification = false;
        SpaceNotifications.wakeWithoutPreview(app, true);
        assertMainWake("the main space's, as at the second space's Off");
        nm.cancelAll();
        Spaces.devicePreferences(app).edit().putBoolean(NotificationPreference.KEY_NOTIFY, false).commit();
        SpaceNotifications.wakeWithoutPreview(app, true);
        assertEquals("both switched off: nothing", 0, nm.getActiveNotifications().length);
    }

    @Test
    public void the_main_space_s_wake_keeps_to_its_own_switch_and_level_and_stays_when_the_second_space_closes()
    {
        levels(NotifyLevel.NORMAL, NotifyLevel.OFF);
        Spaces.devicePreferences(app).edit().putBoolean(NotificationPreference.KEY_NOTIFY, false).commit();
        SpaceNotifications.mainWake(app);
        assertEquals("its notifications switched off", 0, nm.getActiveNotifications().length);
        levels(NotifyLevel.OFF, NotifyLevel.OFF);
        SpaceNotifications.mainWake(app);
        assertEquals("at Off", 0, nm.getActiveNotifications().length);
        levels(NotifyLevel.NO_SENDER, NotifyLevel.OFF);
        SpaceNotifications.mainWake(app);
        assertMainWake("at No sender name");
        // What the second space posts after it is its own again.
        assertTrue(SpaceNotifications.applies());
        assertEquals(SECOND_TAG, SpaceNotifications.tag(WakePush.WAITING_NOTIFICATION_TAG));
        SpaceNotifications.removeAll(app);
        assertMainWake("the second space closed");
    }

    private static JsonObject vectors() throws Exception
    {
        final File file = new File("../../../tools/wake/wake_vectors.json");
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    private static int level(final String name)
    {
        switch (name)
        {
            case "off":
                return NotifyLevel.OFF;
            case "no_text":
                return NotifyLevel.NO_TEXT;
            case "no_sender":
                return NotifyLevel.NO_SENDER;
            case "normal":
                return NotifyLevel.NORMAL;
            default:
                throw new AssertionError("no level " + name);
        }
    }
}
