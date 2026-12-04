package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, NOT-02): Notify about new messages, Show message text and Sound count for the next
 * notification the moment they are turned, in every process. Show message text used to reach the notifications the
 * app makes only once the main screen came back, as MainActivity read it in onCreate and onResume alone.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class NotificationPreferenceTest
{
    private boolean notifyBefore;
    private boolean textBefore;
    private boolean soundBefore;
    private SharedPreferences prefs;

    @Before
    public void setUp()
    {
        notifyBefore = MainActivity.PREF__notification;
        textBefore = MainActivity.PREF__notification_show_content;
        soundBefore = MainActivity.PREF__notification_sound;
        prefs = PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication());
        prefs.edit().clear().commit();
    }

    @After
    public void tearDown()
    {
        MainActivity.PREF__notification = notifyBefore;
        MainActivity.PREF__notification_show_content = textBefore;
        MainActivity.PREF__notification_sound = soundBefore;
    }

    @Test
    public void the_keys_are_those_the_notifications_and_the_push_handler_read()
    {
        assertEquals("notifications_new_message", NotificationPreference.KEY_NOTIFY);
        assertEquals("notification_show_content", NotificationPreference.KEY_SHOW_TEXT);
        assertEquals("notifications_new_message_sound", NotificationPreference.KEY_SOUND);
        final String push = java("PushPreviewReceiver.java");
        assertTrue(push.contains("settings.getBoolean(\"notifications_new_message\", true)"));
        assertTrue(push.contains("settings.getBoolean(\"notifications_new_message_sound\", true)"));
    }

    @Test
    public void all_three_are_on_for_a_new_install()
    {
        MainActivity.PREF__notification = false;
        MainActivity.PREF__notification_show_content = false;
        MainActivity.PREF__notification_sound = false;
        NotificationPreference.load(prefs);
        assertTrue(MainActivity.PREF__notification);
        assertTrue(MainActivity.PREF__notification_show_content);
        assertTrue(MainActivity.PREF__notification_sound);
    }

    @Test
    public void a_switch_turned_counts_at_once_and_is_kept()
    {
        NotificationPreference.load(prefs);
        NotificationPreference.set(prefs, NotificationPreference.KEY_SHOW_TEXT, false);
        assertFalse(MainActivity.PREF__notification_show_content);
        assertTrue(MainActivity.PREF__notification);
        assertTrue(MainActivity.PREF__notification_sound);
        assertFalse(prefs.getBoolean(NotificationPreference.KEY_SHOW_TEXT, true));

        NotificationPreference.set(prefs, NotificationPreference.KEY_SOUND, false);
        NotificationPreference.set(prefs, NotificationPreference.KEY_NOTIFY, false);
        assertFalse(MainActivity.PREF__notification_sound);
        assertFalse(MainActivity.PREF__notification);

        NotificationPreference.set(prefs, NotificationPreference.KEY_NOTIFY, true);
        assertTrue(MainActivity.PREF__notification);
        assertFalse("the others keep their own choice", MainActivity.PREF__notification_sound);
    }

    @Test
    public void a_value_of_another_type_counts_as_on()
    {
        prefs.edit().putString(NotificationPreference.KEY_SOUND, "no").commit();
        MainActivity.PREF__notification_sound = false;
        NotificationPreference.load(prefs);
        assertTrue(MainActivity.PREF__notification_sound);
    }

    @Test
    public void only_these_keys_and_a_cleared_store_concern_it()
    {
        assertTrue(NotificationPreference.concerns(null));
        assertTrue(NotificationPreference.concerns("notifications_new_message"));
        assertTrue(NotificationPreference.concerns("notification_show_content"));
        assertTrue(NotificationPreference.concerns("notifications_new_message_sound"));
        assertFalse(NotificationPreference.concerns("notifications_new_message_vibrate"));
        assertFalse(NotificationPreference.concerns("pref_chat_sounds"));
    }

    @Test
    public void every_process_loads_them_and_follows_every_change()
    {
        final String app = java("MainApplication.java");
        assertTrue(app.contains(
                "NotificationPreference.load(sp); sp.registerOnSharedPreferenceChangeListener(sp_change_listener);"));
        final String listener = body(app, "sp_change_listener = (sharedPreferences, key) ->");
        assertTrue(listener.contains(
                "if (NotificationPreference.concerns(key)) { NotificationPreference.load(sharedPreferences); }"));
    }
}
