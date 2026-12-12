package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 4.7): a version 2 backup carries the alias a person was given, never the name
 * the person gave themselves, which is in the Tox save. The restored row has no name, and the start used the save's
 * name only for a row it made itself, so every restored contact read "Contact #A1B2C3" until it came online or its
 * chat was opened.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class RestoredContactNameTest
{
    private static final String KEY = "2C8E5F1A9B3D7046E2A8C5F19D3B7E604A2F8C1D5E9B3A7046C2E8F1A5D9B3E7";

    @Test
    public void a_row_without_a_name_takes_the_one_of_the_save()
    {
        assertEquals("Yusuf", HelperFriend.stored_friend_name_at_start("", KEY, "Yusuf"));
        assertEquals("Yusuf", HelperFriend.stored_friend_name_at_start(null, KEY, "Yusuf"));
        assertEquals("Yusuf", HelperFriend.stored_friend_name_at_start("friend #3", KEY, "Yusuf"));
        assertEquals("Yusuf", HelperFriend.stored_friend_name_at_start("D9B3E7", KEY, "Yusuf"));
    }

    @Test
    public void a_known_name_stays_and_a_save_without_one_changes_nothing()
    {
        assertEquals("Amina", HelperFriend.stored_friend_name_at_start("Amina", KEY, "Yusuf"));
        assertEquals("", HelperFriend.stored_friend_name_at_start("", KEY, null));
        assertEquals("", HelperFriend.stored_friend_name_at_start("", KEY, "-1"));
        assertEquals("", HelperFriend.stored_friend_name_at_start("", KEY, " "));
    }

    @Test
    public void the_start_runs_it_for_a_row_it_found_and_writes_what_it_gives()
    {
        final String load = java("TrifaToxService.java");
        final int found = load.indexOf("exists_in_db = true;");
        final int write = load.indexOf("name(f.name).", found);
        assertTrue(found > 0 && write > found);
        assertTrue(load.substring(found, write).contains(
                "f.name = HelperFriend.stored_friend_name_at_start(f.name, f.tox_public_key_string, live_name);"));
    }
}
