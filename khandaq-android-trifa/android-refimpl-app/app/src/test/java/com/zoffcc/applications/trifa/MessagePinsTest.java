package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (wave 1, 30.11.2026): the pinned message of a chat (MessagePins): one per chat, on this device, kept over a
 * restart, and gone with its message.
 */
public class MessagePinsTest
{
    private static final String AMINA = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";
    private static final String STUDY = "5717D1AA";

    @Test
    public void a_chat_has_one_pinned_message_and_a_new_pin_takes_its_place()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        final String chat = MessagePins.directKey(AMINA);
        assertEquals(MessagePins.NONE, MessagePins.pinnedId(prefs, chat));

        MessagePins.pin(prefs, chat, 41L);
        assertEquals(41L, MessagePins.pinnedId(prefs, chat));
        assertTrue(MessagePins.isPinned(prefs, chat, 41L));

        MessagePins.pin(prefs, chat, 57L);
        assertEquals(57L, MessagePins.pinnedId(prefs, chat));
        assertFalse(MessagePins.isPinned(prefs, chat, 41L));
        assertTrue(MessagePins.isPinned(prefs, chat, 57L));

        MessagePins.unpin(prefs, chat);
        assertEquals(MessagePins.NONE, MessagePins.pinnedId(prefs, chat));
        assertTrue(prefs.values.isEmpty());
    }

    @Test
    public void each_chat_keeps_its_own_pin_whatever_the_case_of_its_key()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        MessagePins.pin(prefs, MessagePins.directKey(AMINA), 41L);
        MessagePins.pin(prefs, MessagePins.groupKey(STUDY), 9L);

        assertEquals(41L, MessagePins.pinnedId(prefs, MessagePins.directKey(AMINA.toUpperCase())));
        assertEquals(9L, MessagePins.pinnedId(prefs, MessagePins.groupKey(STUDY.toLowerCase())));
        // A person and a group never share a key, even with the same characters.
        assertEquals(MessagePins.NONE, MessagePins.pinnedId(prefs, MessagePins.directKey(STUDY)));
        assertEquals(MessagePins.NONE, MessagePins.pinnedId(prefs, MessagePins.groupKey(AMINA)));

        MessagePins.unpin(prefs, MessagePins.groupKey(STUDY));
        assertEquals(41L, MessagePins.pinnedId(prefs, MessagePins.directKey(AMINA)));
    }

    @Test
    public void the_pin_is_still_there_after_a_restart()
    {
        final MemoryPreferences disk = new MemoryPreferences();
        MessagePins.pin(disk, MessagePins.groupKey(STUDY), 1234L);

        // A new process reads what the last one stored; nothing is kept in memory.
        final MemoryPreferences reread = new MemoryPreferences();
        reread.values.putAll(disk.values);
        assertEquals(1234L, MessagePins.pinnedId(reread, MessagePins.groupKey(STUDY)));
    }

    @Test
    public void a_message_that_is_gone_takes_its_pin_with_it()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        final String chat = MessagePins.directKey(AMINA);
        final Set<Long> log = new HashSet<>(Arrays.asList(40L, 41L, 42L));
        MessagePins.pin(prefs, chat, 41L);

        assertEquals(41L, MessagePins.resolve(prefs, chat, log::contains));
        assertEquals(41L, MessagePins.pinnedId(prefs, chat));

        // Deleted, here or by its author.
        log.remove(41L);
        assertEquals(MessagePins.NONE, MessagePins.resolve(prefs, chat, log::contains));
        assertEquals(MessagePins.NONE, MessagePins.pinnedId(prefs, chat));
        assertTrue(prefs.values.isEmpty());

        // Nothing pinned: nothing is asked of the log.
        assertEquals(MessagePins.NONE, MessagePins.resolve(prefs, chat, id -> {
            throw new AssertionError("asked for " + id);
        }));
    }

    @Test
    public void the_plate_finds_the_message_in_the_log_and_shows_its_start_on_one_line()
    {
        final long[] ids = {40L, 41L, 42L};
        final AirPinnedMessageBar.Log log = new AirPinnedMessageBar.Log()
        {
            @Override
            public int count()
            {
                return ids.length;
            }

            @Override
            public long idAt(final int position)
            {
                return ids[position];
            }

            @Override
            public String wordsOf(final long id)
            {
                return null;
            }
        };
        assertEquals(0, AirPinnedMessageBar.positionOf(log, 40L));
        assertEquals(2, AirPinnedMessageBar.positionOf(log, 42L));
        // Paged out or hidden by a search: the plate says so instead of jumping.
        assertEquals(-1, AirPinnedMessageBar.positionOf(log, 7L));

        assertEquals("Meet at the masjid after Asr bring the books",
                     AirPinnedMessageBar.oneLine("  Meet at the masjid\nafter Asr\n\n\tbring the books "));
        assertEquals("", AirPinnedMessageBar.oneLine(null));
    }

    @Test
    public void what_is_not_a_chat_or_a_message_is_never_pinned()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        assertNull(MessagePins.directKey(null));
        assertNull(MessagePins.directKey(" "));
        assertNull(MessagePins.groupKey(""));
        MessagePins.pin(prefs, null, 5L);
        MessagePins.pin(prefs, MessagePins.directKey(AMINA), 0L);
        MessagePins.pin(prefs, MessagePins.directKey(AMINA), -1L);
        assertTrue(prefs.values.isEmpty());
        assertEquals(0, prefs.commits);
        assertFalse(MessagePins.isPinned(prefs, MessagePins.directKey(AMINA), MessagePins.NONE));
        // A damaged value reads as no pin.
        prefs.values.put(MessagePins.directKey(AMINA), -7L);
        assertEquals(MessagePins.NONE, MessagePins.pinnedId(prefs, MessagePins.directKey(AMINA)));
        // Unpinning a chat with no pin writes nothing.
        MessagePins.unpin(prefs, MessagePins.groupKey(STUDY));
        assertEquals(0, prefs.commits);
    }
}
