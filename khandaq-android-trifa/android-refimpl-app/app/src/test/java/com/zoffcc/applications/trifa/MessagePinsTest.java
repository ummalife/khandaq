package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (wave 1, 30.11.2026): the pinned messages of a chat (MessagePins), on this device, kept over a restart, and
 * gone with their messages. KHANDAQ (inbox #110, 04.12.2026): several in a chat, as in Telegram; the cases of the
 * shared contract (design/DESIGN.md, "Pinned messages"), which iOS and the desktop pass too, are numbered as there.
 */
public class MessagePinsTest
{
    private static final String PERSON_A = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";
    private static final String STUDY = "5717D1AA";
    private static final long A = 41L;
    private static final long B = 57L;
    private static final long C = 63L;

    /** A chat on screen as its plate sees it: the pins in storage, the log and the plate over it. */
    private static final class Chat
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        final String key = MessagePins.directKey(PERSON_A);
        final Set<Long> log = new HashSet<>(Arrays.asList(A, B, C));
        final AirPinnedMessageBar.Plate plate = new AirPinnedMessageBar.Plate();
        List<Long> pins = Collections.emptyList();

        /** What the plate does after each load and change of the log, and after Pin and Unpin in the menu. */
        long look()
        {
            pins = MessagePins.resolve(prefs, key, log::contains);
            return plate.look(key, pins);
        }

        void pin(final long id)
        {
            MessagePins.pin(prefs, key, id);
            look();
        }

        void menuUnpin(final long id)
        {
            MessagePins.unpin(prefs, key, id);
            look();
        }

        /** A tap on the plate: the message it goes to. */
        long tap()
        {
            final long tapped = plate.tap(pins);
            look();
            return tapped;
        }

        void cross()
        {
            MessagePins.unpin(prefs, key, plate.cross(pins));
            look();
        }

        void delete(final long id)
        {
            log.remove(id);
            look();
        }

        List<Long> stored()
        {
            return MessagePins.pinnedIds(prefs, key);
        }

        /** The one pin an earlier version of the app reads. */
        Object slot()
        {
            return prefs.values.get(key);
        }

        /** "N of M" of the title; "one" for the title of one pin, "none" for no plate. */
        String title()
        {
            if (plate.shown() == MessagePins.NONE)
            {
                return "none";
            }
            return pins.size() == 1 ? "one" : plate.number(pins) + " of " + pins.size();
        }

        /** The chat opened with pins already made, from A to C. */
        static Chat opened(final long... made)
        {
            final Chat chat = new Chat();
            for (final long id : made)
            {
                MessagePins.pin(chat.prefs, chat.key, id);
            }
            chat.look();
            return chat;
        }
    }

    private static List<Long> ids(final long... ids)
    {
        final List<Long> list = new ArrayList<>();
        for (final long id : ids)
        {
            list.add(id);
        }
        return list;
    }

    // ---- the cases of the contract ----

    @Test
    public void case_1_a_first_pin_shows_on_the_plate_under_the_title_of_one()
    {
        final Chat chat = Chat.opened();
        assertEquals("none", chat.title());
        chat.pin(A);
        assertEquals(ids(A), chat.stored());
        assertEquals(A, chat.plate.shown());
        assertEquals("one", chat.title());
    }

    @Test
    public void case_2_a_new_pin_goes_after_the_others_and_the_plate_shows_it()
    {
        final Chat chat = Chat.opened(A);
        chat.pin(B);
        assertEquals(ids(A, B), chat.stored());
        assertEquals(B, chat.plate.shown());
        assertEquals("2 of 2", chat.title());
    }

    @Test
    public void case_3_a_tap_goes_to_the_message_and_the_plate_moves_on_to_the_pin_before_it_then_round()
    {
        final Chat chat = Chat.opened(A, B);
        assertEquals(B, chat.plate.shown());
        assertEquals(B, chat.tap());
        assertEquals(A, chat.plate.shown());
        assertEquals("1 of 2", chat.title());
        assertEquals(A, chat.tap());
        assertEquals(B, chat.plate.shown());
        assertEquals("2 of 2", chat.title());
        assertEquals(ids(A, B), chat.stored());
    }

    @Test
    public void case_4_the_cross_unpins_the_message_shown_and_the_plate_shows_the_one_before()
    {
        final Chat chat = Chat.opened(A, B, C);
        assertEquals(C, chat.plate.shown());
        chat.cross();
        assertEquals(ids(A, B), chat.stored());
        assertEquals(B, chat.plate.shown());
        assertEquals("2 of 2", chat.title());
    }

    @Test
    public void case_5_the_cross_on_the_earliest_shows_the_latest()
    {
        final Chat chat = Chat.opened(A, B, C);
        chat.tap();
        chat.tap();
        assertEquals(A, chat.plate.shown());
        chat.cross();
        assertEquals(ids(B, C), chat.stored());
        assertEquals(C, chat.plate.shown());
        assertEquals("2 of 2", chat.title());
    }

    @Test
    public void case_6_unpin_in_the_menu_of_another_message_keeps_the_pin_shown()
    {
        final Chat chat = Chat.opened(A, B, C);
        chat.tap();
        assertEquals(B, chat.plate.shown());
        chat.menuUnpin(C);
        assertEquals(ids(A, B), chat.stored());
        assertEquals(B, chat.plate.shown());
        assertEquals("2 of 2", chat.title());
    }

    @Test
    public void case_7_unpin_in_the_menu_of_the_message_shown_shows_the_latest()
    {
        final Chat chat = Chat.opened(A, B, C);
        chat.tap();
        chat.menuUnpin(B);
        assertEquals(ids(A, C), chat.stored());
        assertEquals(C, chat.plate.shown());
        assertEquals("2 of 2", chat.title());
    }

    @Test
    public void case_8_a_message_that_is_gone_takes_its_pin_and_the_count_follows()
    {
        final Chat chat = Chat.opened(A, B, C);
        // Deleted, here or by its author.
        chat.delete(C);
        assertEquals(ids(A, B), chat.stored());
        assertEquals(B, chat.plate.shown());
        assertEquals("2 of 2", chat.title());
        assertEquals(B, chat.slot());
    }

    @Test
    public void case_9_a_second_pin_of_the_same_message_changes_nothing()
    {
        final Chat chat = Chat.opened(A);
        final int commits = chat.prefs.commits;
        chat.pin(A);
        assertEquals(ids(A), chat.stored());
        assertEquals(commits, chat.prefs.commits);
    }

    @Test
    public void case_10_the_101st_pin_takes_the_place_of_the_one_made_earliest()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        final String chat = MessagePins.groupKey(STUDY);
        final List<Long> made = new ArrayList<>();
        for (long id = 1L; id <= MessagePins.MOST; id++)
        {
            MessagePins.pin(prefs, chat, id);
            made.add(id);
        }
        assertEquals(100, MessagePins.MOST);
        assertEquals(made, MessagePins.pinnedIds(prefs, chat));
        MessagePins.pin(prefs, chat, 500L);
        made.remove(0);
        made.add(500L);
        assertEquals(made, MessagePins.pinnedIds(prefs, chat));
        assertEquals(500L, prefs.values.get(chat));
    }

    @Test
    public void case_11_the_one_pin_of_an_earlier_version_is_the_list_after_an_update()
    {
        final Chat chat = new Chat();
        chat.prefs.values.put(chat.key, A);
        chat.look();
        assertEquals(ids(A), chat.stored());
        assertEquals(A, chat.plate.shown());
        chat.pin(B);
        assertEquals(ids(A, B), chat.stored());
    }

    @Test
    public void case_12_a_pin_an_earlier_version_made_after_a_downgrade_joins_the_list_as_the_latest()
    {
        final Chat chat = Chat.opened(A, B);
        // An earlier version pins C in place of its one pin.
        chat.prefs.values.put(chat.key, C);
        assertEquals(ids(A, B, C), chat.stored());
        assertEquals(C, chat.look());
        assertEquals(C, chat.slot());
        assertEquals("3 of 3", chat.title());
    }

    @Test
    public void case_13_the_slot_of_an_earlier_version_holds_the_latest_pin_after_every_change()
    {
        final Chat chat = Chat.opened(A);
        assertEquals(A, chat.slot());
        chat.pin(B);
        assertEquals(B, chat.slot());
        chat.pin(C);
        assertEquals(C, chat.slot());
        chat.menuUnpin(C);
        assertEquals(B, chat.slot());
        chat.menuUnpin(A);
        assertEquals(B, chat.slot());
        chat.pin(A);
        assertEquals(A, chat.slot());
        chat.delete(A);
        assertEquals(B, chat.slot());
    }

    @Test
    public void case_14_the_last_pin_unpinned_takes_the_plate_and_leaves_nothing_stored()
    {
        final Chat chat = Chat.opened(A);
        chat.cross();
        assertEquals("none", chat.title());
        assertEquals(ids(), chat.stored());
        assertNull(chat.slot());
        assertTrue(chat.prefs.values.isEmpty());
        final Chat other = Chat.opened(A, B);
        other.menuUnpin(A);
        other.menuUnpin(B);
        assertEquals(MessagePins.NONE, other.plate.shown());
        assertTrue(other.prefs.values.isEmpty());
    }

    // ---- storage ----

    @Test
    public void a_chat_that_opens_shows_its_latest_pin()
    {
        final Chat chat = Chat.opened(A, B, C);
        chat.tap();
        assertEquals(B, chat.plate.shown());
        // The chat again, on a new screen: a new plate.
        final AirPinnedMessageBar.Plate again = new AirPinnedMessageBar.Plate();
        assertEquals(C, again.look(chat.key, MessagePins.pinnedIds(chat.prefs, chat.key)));
        // The same plate, another chat: its latest.
        final String group = MessagePins.groupKey(STUDY);
        MessagePins.pin(chat.prefs, group, 7L);
        MessagePins.pin(chat.prefs, group, 8L);
        assertEquals(8L, chat.plate.look(group, MessagePins.pinnedIds(chat.prefs, group)));
    }

    @Test
    public void each_chat_keeps_its_own_pins_whatever_the_case_of_its_key()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        MessagePins.pin(prefs, MessagePins.directKey(PERSON_A), 41L);
        MessagePins.pin(prefs, MessagePins.groupKey(STUDY), 9L);

        assertEquals(41L, MessagePins.pinnedId(prefs, MessagePins.directKey(PERSON_A.toUpperCase())));
        assertEquals(9L, MessagePins.pinnedId(prefs, MessagePins.groupKey(STUDY.toLowerCase())));
        // A person and a group never share a key, even with the same characters.
        assertEquals(MessagePins.NONE, MessagePins.pinnedId(prefs, MessagePins.directKey(STUDY)));
        assertEquals(MessagePins.NONE, MessagePins.pinnedId(prefs, MessagePins.groupKey(PERSON_A)));

        MessagePins.unpin(prefs, MessagePins.groupKey(STUDY), 9L);
        assertEquals(41L, MessagePins.pinnedId(prefs, MessagePins.directKey(PERSON_A)));
        assertTrue(MessagePins.isPinned(prefs, MessagePins.directKey(PERSON_A), 41L));
        assertFalse(MessagePins.isPinned(prefs, MessagePins.groupKey(STUDY), 9L));
    }

    @Test
    public void the_pins_are_still_there_after_a_restart()
    {
        final MemoryPreferences disk = new MemoryPreferences();
        MessagePins.pin(disk, MessagePins.groupKey(STUDY), 1234L);
        MessagePins.pin(disk, MessagePins.groupKey(STUDY), 77L);

        // A new process reads what the last one stored; nothing is kept in memory.
        final MemoryPreferences reread = new MemoryPreferences();
        reread.values.putAll(disk.values);
        assertEquals(ids(1234L, 77L), MessagePins.pinnedIds(reread, MessagePins.groupKey(STUDY)));
        assertEquals(77L, MessagePins.pinnedId(reread, MessagePins.groupKey(STUDY)));
    }

    @Test
    public void nothing_pinned_asks_nothing_of_the_log()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        assertEquals(ids(), MessagePins.resolve(prefs, MessagePins.directKey(PERSON_A), id -> {
            throw new AssertionError("asked for " + id);
        }));
        assertEquals(0, prefs.commits);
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
        MessagePins.pin(prefs, MessagePins.directKey(PERSON_A), 0L);
        MessagePins.pin(prefs, MessagePins.directKey(PERSON_A), -1L);
        assertTrue(prefs.values.isEmpty());
        assertEquals(0, prefs.commits);
        assertFalse(MessagePins.isPinned(prefs, MessagePins.directKey(PERSON_A), MessagePins.NONE));
        // A damaged value reads as no pin: in the slot of one pin, or in the list.
        prefs.values.put(MessagePins.directKey(PERSON_A), -7L);
        assertEquals(MessagePins.NONE, MessagePins.pinnedId(prefs, MessagePins.directKey(PERSON_A)));
        prefs.values.put(MessagePins.directKey(PERSON_A), "41");
        assertEquals(MessagePins.NONE, MessagePins.pinnedId(prefs, MessagePins.directKey(PERSON_A)));
        prefs.values.remove(MessagePins.directKey(PERSON_A));
        prefs.values.put(MessagePins.listKey(MessagePins.directKey(PERSON_A)), "41,x,-3,41,,57");
        assertEquals(ids(41L, 57L), MessagePins.pinnedIds(prefs, MessagePins.directKey(PERSON_A)));
        // Unpinning what has no pin writes nothing.
        MessagePins.unpin(prefs, MessagePins.groupKey(STUDY), 9L);
        MessagePins.unpin(prefs, MessagePins.directKey(PERSON_A), 9L);
        assertEquals(0, prefs.commits);
    }

    /** PRF-02: a profile restored or imported over this one takes every pin along; the places stay for their store. */
    @Test
    public void a_profile_replaced_takes_every_pin_of_its_row_ids()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        MessagePins.pin(prefs, MessagePins.directKey(PERSON_A), A);
        MessagePins.pin(prefs, MessagePins.directKey(PERSON_A), B);
        MessagePins.pin(prefs, MessagePins.groupKey(STUDY), C);
        prefs.values.put(ChatResumeStore.placeKey(MessagePins.directKey(PERSON_A)), "41,1765500000000,12");
        MessagePins.everythingGone(prefs);
        assertTrue(MessagePins.pinnedIds(prefs, MessagePins.directKey(PERSON_A)).isEmpty());
        assertTrue(MessagePins.pinnedIds(prefs, MessagePins.groupKey(STUDY)).isEmpty());
        assertEquals(1, prefs.values.size());
        ChatResumeStore.everythingGone(prefs);
        assertTrue(prefs.values.isEmpty());
        // Nothing to take: nothing written.
        final int commits = prefs.commits;
        MessagePins.everythingGone(prefs);
        assertEquals(commits, prefs.commits);
    }
}
