package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (task 48, PWR-02): while the old chat and contact lists are hidden, the rows of a group's history that a sync
 * brings, each a change of the chats, read neither list again (HelperFriend.add_all_friends_clear_wrapper) and tell
 * Air each time. A list never added to a screen is not shown, as a hidden one is not; OldListsReloadWiringTest reads
 * the way of a shown list.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OldListsHiddenTest
{
    /** An old list that counts what is asked of it. */
    public static final class CountingList extends FriendListFragment
    {
        int asked = 0;

        @Override
        synchronized void add_all_friends_clear(final int delay)
        {
            asked++;
        }
    }

    @Test
    public void the_sync_of_500_rows_with_the_old_lists_hidden_reads_neither_and_tells_air_each_time()
    {
        final FriendListFragment chatsBefore = MainActivity.friend_list_fragment;
        final FriendListFragment contactsBefore = MainActivity.contacts_list_fragment;
        final Runnable watcherBefore = AirRepository.chatWatcher;
        final CountingList chats = new CountingList();
        final CountingList contacts = new CountingList();
        final AtomicInteger told = new AtomicInteger();
        MainActivity.friend_list_fragment = chats;
        MainActivity.contacts_list_fragment = contacts;
        AirRepository.chatWatcher = told::incrementAndGet;
        try
        {
            for (int row = 0; row < 500; row++)
            {
                HelperFriend.add_all_friends_clear_wrapper(0);
            }
        }
        finally
        {
            MainActivity.friend_list_fragment = chatsBefore;
            MainActivity.contacts_list_fragment = contactsBefore;
            AirRepository.chatWatcher = watcherBefore;
        }
        assertEquals(0, chats.asked);
        assertEquals(0, contacts.asked);
        assertEquals(500, told.get());
    }
}
