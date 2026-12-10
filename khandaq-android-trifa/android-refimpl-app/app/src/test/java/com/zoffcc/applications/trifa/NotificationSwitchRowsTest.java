package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, NOT-05): Settings > Notifications has Notify about new messages, Show message text and Sound,
 * in the desktop's order. The first and the last were read by every notification and had no row since the redesign,
 * so a phone that had turned them off in an older version had no way to turn them on again.
 */
public class NotificationSwitchRowsTest
{
    @Test
    public void the_plate_holds_notify_then_message_text_then_sound()
    {
        final String settings = java("SettingsTabFragment.java");
        assertTrue(settings.contains(
                "notificationsPlate = AirScreenKit.plateOf(context, allow, notify, preview, sound, busySound, background);"));
        // KHANDAQ (10.12.2026): Allow notifications first, shown only while Android does not show them
        // (NotificationPermissionTest).
        final int notify = settings.indexOf("new AirSettingRow(context, getString(R.string.air_settings_notify), false);");
        // KHANDAQ (task 18, A6): Notification content stands where Show message text stood.
        final int preview = settings.indexOf("final AirSettingRow preview = notificationLevelRow(context, prefs);");
        final int sound = settings.indexOf(
                "new AirSettingRow(context, getString(R.string.air_settings_notification_sound), false);");
        assertTrue(notify > 0 && preview > notify && sound > preview);
        // KHANDAQ (task 19C, NOT-09): then Sound while Busy, as on the desktop.
        assertTrue(settings.indexOf("new AirSettingRow(context, getString(R.string.air_settings_busy_sound), false);")
                   > sound);
    }

    @Test
    public void each_switch_shows_and_writes_its_own_key_through_the_preference()
    {
        final String settings = java("SettingsTabFragment.java");
        // KHANDAQ (parity GRP-08): and Only when someone mentions you is enabled or not with it.
        assertTrue(settings.contains("notify.withSwitch(MainActivity.PREF__notification, (button, checked) -> { "
                                     + "NotificationPreference.set(prefs, NotificationPreference.KEY_NOTIFY, checked); "
                                     + "showMentionsOnlyEnabled(); });"));
        assertTrue(settings.contains("mentionsOnly.withSwitch(GroupAttention.mentionsOnly, (button, checked) -> "
                                     + "NotificationPreference.set(prefs, GroupAttention.PREF_MENTIONS_ONLY, checked));"));
        assertTrue(settings.contains("NotificationPreference.setLevel(prefs, levels[which]);"));
        assertTrue(settings.contains("sound.withSwitch(MainActivity.PREF__notification_sound, (button, checked) -> "
                                     + "NotificationPreference.set(prefs, NotificationPreference.KEY_SOUND, checked));"));
    }

    @Test
    public void the_rows_speak_in_all_four_languages_with_the_desktop_words()
    {
        final String[][] words = {
                {"Notify about new messages", "Sound"},
                {"Уведомлять о новых сообщениях", "Звук"},
                {"التنبيه بالرسائل الجديدة", "الصوت"},
                {"新消息提醒", "声音"},
        };
        for (int i = 0; i < LANGUAGES.length; i++)
        {
            final String notify = string(LANGUAGES[i], "air_settings_notify");
            final String sound = string(LANGUAGES[i], "air_settings_notification_sound");
            assertNotNull(LANGUAGES[i], notify);
            assertNotNull(LANGUAGES[i], sound);
            assertEquals(LANGUAGES[i], words[i][0], notify);
            assertEquals(LANGUAGES[i], words[i][1], sound);
        }
    }
}
