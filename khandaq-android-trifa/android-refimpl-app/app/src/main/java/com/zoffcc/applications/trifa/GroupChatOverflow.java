package com.zoffcc.applications.trifa;

import android.view.Menu;
import android.view.MenuItem;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 19A, APP-09): the overflow menu of a group conversation, what it shows and what each item does. A
 * short menu where every item acts: the four filters of the log, Wallpaper (task 16, stage 3, part 2: the group's own),
 * and Mute notifications, which ChatMuteMenu adds with its own items. Since the redesign v2 (W4, the kit's header) the
 * live video is the header's icon at every width, and Search too where the kit's large phone has it
 * ({@link #searchInHeader}); elsewhere Search is an item of this menu.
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
        prepare(menu, searchOut, videoInHeader, true);
    }

    /**
     * {@link #prepare(Menu, boolean, boolean)}; {@code videoOffered} false for a group we left, from which nothing goes,
     * the live video neither (KHANDAQ, GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): not in the overflow, not in
     * the header ({@link #videoInHeader}).
     */
    static void prepare(final Menu menu, final boolean searchOut, final boolean videoInHeader, final boolean videoOffered)
    {
        show(menu, R.id.action_group_search, searchOut);
        show(menu, R.id.action_group_video, !videoInHeader && videoOffered);
    }

    /** The largest font scale at which Search stands in the header: the kit's header has it at 100% only, not at 130%. */
    static final float SEARCH_IN_HEADER_MAX_SCALE = 1.3f;

    /**
     * KHANDAQ (redesign v2, W4): Search as an icon of the header, as the kit's header has it on its large phone (412dp)
     * and not on its small one (360dp) nor at a larger text: {@code wide} from 380dp (R.bool.air_group_search_in_header)
     * and the font scale below 1.3. Elsewhere the name keeps the room and Search is in the menu.
     */
    static boolean searchInHeader(final boolean wide, final float fontScale)
    {
        return wide && fontScale < SEARCH_IN_HEADER_MAX_SCALE;
    }

    /**
     * KHANDAQ (GRP-19): the live video's icon in the header, never in a group we left. Redesign v2 (W4): at every width,
     * as the kit's header (it stood there from 400dp up).
     */
    static boolean videoInHeader(final boolean left)
    {
        return !left;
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
