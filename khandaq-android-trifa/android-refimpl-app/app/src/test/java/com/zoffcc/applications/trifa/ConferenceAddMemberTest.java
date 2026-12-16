package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (ANR, 16.12.2026): a member who comes into a conference is added to its drawer on the main thread, and that
 * step read their friend row and stat'ed their photo in the encrypted store for a flag the drawer's item never read.
 * It reads nothing now; the row looks its photo up off the main thread itself (fill_drawer_peer_icon).
 */
public class ConferenceAddMemberTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_member_who_comes_is_added_to_the_drawer_without_a_read()
    {
        for (final String screen : new String[]{"ConferenceMessageListActivity.java", "ConferenceAudioActivity.java"})
        {
            final String add = ChatPinsTest.bare(ChatPinsTest.body(BubbleTokens.read(TRIFA + screen),
                                                                   "synchronized void add_group_user("));
            assertFalse(screen, add.contains("orma."));
            assertFalse(screen, add.contains("iocipher"));
            assertFalse(screen, add.contains(".length()>0"));
            assertTrue(screen, add.contains("new_item=newConferenceCustomDrawerPeerItem(false,peer_pubkey)."));
        }
    }
}
