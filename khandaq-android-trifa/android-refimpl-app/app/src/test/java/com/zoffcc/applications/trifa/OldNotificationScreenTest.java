package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/PARITY-settings.md, A-163 and A-165; 26.12.2026): Android's old notification screen
 * (pref_notification.xml, SettingsActivity.NotificationPreferenceFragment and NotificationRingtoneSettingsActivity),
 * which nothing has opened since 0.2.10, kept two values that went on acting with no way back: its Send read receipts,
 * which held back the receipt of delivery (msgV2: direct, relay, group confirm), and a percent for the volume of the
 * sound the app plays itself. Neither is read now: whatever a release up to 0.2.8 kept there, the receipt of delivery
 * goes and that sound plays at the ringtone's own volume. The read marks stay the row of Settings > Privacy alone.
 */
public class OldNotificationScreenTest
{
    /** The Send read receipts of the old screen: the receipt of delivery, not the read marks. */
    static final String RECEIPTS = "pref_send_read_receipts";
    /** The percent of the old screen's volume, and the constant that names it. */
    static final String VOLUME = "notifications_new_message_volume_percent";
    private static final String VOLUME_CONSTANT = "PREF_NOTIFICATION_VOLUME_PERCENT";
    /** The ringtone screen of the old screen, which keeps the volume: its own code may name it. */
    private static final String OLD_SCREEN = "NotificationRingtoneSettingsActivity.java";

    private boolean seenBefore;
    private boolean typingBefore;

    @Before
    public void setUp()
    {
        seenBefore = PrivacyPreference.sendsSeenReceipts;
        typingBefore = PrivacyPreference.sendsTyping;
    }

    @After
    public void tearDown()
    {
        PrivacyPreference.sendsSeenReceipts = seenBefore;
        PrivacyPreference.sendsTyping = typingBefore;
    }

    @Test
    public void no_code_but_the_old_screen_reads_what_it_kept() throws IOException
    {
        final List<String> readers = new ArrayList<>();
        final List<File> sources = new ArrayList<>();
        collect(root(), sources);
        assertTrue("the sources of the app are found", sources.size() > 100);
        for (final File source : sources)
        {
            if (source.getName().equals(OLD_SCREEN))
            {
                continue;
            }
            final String code = AntispamOnRequestTest.code(
                    new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8));
            if (code.contains("\"" + RECEIPTS + "\"") || code.contains("\"" + VOLUME + "\"")
                || code.contains(VOLUME_CONSTANT))
            {
                readers.add(source.getName());
            }
        }
        Collections.sort(readers);
        assertEquals("what reads a value of the old notification screen", Collections.emptyList(), readers);
    }

    @Test
    public void the_receipt_of_delivery_goes_with_no_setting_asked()
    {
        final String wrapper = body(java("HelperFriend.java"), "static void send_friend_msg_receipt_v2_wrapper(");
        assertTrue(wrapper.contains(
                "MainActivity.tox_util_friend_send_msg_receipt_v2(friend_number, t_sec_receipt, msg_id_buffer);"));
        for (final String asked : new String[]{"PREF_", "Preference", "getBoolean(", "settings"})
        {
            assertFalse("the receipt of delivery asks " + asked, wrapper.contains(asked));
        }
    }

    @Test
    public void the_sound_the_app_plays_takes_no_volume_from_the_settings()
    {
        final String sound = body(java("HelperMsgNotification.java"),
                                  "static void play_message_sound_only(@Nullable final String chat_sound)");
        assertTrue(sound.contains("ringtone.play();"));
        assertFalse("the sound the app plays takes a volume of its own", sound.contains("setVolume("));
        assertFalse(sound.contains(VOLUME_CONSTANT));
    }

    @Test
    public void the_read_marks_follow_the_row_of_privacy_alone()
    {
        final MemoryPreferences settings = new MemoryPreferences();
        settings.values.put(RECEIPTS, false);
        PrivacyPreference.sendsSeenReceipts = false;
        PrivacyPreference.load(settings);
        assertTrue("the old switch turned off leaves the read marks on", PrivacyPreference.sendsSeenReceipts);

        settings.values.put(RECEIPTS, true);
        settings.values.put(PrivacyPreference.KEY_SEEN_RECEIPTS, false);
        PrivacyPreference.load(settings);
        assertFalse("the row of Privacy turned off stops them", PrivacyPreference.sendsSeenReceipts);
    }

    /** The Java and Kotlin sources of the app, from the module directory or the project root. */
    private static File root()
    {
        for (final String path : new String[]{"src/main/java", "app/src/main/java"})
        {
            final File dir = new File(path);
            if (dir.isDirectory())
            {
                return dir;
            }
        }
        throw new AssertionError("src/main/java not found from " + new File("").getAbsolutePath());
    }

    private static void collect(final File dir, final List<File> sources)
    {
        final File[] entries = dir.listFiles();
        if (entries == null)
        {
            return;
        }
        for (final File entry : entries)
        {
            if (entry.isDirectory())
            {
                collect(entry, sources);
            }
            else if (entry.getName().endsWith(".java") || entry.getName().endsWith(".kt"))
            {
                sources.add(entry);
            }
        }
    }
}
