package com.zoffcc.applications.trifa;

import android.view.Menu;
import android.view.MenuItem;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 19A, APP-09): the overflow menu of a group conversation, what it shows and what each item does. A
 * short menu where every item acts: the four filters of the log, Search and the live video when the header has no room
 * for their icons (AirHeaderFit, below 400dp), Wallpaper (task 16, stage 3, part 2: the group's own), and Mute
 * notifications, which ChatMuteMenu adds with its own items.
 * Members (a second member list in a hidden drawer) and Add (an old picker) are gone: the group dossier has both.
 * GroupMessageListActivity is the host; GroupChatOverflowTest presses every visible item.
 */
final class GroupChatOverflow
{
    /** What the items do in the conversation. */
    interface Host
    {
        void search();

        void toggleVideo();

        /** One of MessageListFragment.ATTACH_ALL, ATTACH_FILES, ATTACH_AUDIO, ATTACH_VOICE. */
        void filter(int kind);

        /** The screen of the group's own wallpaper. */
        void wallpaper();
    }

    private GroupChatOverflow()
    {
    }

    /** Search and the live video only while their icons are out of the header. */
    static void prepare(final Menu menu, final boolean searchOut, final boolean videoInHeader)
    {
        show(menu, R.id.action_group_search, searchOut);
        show(menu, R.id.action_group_video, !videoInHeader);
    }

    /** True when the item was one of this menu's and its action ran. */
    static boolean select(final int id, final Host host)
    {
        if (id == R.id.action_group_search)
        {
            host.search();
        }
        else if (id == R.id.action_group_video)
        {
            host.toggleVideo();
        }
        else if (id == R.id.action_group_filter_all)
        {
            host.filter(MessageListFragment.ATTACH_ALL);
        }
        else if (id == R.id.action_group_filter_files)
        {
            host.filter(MessageListFragment.ATTACH_FILES);
        }
        else if (id == R.id.action_group_filter_audio)
        {
            host.filter(MessageListFragment.ATTACH_AUDIO);
        }
        else if (id == R.id.action_group_filter_voice)
        {
            host.filter(MessageListFragment.ATTACH_VOICE);
        }
        else if (id == R.id.action_group_wallpaper)
        {
            host.wallpaper();
        }
        else
        {
            return false;
        }
        return true;
    }

    private static void show(final Menu menu, final int id, final boolean visible)
    {
        final MenuItem item = menu.findItem(id);
        if (item != null)
        {
            item.setVisible(visible);
        }
    }
}
