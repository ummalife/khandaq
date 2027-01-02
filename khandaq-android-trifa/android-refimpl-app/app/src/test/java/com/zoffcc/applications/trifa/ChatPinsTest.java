package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (wave 1, 30.11.2026): chats pinned to the top of the list (ChatPins). The chat pinned last stands first,
 * at most five, Khandaq Community never offers Pin, Saved Messages is pinned until the person unpins it, all of it
 * survives a restart, and a chat that is gone drops out. The parts that need a menu or the list are pinned in the
 * sources, as the other wiring tests do.
 */
public class ChatPinsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    private static final String PERSON_A = ChatFavoritesHelper.friendKey("A1B2C3D4");
    private static final String PERSON_C = ChatFavoritesHelper.friendKey("B1B2C3D4");
    private static final String STUDY = ChatFavoritesHelper.groupKey("5717D1");
    private static final String OLD_CONFERENCE = ChatFavoritesHelper.conferenceKey("C0FFEE");

    @Test
    public void the_chat_pinned_last_stands_first_and_unpin_takes_it_off()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        assertTrue(ChatPins.pinned(prefs).isEmpty());

        assertEquals(ChatPins.Toggle.PINNED, ChatPins.toggle(prefs, PERSON_A));
        assertEquals(ChatPins.Toggle.PINNED, ChatPins.toggle(prefs, STUDY));
        assertEquals(ChatPins.Toggle.PINNED, ChatPins.toggle(prefs, OLD_CONFERENCE));
        assertEquals(Arrays.asList(OLD_CONFERENCE, STUDY, PERSON_A), ChatPins.pinned(prefs));
        assertTrue(ChatPins.isPinned(prefs, STUDY));
        assertEquals(1, ChatPins.rank(ChatPins.pinned(prefs), OLD_CONFERENCE));
        assertEquals(3, ChatPins.rank(ChatPins.pinned(prefs), PERSON_A));
        assertEquals(AirModel.Entry.PIN_NONE, ChatPins.rank(ChatPins.pinned(prefs), PERSON_C));
        assertEquals(AirModel.Entry.PIN_NONE, ChatPins.rank(ChatPins.pinned(prefs), null));

        assertEquals(ChatPins.Toggle.UNPINNED, ChatPins.toggle(prefs, STUDY));
        assertEquals(Arrays.asList(OLD_CONFERENCE, PERSON_A), ChatPins.pinned(prefs));
        assertFalse(ChatPins.isPinned(prefs, STUDY));

        // Pinned again, it is the one pinned last.
        assertEquals(ChatPins.Toggle.PINNED, ChatPins.toggle(prefs, STUDY));
        assertEquals(Arrays.asList(STUDY, OLD_CONFERENCE, PERSON_A), ChatPins.pinned(prefs));

        assertEquals(ChatPins.Toggle.UNPINNED, ChatPins.toggle(prefs, STUDY));
        assertEquals(ChatPins.Toggle.UNPINNED, ChatPins.toggle(prefs, OLD_CONFERENCE));
        assertEquals(ChatPins.Toggle.UNPINNED, ChatPins.toggle(prefs, PERSON_A));
        assertTrue(ChatPins.pinned(prefs).isEmpty());
        assertFalse(prefs.values.containsKey(ChatPins.PINNED));
    }

    @Test
    public void five_chats_at_most_the_sixth_changes_nothing()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        for (int i = 1; i <= ChatPins.LIMIT; i++)
        {
            assertEquals(ChatPins.Toggle.PINNED, ChatPins.toggle(prefs, ChatFavoritesHelper.friendKey("F" + i)));
        }
        assertEquals(5, ChatPins.LIMIT);
        assertEquals(5, ChatPins.pinned(prefs).size());
        final int commits = prefs.commits;

        assertEquals(ChatPins.Toggle.LIMIT_REACHED, ChatPins.toggle(prefs, PERSON_C));
        assertEquals(5, ChatPins.pinned(prefs).size());
        assertFalse(ChatPins.isPinned(prefs, PERSON_C));
        assertEquals(commits, prefs.commits);

        // One unpinned, there is room again.
        assertEquals(ChatPins.Toggle.UNPINNED, ChatPins.toggle(prefs, ChatFavoritesHelper.friendKey("F3")));
        assertEquals(ChatPins.Toggle.PINNED, ChatPins.toggle(prefs, PERSON_C));
        assertEquals(PERSON_C, ChatPins.pinned(prefs).get(0));
        assertEquals(ChatPins.Toggle.LIMIT_REACHED, ChatPins.toggle(prefs, PERSON_A));
        // Unpin works however many are pinned.
        assertEquals(ChatPins.Toggle.UNPINNED, ChatPins.toggle(prefs, PERSON_C));
    }

    @Test
    public void khandaq_community_and_saved_messages_are_no_chats_the_person_pins()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        final String community = ChatFavoritesHelper.groupKey(KhandaqCommunity.CHAT_ID);
        assertFalse(ChatPins.offersPin(community));
        assertFalse(ChatPins.offersPin(ChatFavoritesHelper.groupKey(KhandaqCommunity.CHAT_ID.toUpperCase())));
        assertFalse(ChatPins.offersPin(null));
        assertFalse(ChatPins.offersPin(""));
        assertFalse(ChatPins.offersPin("saved"));
        assertTrue(ChatPins.offersPin(PERSON_A));
        assertTrue(ChatPins.offersPin(STUDY));
        assertTrue(ChatPins.offersPin(OLD_CONFERENCE));

        assertEquals(ChatPins.Toggle.REFUSED, ChatPins.toggle(prefs, community));
        assertEquals(ChatPins.Toggle.REFUSED, ChatPins.toggle(prefs, "saved"));
        assertTrue(ChatPins.pinned(prefs).isEmpty());
        assertEquals(0, prefs.commits);
    }

    @Test
    public void saved_messages_is_pinned_until_the_person_unpins_it()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        assertTrue(ChatPins.savedPinned(prefs));

        ChatPins.setSavedPinned(prefs, false);
        assertFalse(ChatPins.savedPinned(prefs));
        assertEquals(Boolean.TRUE, prefs.values.get(ChatPins.SAVED_UNPINNED));

        ChatPins.setSavedPinned(prefs, true);
        assertTrue(ChatPins.savedPinned(prefs));
        // Pinned is the absence of the flag: nothing is stored for the state everyone starts in.
        assertFalse(prefs.values.containsKey(ChatPins.SAVED_UNPINNED));
    }

    @Test
    public void the_pins_survive_a_restart()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        ChatPins.toggle(prefs, PERSON_A);
        ChatPins.toggle(prefs, STUDY);
        ChatPins.setSavedPinned(prefs, false);

        // A new process has nothing but what was stored.
        final MemoryPreferences restarted = new MemoryPreferences();
        restarted.values.putAll(prefs.values);
        assertEquals(Arrays.asList(STUDY, PERSON_A), ChatPins.pinned(restarted));
        assertFalse(ChatPins.savedPinned(restarted));
        assertEquals(STUDY + "\n" + PERSON_A, restarted.values.get(ChatPins.PINNED));
    }

    @Test
    public void a_chat_that_is_gone_drops_out_and_the_others_keep_their_order()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        ChatPins.toggle(prefs, PERSON_A);
        ChatPins.toggle(prefs, STUDY);
        ChatPins.toggle(prefs, PERSON_C);

        assertFalse(ChatPins.retain(prefs, new HashSet<>(Arrays.asList(PERSON_A, STUDY, PERSON_C, OLD_CONFERENCE))));
        assertTrue(ChatPins.retain(prefs, new HashSet<>(Arrays.asList(PERSON_A, PERSON_C))));
        assertEquals(Arrays.asList(PERSON_C, PERSON_A), ChatPins.pinned(prefs));

        // The room it left can be pinned again.
        assertTrue(ChatPins.retain(prefs, Collections.<String>emptySet()));
        assertTrue(ChatPins.pinned(prefs).isEmpty());
    }

    @Test
    public void a_damaged_store_reads_as_what_it_can()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        prefs.values.put(ChatPins.PINNED, "\n" + PERSON_A + "\n\n " + PERSON_A + " \n" + STUDY + "\n");
        assertEquals(Arrays.asList(PERSON_A, STUDY), ChatPins.pinned(prefs));
    }

    // ---- wiring ----

    @Test
    public void the_list_pins_its_rows_from_the_store_after_saved_messages_is_added()
    {
        final String repository = bare(read(JAVA + "AirRepository.java"));
        assertInOrder(repository, "entries.add(savedEntry(context));pinEntries(context,entries,sources,reads.whole());",
                      "AirRequestStore.forget(friendKeys);");
        final String pin = bare(body(read(JAVA + "AirRepository.java"), "static void pinEntries("));
        assertInOrder(pin, "ChatPins.retain(prefs,existing);", "finalList<String>pinned=ChatPins.pinned(prefs);",
                      "entries.set(i,entry.withPin(rank));");
        assertTrue(pin.contains("savedPinned?AirModel.Entry.PIN_SAVED:AirModel.Entry.PIN_NONE"));
    }

    @Test
    public void every_row_menu_offers_pin_by_its_key_and_saved_messages_has_a_menu_of_its_own()
    {
        for (String menu : new String[]{"menu_friendlist_item.xml", "menu_grouplist_item.xml",
                                        "menu_conferencelist_item.xml", "menu_saved_item.xml"})
        {
            assertTrue(menu, read(RES + "menu/" + menu).contains("android:id=\"@+id/item_toggle_pin\""));
        }
        assertTrue(bare(read(JAVA + "FriendListHolder.java")).contains(
                "ChatPins.toggleFromMenu(v,ChatFavoritesHelper.friendKey(f2.tox_public_key_string));"));
        assertTrue(bare(read(JAVA + "GroupListHolder.java")).contains(
                "ChatPins.bindMenuItem(menu.getMenu().findItem(R.id.item_toggle_pin),v.getContext(),"
                + "ChatFavoritesHelper.groupKey(f2.group_identifier));"));
        assertTrue(bare(read(JAVA + "GroupListHolder.java")).contains(
                "ChatPins.toggleFromMenu(v,ChatFavoritesHelper.groupKey(f2.group_identifier));"));
        assertTrue(bare(read(JAVA + "ConferenceListHolder.java")).contains(
                "ChatPins.toggleFromMenu(v,ChatFavoritesHelper.conferenceKey(f2.conference_identifier));"));
        final String fragment = bare(body(read(JAVA + "AirFragment.java"),
                                          "public boolean onMenu(final View anchor, final AirModel.Entry entry)"));
        assertTrue(fragment.contains("if(entry.kind==AirModel.EntryKind.SAVED){returnshowSavedMenu(anchor,entry);}"));
        assertTrue(bare(read(JAVA + "AirAdapter.java")).contains(
                "pin.setVisibility(next.pinMarkShows()?View.VISIBLE:View.GONE);"));
    }

    // ---- source helpers ----

    static String read(final String path)
    {
        for (String root : new String[]{"", "app/"})
        {
            final File f = new File(root + path);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                }
                catch (IOException e)
                {
                    throw new AssertionError(e);
                }
            }
        }
        throw new AssertionError(path + " not found from " + new File("").getAbsolutePath());
    }

    /** The source without comments and whitespace, so a test pins code, not its layout. */
    static String bare(final String source)
    {
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "").replaceAll("\\s+", "");
    }

    /** The body of the method that starts with {@code signature}, braces balanced. */
    static String body(final String source, final String signature)
    {
        final int at = source.indexOf(signature);
        assertTrue(signature + " not found", at >= 0);
        final int open = source.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < source.length(); i++)
        {
            final char c = source.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return source.substring(open, i + 1);
                }
            }
        }
        throw new AssertionError("unbalanced " + signature);
    }

    static void assertInOrder(final String text, final String... parts)
    {
        int from = 0;
        for (String part : parts)
        {
            final int at = text.indexOf(part, from);
            assertTrue("missing or out of order: " + part, at >= 0);
            from = at + part.length();
        }
    }
}
