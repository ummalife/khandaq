package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, CNT-12): Clear history in a contact's dossier, as a group's has it and as iOS and the desktop do:
 * a row in the danger colour asks first; then the conversation's messages and their files go from this device only,
 * the contact stays and nothing goes out.
 */
public class ContactClearHistoryTest
{
    @Test
    public void the_dossier_has_the_row_in_the_danger_colour_before_block_and_remove()
    {
        final String layout = read("src/main/res/layout/air_dossier.xml");
        final int clear = layout.indexOf("android:id=\"@+id/air_dossier_clear\"");
        final int danger = layout.indexOf("android:id=\"@+id/air_dossier_danger\"");
        assertTrue(clear > 0 && clear < danger);
        final String row = layout.substring(clear, danger);
        assertTrue(row, row.contains("android:text=\"@string/air_dossier_clear_history\""));
        assertTrue(row, row.contains("android:textColor=\"?attr/kqDanger\""));
        final String dossier = java("AirDossier.java");
        assertTrue(dossier.contains("final View clear = root.findViewById(R.id.air_dossier_clear);"));
        assertTrue(dossier.contains("clear.setOnClickListener(v -> listener.onDossierClearHistory());"));
    }

    @Test
    public void the_row_asks_then_clears_this_device_only_and_reads_the_log_again()
    {
        final String ask = body(java("AirChatPanel.java"), "public void onDossierClearHistory()");
        assertTrue(ask, ask.contains("activity.getString(R.string.air_dossier_clear_history), R.drawable.kq_ic_trash,"
                                     + " true,"));
        assertTrue(ask, ask.contains("() -> {"));
        assertTrue(ask, ask.contains("FriendHistory.clearHere(key);"));
        assertTrue(ask, ask.contains("reloadLog();"));

        final String clear = body(java("FriendHistory.java"), "static void clearHere(final String friendPubkey)");
        assertTrue(clear, clear.contains("orma.deleteFromMessage().tox_friendpubkeyEq(friendPubkey).execute();"));
        assertTrue(clear, clear.contains("orma.deleteFromFileDB().tox_public_key_stringEq(friendPubkey).execute();"));
        assertTrue(clear, clear.contains("AirRepository.onFriendMessageDeleted(friendPubkey);"));
        // The contact stays: nothing of the friend itself goes, and nothing goes to toxcore.
        assertFalse(clear, clear.contains("delete_friend"));
        assertFalse(clear, clear.contains("tox_friend_delete"));
        assertFalse(clear, clear.contains("tox_friend_send"));
    }

    @Test
    public void the_words_speak_all_four_languages()
    {
        for (final String folder : LANGUAGES)
        {
            for (final String name : new String[]{"air_dossier_clear_history", "air_dossier_clear_history_title",
                                                  "air_dossier_clear_history_message"})
            {
                final String words = string(folder, name);
                assertNotNull(folder + " " + name, words);
                assertFalse(folder + " " + name, words.trim().isEmpty());
            }
            // The same verb as a group's Clear history.
            assertEquals(folder, string(folder, "air_group_clear_history"),
                         string(folder, "air_dossier_clear_history"));
        }
    }
}
