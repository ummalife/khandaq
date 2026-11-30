package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;

import static com.zoffcc.applications.trifa.SoundPolicy.Sound.MESSAGE_IN;
import static com.zoffcc.applications.trifa.SoundPolicy.Sound.MESSAGE_OUT;
import static com.zoffcc.applications.trifa.SoundPolicy.Sound.NOTIFICATION;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (sounds v2, 30.11): the sound sets (docs/SOUNDS.md, rule 9 and "Sound sets"): their ids and order, the files
 * each gives, Drops for an id this version does not know, and the choice kept per device.
 */
public class SoundSetTest
{
    private String before;

    @Before
    public void setUp()
    {
        before = SoundSet.chosen;
    }

    @After
    public void tearDown()
    {
        SoundSet.chosen = before;
    }

    @Test
    public void five_sets_in_the_order_of_the_list_drops_first_and_by_default()
    {
        assertEquals(Arrays.asList("drops", "clicks", "wood", "paper", "bubbles"), SoundSet.ALL);
        assertEquals("drops", SoundSet.DEFAULT);
        assertEquals("khandaq_sound_set", SoundSet.KEY);
    }

    @Test
    public void each_set_gives_its_three_files_and_drops_the_names_of_version_1()
    {
        assertEquals("khandaq_message_in", SoundSet.rawName("drops", MESSAGE_IN));
        assertEquals("khandaq_message_out", SoundSet.rawName("drops", MESSAGE_OUT));
        assertEquals("khandaq_notification", SoundSet.rawName("drops", NOTIFICATION));
        for (final String set : new String[]{"clicks", "wood", "paper", "bubbles"})
        {
            assertEquals("khandaq_" + set + "_message_in", SoundSet.rawName(set, MESSAGE_IN));
            assertEquals("khandaq_" + set + "_message_out", SoundSet.rawName(set, MESSAGE_OUT));
            assertEquals("khandaq_" + set + "_notification", SoundSet.rawName(set, NOTIFICATION));
        }
        // The call tones are not a set's.
        assertNull(SoundSet.rawName("wood", SoundPolicy.Sound.CALL_OUTGOING));
        assertNull(SoundSet.rawName("wood", SoundPolicy.Sound.NONE));
    }

    @Test
    public void an_id_this_version_does_not_know_counts_as_drops()
    {
        for (final String id : new String[]{null, "", "glass", "Wood", " wood", "drops2"})
        {
            assertFalse(String.valueOf(id), SoundSet.known(id));
            assertEquals(String.valueOf(id), "drops", SoundSet.of(id));
            assertEquals(String.valueOf(id), "khandaq_notification", SoundSet.rawName(id, NOTIFICATION));
        }
        for (final String set : SoundSet.ALL)
        {
            assertTrue(set, SoundSet.known(set));
            assertEquals(set, SoundSet.of(set));
        }
    }

    @Test
    public void the_choice_is_kept_and_read_back_drops_for_a_new_install()
    {
        final MemoryPreferences settings = new MemoryPreferences();
        SoundSet.chosen = "paper";
        SoundSet.load(settings);
        assertEquals("drops", SoundSet.chosen);

        SoundSet.choose(settings, "wood");
        assertEquals("wood", SoundSet.chosen);
        assertEquals("wood", settings.values.get(SoundSet.KEY));

        SoundSet.chosen = "drops";
        SoundSet.load(settings);
        assertEquals("wood", SoundSet.chosen);
    }

    @Test
    public void a_stored_id_it_does_not_know_or_cannot_read_counts_as_drops()
    {
        final MemoryPreferences settings = new MemoryPreferences();
        settings.values.put(SoundSet.KEY, "glass");
        SoundSet.load(settings);
        assertEquals("drops", SoundSet.chosen);

        settings.values.put(SoundSet.KEY, 7);
        SoundSet.chosen = "wood";
        SoundSet.load(settings);
        assertEquals("drops", SoundSet.chosen);

        // An unknown pick is stored as what it counts as.
        SoundSet.choose(settings, "glass");
        assertEquals("drops", settings.values.get(SoundSet.KEY));
    }

    @Test
    public void it_follows_its_key_and_a_clear_of_all_preferences()
    {
        assertTrue(SoundSet.concerns(SoundSet.KEY));
        assertTrue(SoundSet.concerns(null));
        assertFalse(SoundSet.concerns(ChatSoundPreference.KEY));
    }
}
