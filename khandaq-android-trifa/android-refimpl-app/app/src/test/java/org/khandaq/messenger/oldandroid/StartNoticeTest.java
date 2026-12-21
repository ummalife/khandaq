package org.khandaq.messenger.oldandroid;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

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
 * KHANDAQ (SYS-03): the broadcasts of an update and of a restart reach the receiver of the manifest, which asks the
 * person to open Khandaq until a screen of it is open. On Android 8 and 9 with Start after a restart on, a restart opens
 * it instead, as before.
 */
public class StartNoticeTest extends OnOldAndroid
{
    private static final String TRIFA = "com.zoffcc.applications.trifa.";
    private static final String FIRST_SCREEN = TRIFA + "StartMainActivityWrapper";

    @Test
    public void khandaq_asks_to_be_opened_after_an_update_and_after_a_restart() throws Exception
    {
        start("ru", "en-US");
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app());
        comes(Intent.ACTION_MY_PACKAGE_REPLACED);
        assertNull("asked without a profile", asked());
        OldAndroidProfile.leave(app());

        comes(Intent.ACTION_MY_PACKAGE_REPLACED);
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

        // The first screen takes it away, the PIN's too, and nothing is asked while one is open.
        final Screen pin = new Screen(intentOf(TRIFA + "PinActivity"));
        assertNull("still asked with a screen open", asked());
        comes(Intent.ACTION_MY_PACKAGE_REPLACED);
        assertNull("asked with a screen open", asked());
        pin.close();

        comes(Intent.ACTION_BOOT_COMPLETED);
        assertNotNull("not asked after a restart", asked());
        assertNull("a screen opened by itself", opened());
        new Screen(intentOf(TRIFA + "PinActivity")).close();
        assertNull("still asked", asked());

        prefs.edit().putBoolean("start_on_boot", true).commit();
        comes(Intent.ACTION_BOOT_COMPLETED);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
        {
            assertEquals("Start after a restart", FIRST_SCREEN, opened());
            assertNull("asked although it opens itself", asked());
        }
        else
        {
            assertNull("a screen opened by itself", opened());
            assertNotNull("not asked after a restart", asked());
        }

        manager().cancelAll();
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
        while (opened() != null)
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

    /** The screen that was started next, or null. */
    @Nullable
    private static String opened()
    {
        final Intent next = Shadows.shadowOf(app()).getNextStartedActivity();
        return next == null ? null : next.getComponent().getClassName();
    }
}
