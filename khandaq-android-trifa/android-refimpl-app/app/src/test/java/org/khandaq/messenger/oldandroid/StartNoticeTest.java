package org.khandaq.messenger.oldandroid;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.SharedPreferences;

import com.zoffcc.applications.trifa.OldAndroidProfile;

import org.junit.Test;
import org.khandaq.messenger.KhandaqPush;
import org.khandaq.messenger.R;
import org.robolectric.Shadows;

import java.util.List;

import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SYS-03; docs/DESIGN-start-without-screen.md, sections 2, 3 and 10): the broadcasts of an update and of a
 * restart reach the receiver of the manifest. Where Khandaq can start by itself it asks its service, on every version,
 * and opens no screen (commit 8); where it cannot, it asks the person to open Khandaq until a screen of it is open. On
 * Android 8 and 9 Start after a restart opened a screen before commit 8; it opens none now.
 */
public class StartNoticeTest extends OnOldAndroid
{
    private static final String TRIFA = "com.zoffcc.applications.trifa.";
    private static final String FIRST_SCREEN = TRIFA + "StartMainActivityWrapper";
    private static final String SERVICE = TRIFA + "TrifaToxService";
    private static final String BY_ITSELF = "com.zoffcc.applications.trifa.START_BY_ITSELF";

    @Test
    public void khandaq_starts_by_itself_or_asks_to_be_opened_after_an_update_and_after_a_restart() throws Exception
    {
        start("ru", "en-US");
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app());
        // Settings writes the defaults of its page: the switch is on, and the key before is not written.
        android.preference.PreferenceManager.setDefaultValues(app(), R.xml.pref_general, true);
        assertTrue(prefs.getBoolean("start_after_restart", false));
        assertTrue(!prefs.contains("start_on_boot"));

        comes(Intent.ACTION_MY_PACKAGE_REPLACED);
        assertNull("asked without a profile", asked());
        assertNull("started without a profile", started());
        OldAndroidProfile.leave(app());

        // No save holds the profile: that is the person's start to look at (row 10).
        comes(Intent.ACTION_MY_PACKAGE_REPLACED);
        assertNull("started with no save", started());
        comes(Intent.ACTION_MY_PACKAGE_REPLACED);
        final Notification asked = asked();
        assertNotNull("not asked after an update", asked);
        assertEquals(app().getString(R.string.notification_open_to_receive),
                     String.valueOf(asked.extras.getCharSequence(Notification.EXTRA_TEXT)));
        assertEquals(KhandaqPush.FCM_WAKE_CHANNEL_ID, asked.getChannelId());
        assertNotNull("no such channel", manager().getNotificationChannel(asked.getChannelId()));
        assertEquals("it rings", Notification.GROUP_ALERT_SUMMARY, asked.getGroupAlertBehavior());
        assertTrue("it rings", asked.getGroup() != null && (asked.flags & Notification.FLAG_GROUP_SUMMARY) == 0);
        assertNull("a screen opened by itself", opened());
        asked.contentIntent.send();
        assertEquals("the tap", FIRST_SCREEN, opened());

        // The first screen takes it away, the PIN's too, and nothing is asked or started while one is open.
        final Screen pin = new Screen(intentOf(TRIFA + "PinActivity"));
        assertNull("still asked with a screen open", asked());
        comes(Intent.ACTION_MY_PACKAGE_REPLACED);
        assertNull("asked with a screen open", asked());
        assertNull("started with a screen open", started());
        pin.close();

        // With its save, Khandaq starts by itself after a restart and after an update: nobody is asked, nothing opens.
        OldAndroidProfile.leaveSave(app());
        comes(Intent.ACTION_BOOT_COMPLETED);
        assertEquals("after a restart", "RESTART", startedFor());
        assertNull("asked although it starts by itself", asked());
        assertNull("a screen opened by itself", opened());
        comes(Intent.ACTION_MY_PACKAGE_REPLACED);
        assertEquals("after an update", "UPDATE", startedFor());
        assertNull(asked());

        // Two starts by itself of this version that brought no Tox: the person is asked instead (row 11).
        comes(Intent.ACTION_BOOT_COMPLETED);
        assertNull("started a third time", started());
        assertNotNull("not asked after two starts that brought no Tox", asked());
        manager().cancelAll();

        // Start after a restart off: nothing after a restart; the key before opens no screen on any version.
        prefs.edit().putBoolean("start_after_restart", false).putBoolean("start_on_boot", true).commit();
        comes(Intent.ACTION_BOOT_COMPLETED);
        assertNull("started with the switch off", started());
        assertNull("a screen opened by itself", opened());
        assertNull("asked with the switch off", asked());

        prefs.edit().putBoolean("notifications_new_message", false).commit();
        comes(Intent.ACTION_MY_PACKAGE_REPLACED);
        assertNull("asked with the notifications off", asked());
    }

    private static NotificationManager manager()
    {
        return app().getSystemService(NotificationManager.class);
    }

    /** The system sends {@code action}: Robolectric takes the receivers of the merged manifest. */
    private static void comes(final String action)
    {
        while (opened() != null || started() != null)
        {
            // what was started before does not count
        }
        app().sendBroadcast(new Intent(action).setPackage(app().getPackageName()));
        idle(0);
    }

    /** The one notification there is, or null. */
    @Nullable
    private static Notification asked()
    {
        final List<Notification> all = Shadows.shadowOf(manager()).getAllNotifications();
        assertTrue("notifications: " + all, all.size() <= 1);
        return all.isEmpty() ? null : all.get(0);
    }

    /** The service that was asked to start next, or null: only ours, for a start by itself. */
    @Nullable
    private static Intent started()
    {
        final Intent next = Shadows.shadowOf(app()).getNextStartedService();
        if (next != null)
        {
            assertEquals(SERVICE, next.getComponent().getClassName());
            assertEquals(BY_ITSELF, next.getAction());
        }
        return next;
    }

    /** Why the service was asked to start, or null when it was not. */
    @Nullable
    private static String startedFor()
    {
        final Intent next = started();
        return next == null ? null : next.getStringExtra("kq_start_why");
    }

    /** The screen that was started next, or null. */
    @Nullable
    private static String opened()
    {
        final Intent next = Shadows.shadowOf(app()).getNextStartedActivity();
        return next == null ? null : next.getComponent().getClassName();
    }
}
