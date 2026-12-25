package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A6; docs/DESIGN-spaces.md 9.2): the places that make a notification or a band read the level of
 * Notification content, not Show message text. Their words are made on the main thread from the database and the
 * notification manager, which the JVM tests do not have; NotifyLevelTest holds the rule to the shared vectors and
 * PushPreviewTextTest the words of a push preview.
 */
public class NotifyLevelWiringTest
{
    @Test
    public void nothing_reads_show_message_text_but_the_way_to_the_level()
    {
        for (final String name : new String[]{"HelperMsgNotification.java", "AirBand.java", "PushPreviewReceiver.java",
                                              "SettingsTabFragment.java", "MainActivity.java"})
        {
            final String source = java(name);
            assertFalse(name, source.contains("PREF__notification_show_content"));
            assertFalse(name, source.contains("getBoolean(\"notification_show_content\""));
        }
    }

    @Test
    public void off_shows_no_notification_band_or_preview()
    {
        final String helper = java("HelperMsgNotification.java");
        final String shown = body(helper, "static void show_msg_notification(final String nf_title, final String nf_text,"
                                          + " final String nf_key, final long sent_at_ms, @Nullable final String"
                                          + " group_peer_key, @Nullable final PushPreviewSeen.Event event)");
        assertTrue(shown.contains("if (!already_alerted && NotificationPreference.notificationsOn() && (context_s != null)"
                                  + " && AirBand.mayShow())"));
        assertTrue(shown.contains("if (NotificationPreference.notificationsOn()) {"));
        assertTrue(body(helper, "static void notify_incoming_request(").contains(
                "(!NotificationPreference.notificationsOn())"));
        assertTrue(body(helper, "static void notify_group_invite(").contains(
                "(!NotificationPreference.notificationsOn())"));
        assertTrue(java("PushPreviewReceiver.java").contains(
                "|| (NotificationPreference.level(settings) == NotifyLevel.OFF)"));
    }

    @Test
    public void no_sender_name_names_nobody_and_shows_no_photo()
    {
        final String helper = java("HelperMsgNotification.java");
        assertTrue(helper.contains("final boolean names = PREF__notification_level != NotifyLevel.NO_SENDER;"));
        assertTrue(helper.contains("final String senderLabel = names ? ForumTopicNotify.titled(resolve_sender_label("
                                   + "nf_title, chat_key), place_title) : null;"));
        assertTrue(helper.contains("if (names) { try { final android.graphics.Bitmap largeIcon ="));
        // Who wrote in a group, only at Normal.
        assertTrue(helper.contains("if ((PREF__notification_level == NotifyLevel.NORMAL) &&"
                                   + " !TextUtils.isEmpty(group_peer_key)"));
        final String band = java("AirBand.java");
        assertTrue(body(band, "static Content forMessage(").contains("if (level == NotifyLevel.NO_SENDER)"));
        assertTrue(body(band, "static Content forInvite(").contains(
                "if (MainActivity.PREF__notification_level == NotifyLevel.NO_SENDER)"));
        assertTrue(java("PushPreviewReceiver.java").contains("PushPreviewText.selectAt("));
    }
}
