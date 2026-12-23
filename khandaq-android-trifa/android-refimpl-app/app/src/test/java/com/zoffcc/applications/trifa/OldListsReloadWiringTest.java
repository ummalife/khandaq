package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48, PWR-02): the wiring of the reads of the old chat and contact lists for a change, read from the
 * sources with their comments left out, as the other wiring tests do: a shown list needs an activity.
 * OldListsHiddenTest and ListReloadWindowTest count the work itself.
 */
public class OldListsReloadWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_change_reads_only_a_shown_list_and_tells_air_when_none_is()
    {
        final String wrapper = ChatPinsTest.bare(ChatPinsTest.body(code("HelperFriend.java"),
                                                                    "static void add_all_friends_clear_wrapper("));
        final String shown = "finalbooleanread_chats=is_list_shown(chats);finalbooleanread_contacts=is_list_shown(contacts);";
        final String none = "if(!read_chats&&!read_contacts){AirRepository.requestRefresh();return;}";
        final String read = "if(read_chats){chats.add_all_friends_clear(delay);}"
                            + "if(read_contacts){contacts.add_all_friends_clear(delay);}";
        assertTrue(wrapper, wrapper.startsWith("{finalFriendListFragmentchats=MainActivity.friend_list_fragment;"
                                               + "finalFriendListFragmentcontacts=MainActivity.contacts_list_fragment;"));
        assertTrue(wrapper, wrapper.contains(shown));
        assertTrue(wrapper, wrapper.indexOf(none) > wrapper.indexOf(shown));
        assertTrue(wrapper, wrapper.indexOf(read) > wrapper.indexOf(none));
    }

    @Test
    public void a_list_reads_at_most_once_a_window_and_starts_no_thread_for_a_change()
    {
        final String list = code("FriendListFragment.java");
        final String clear = ChatPinsTest.bare(ChatPinsTest.body(list,
                                                                  "synchronized void add_all_friends_clear(final int delay)"));
        assertFalse(clear, clear.contains("Thread"));
        assertTrue(clear, clear.startsWith("{AirRepository.requestRefresh();"));
        assertTrue(clear, clear.endsWith("if(reload_window.ask()){add_all_friends_clear_real(delay);}}"));
        assertTrue(ChatPinsTest.bare(list).contains(
                "privatefinalListReloadWindowreload_window=newListReloadWindow(SystemClock::elapsedRealtime,"
                + "(run,delay_ms)->(main_handler_s!=null)&&main_handler_s.postDelayed(run,delay_ms),"
                + "()->add_all_friends_clear(0));"));
        // A list that comes to the front, and a read that is forced, read at the next change at once.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(list, "public void onResume()")).contains("reload_window.reset();"));
        assertEquals("{reload_window.reset();add_all_friends_clear_real(delay);}",
                     ChatPinsTest.bare(ChatPinsTest.body(list, "void add_all_friends_clear_force(final int delay)")));
    }

    @Test
    public void the_ways_of_a_message_reach_the_old_lists_only_through_the_wrapper()
    {
        for (final String name : new String[]{"HelperGeneric.java", "HelperGroup.java", "MainActivity.java"})
        {
            final String bare = ChatPinsTest.bare(code(name));
            assertFalse(name, bare.contains("friend_list_fragment.add_all_friends_clear("));
            assertFalse(name, bare.contains("contacts_list_fragment.add_all_friends_clear("));
            assertTrue(name, bare.contains("HelperFriend.add_all_friends_clear_wrapper(0);"));
        }
    }

    private static String code(final String name)
    {
        return ChatPinsTest.read(JAVA + name);
    }
}
