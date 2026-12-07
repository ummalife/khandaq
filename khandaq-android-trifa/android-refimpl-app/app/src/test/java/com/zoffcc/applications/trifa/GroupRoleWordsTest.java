package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Locale;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 25, batch 0): a sentence about a role of a group names it as the list of roles does. The observer is
 * told to ask for the role Member (it said User), and toxcore's "voice" state is who can write, never a word a
 * reader takes for voice messages.
 */
public class GroupRoleWordsTest
{
    @Test
    public void an_observer_is_told_to_ask_for_the_role_member()
    {
        for (final String language : LANGUAGES)
        {
            final String member = string(language, "group_info_role_user");
            final String told = string(language, "group_send_observer_role");
            assertNotNull(language, member);
            assertNotNull(language, told);
            assertTrue(language + ": " + told, told.contains(member));
        }
        assertFalse(string("values", "group_send_observer_role").contains("User"));
    }

    @Test
    public void who_can_write_is_said_in_the_words_of_its_row()
    {
        for (final String language : LANGUAGES)
        {
            final String row = string(language, "air_gs_write").toLowerCase(Locale.ROOT);
            final String apply = string(language, "group_info_voice_state_set").toLowerCase(Locale.ROOT);
            assertTrue(language + ": " + apply, apply.contains(row));
        }
        assertFalse(string("values", "group_info_voice_state_set").toLowerCase(Locale.ROOT).contains("voice"));
    }
}
