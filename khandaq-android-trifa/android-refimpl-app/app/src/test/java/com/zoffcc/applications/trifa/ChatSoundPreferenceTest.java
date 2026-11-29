package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** KHANDAQ (sounds, 29.11): "Sounds in chat" is on for a new install and keeps what the person chose. */
public class ChatSoundPreferenceTest
{
    private boolean before;

    @Before
    public void setUp()
    {
        before = ChatSoundPreference.on;
    }

    @After
    public void tearDown()
    {
        ChatSoundPreference.on = before;
    }

    @Test
    public void on_for_a_new_install_and_kept_across_starts()
    {
        final MemoryPreferences settings = new MemoryPreferences();
        ChatSoundPreference.on = false;
        ChatSoundPreference.load(settings);
        assertTrue(ChatSoundPreference.on);

        ChatSoundPreference.set(settings, false);
        assertFalse(ChatSoundPreference.on);
        assertEquals(Boolean.FALSE, settings.values.get(ChatSoundPreference.KEY));

        ChatSoundPreference.on = true;
        ChatSoundPreference.load(settings);
        assertFalse(ChatSoundPreference.on);

        ChatSoundPreference.set(settings, true);
        ChatSoundPreference.load(settings);
        assertTrue(ChatSoundPreference.on);
    }

    @Test
    public void a_value_that_cannot_be_read_counts_as_on()
    {
        final MemoryPreferences settings = new MemoryPreferences();
        settings.values.put(ChatSoundPreference.KEY, "yes");
        ChatSoundPreference.on = false;
        ChatSoundPreference.load(settings);
        assertTrue(ChatSoundPreference.on);
    }

    @Test
    public void it_follows_its_key_and_a_clear_of_all_preferences()
    {
        assertTrue(ChatSoundPreference.concerns(ChatSoundPreference.KEY));
        assertTrue(ChatSoundPreference.concerns(null));
        assertFalse(ChatSoundPreference.concerns("notifications_new_message_ringtone"));
    }
}
