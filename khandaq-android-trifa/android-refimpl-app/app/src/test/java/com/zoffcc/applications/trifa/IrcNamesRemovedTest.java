package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, G-35): Advanced, Chats had three hidden IRC names, which acted in one group alone, the bridge of
 * an IRC channel that TRIfA knew by its key, and no other client had them. They are gone: the rows, the words, what
 * read them and the hiding of the lines. The bridge's lines still show the IRC name as their sender.
 */
public class IrcNamesRemovedTest
{
    private static final String[] HOLDERS = {"GroupMessageListHolder_text_incoming_not_read.java",
                                             "GroupMessageListHolder_file_incoming_state_cancel.java",
                                             "ConferenceMessageListHolder_text_incoming_not_read.java"};

    @Test
    public void advanced_has_no_irc_names()
    {
        assertFalse(read(SettingsParitySource.RES + "xml/pref_general.xml").contains("toxirc_muted_peers"));
        assertFalse(java("SettingsActivity.java").contains("toxirc_muted_peers"));
        assertFalse(java("MainActivity.java").contains("toxirc_muted_peers"));
        for (final String folder : LANGUAGES)
        {
            assertNull(folder, string(folder, "air_pref_irc_name_1_title"));
            assertNull(folder, string(folder, "air_irc_message_hidden"));
        }
    }

    @Test
    public void the_bridge_lines_show_their_text_and_their_irc_sender()
    {
        for (final String holder : HOLDERS)
        {
            final String code = java(holder);
            assertFalse(holder, code.contains("PREF__toxirc_muted_peers"));
            assertFalse(holder, code.contains("air_irc_message_hidden"));
            assertTrue(holder, code.contains("ret.tox_peername = peer_name_corrected; ret.text = "));
        }
    }
}
