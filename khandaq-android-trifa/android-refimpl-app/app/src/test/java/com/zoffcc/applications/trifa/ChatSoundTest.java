package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (sounds v2, 30.11): a chat's own sound (docs/SOUNDS.md, rules 10 and 12): its values, the decision with it,
 * the choices of "Choose sound" and the copy the push handler reads.
 */
public class ChatSoundTest
{
    private static final long NOW = 1_800_000_000L;

    @Test
    public void the_kept_value_reads_as_default_a_set_none_or_vibrate_and_anything_else_as_default()
    {
        assertEquals("", ChatSound.of(null));
        assertEquals("", ChatSound.of(""));
        assertEquals("", ChatSound.of("drums"));
        assertEquals("", ChatSound.of("NONE"));
        assertEquals("none", ChatSound.of("none"));
        assertEquals("vibrate", ChatSound.of("vibrate"));
        for (final String set : SoundSet.ALL)
        {
            assertEquals(set, ChatSound.of(set));
            assertEquals(set, ChatSound.ownSet(set));
            assertEquals(set, ChatSound.notificationSet(set, SoundSet.PAPER));
        }
        assertNull(ChatSound.ownSet(""));
        assertNull(ChatSound.ownSet("none"));
        assertNull(ChatSound.ownSet("vibrate"));
        assertEquals("paper", ChatSound.notificationSet("", "paper"));
        assertEquals("drops", ChatSound.notificationSet("", "drums"));
        assertTrue(ChatSound.soundOff("none"));
        assertTrue(ChatSound.soundOff("vibrate"));
        assertFalse(ChatSound.soundOff(""));
        assertFalse(ChatSound.soundOff("wood"));
    }

    private static SoundPolicy.Facts notified(final String chatSound, final String set, final boolean vibrate)
    {
        return new SoundPolicy.Facts().systemNotification(true).soundSet(set).vibrate(vibrate).chatSound(chatSound)
                                      .nowSec(NOW).nowMs(600_000L);
    }

    private static SoundPolicy.Facts onScreen(final String chatSound, final String set)
    {
        return new SoundPolicy.Facts().chatOnScreen(true).appInForeground(true).chatSounds(true).soundSet(set)
                                      .chatSound(chatSound).nowSec(NOW).nowMs(600_000L);
    }

    private static SoundPolicy.Decision arrived(final SoundPolicy.Facts facts)
    {
        return SoundPolicy.decision(SoundPolicy.Event.MESSAGE_ARRIVED, facts);
    }

    @Test
    public void a_set_of_the_chat_s_own_changes_its_notification_only()
    {
        final SoundPolicy.Decision wood = arrived(notified("wood", "paper", true));
        assertTrue(wood.show);
        assertEquals(SoundPolicy.Sound.NOTIFICATION, wood.sound);
        assertEquals("khandaq_wood_notification", wood.file);
        assertTrue(wood.vibrates);
        // message_in and message_out stay with the global set.
        assertEquals("khandaq_paper_message_in", arrived(onScreen("wood", "paper")).file);
        assertEquals("khandaq_paper_message_out",
                     SoundPolicy.decision(SoundPolicy.Event.MESSAGE_SENT, onScreen("wood", "paper")).file);
        // Default follows the global set; Drops by its names of version 1.
        assertEquals("khandaq_paper_notification", arrived(notified("", "paper", true)).file);
        assertEquals("khandaq_notification", arrived(notified("drops", "paper", true)).file);
    }

    @Test
    public void no_sound_shows_the_notification_without_sound_or_vibration_and_silences_message_in()
    {
        final SoundPolicy.Decision none = arrived(notified("none", "wood", true));
        assertTrue(none.show);
        assertEquals(SoundPolicy.Sound.NONE, none.sound);
        assertNull(none.file);
        assertFalse(none.vibrates);
        assertEquals(SoundPolicy.Variant.STILL, none.variant);
        assertEquals(SoundPolicy.Sound.NONE, arrived(onScreen("none", "wood")).sound);
        // It does not move the burst clock: no chat arrival.
        assertFalse(SoundPolicy.decide(SoundPolicy.Event.MESSAGE_ARRIVED, notified("none", "wood", true))
                               .isChatArrival());
        // Our own message_out is not the chat's sound.
        assertEquals(SoundPolicy.Sound.MESSAGE_OUT,
                     SoundPolicy.decide(SoundPolicy.Event.MESSAGE_SENT, onScreen("none", "wood")));
    }

    @Test
    public void vibrate_only_gives_no_sound_and_a_vibration_even_when_the_global_vibration_is_off()
    {
        for (final boolean globalVibration : new boolean[]{true, false})
        {
            final SoundPolicy.Decision vibrate = arrived(notified("vibrate", "wood", globalVibration));
            assertTrue(vibrate.show);
            assertNull(vibrate.file);
            assertTrue(vibrate.vibrates);
            assertEquals(SoundPolicy.Variant.VIBRATE, vibrate.variant);
        }
        assertEquals(SoundPolicy.Sound.NONE, arrived(onScreen("vibrate", "wood")).sound);
        // A mute still holds it back.
        final SoundPolicy.Decision muted = arrived(notified("vibrate", "wood", true).mutedUntil(NOW + 60L));
        assertFalse(muted.show);
        assertFalse(muted.vibrates);
    }

    @Test
    public void choose_sound_lists_default_each_set_and_no_sound()
    {
        assertEquals(Arrays.asList("", "drops", "clicks", "wood", "paper", "bubbles", "none"),
                     ChatMuteMenu.soundChoices());
    }

    private static String repeat(final String part, final int times)
    {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < times; i++)
        {
            out.append(part);
        }
        return out.toString();
    }

    @Test
    public void the_push_copy_keeps_each_chat_s_own_sound_in_either_case()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        final String friend = "AB" + repeat("12", 31);
        final String group = "cd" + repeat("34", 31);
        final Map<String, String> sounds = new HashMap<>();
        sounds.put(friend, "wood");
        sounds.put(group, "vibrate");
        sounds.put("EF" + repeat("56", 31), "");
        sounds.put("01" + repeat("78", 31), "drums");
        PushPreviewStore.storeChatSounds(prefs, sounds);
        assertEquals("wood", PushPreviewStore.chatSound(prefs, friend.toLowerCase(java.util.Locale.ROOT)));
        assertEquals("vibrate", PushPreviewStore.chatSound(prefs, group.toUpperCase(java.util.Locale.ROOT)));
        assertEquals("", PushPreviewStore.chatSound(prefs, "EF" + repeat("56", 31)));
        assertEquals("", PushPreviewStore.chatSound(prefs, "01" + repeat("78", 31)));
        assertEquals("", PushPreviewStore.chatSound(prefs, null));
        assertEquals(2, prefs.getStringSet(PushPreviewStore.KEY_CHAT_SOUND, null).size());
        final int commits = prefs.commits;
        PushPreviewStore.storeChatSounds(prefs, sounds);
        assertEquals("the same copy is not written again", commits, prefs.commits);
        PushPreviewStore.storeChatSounds(prefs, new HashMap<>());
        assertEquals("", PushPreviewStore.chatSound(prefs, friend));
    }
}
