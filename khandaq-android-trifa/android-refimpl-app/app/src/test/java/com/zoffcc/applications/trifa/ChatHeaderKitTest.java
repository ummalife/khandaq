package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, W1): the header of a conversation as the kit's: a person's has the call and the menu, its
 * Search and video call in the menu; a group's (W4) has the live video and the menu at every width and Search from
 * 380dp at a font scale below 1.3, as the kit's large phone and not its small one. A tap on
 * the name opens the dossier, with no chevron beside it. Nothing steps aside for a long name any more (the old
 * AirHeaderFit).
 */
public class ChatHeaderKitTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void the_header_holds_no_chevron_and_search_only_in_a_group()
    {
        for (final String layout : new String[]{"activity_message_list.xml", "activity_group_message_list.xml"})
        {
            final String xml = ChatPinsTest.read(RES + "layout/" + layout);
            assertFalse(layout, xml.contains("@+id/air_chat_chevron") || xml.contains("@+id/air_group_chevron"));
        }
        assertFalse(ChatPinsTest.read(RES + "layout/activity_message_list.xml").contains("@+id/ml_search_icon"));
        // A group's: Search, then the live video, then the menu (W4).
        final String group = ChatPinsTest.read(RES + "layout/activity_group_message_list.xml");
        assertTrue(group.indexOf("@+id/ml_search_icon") > 0);
        assertTrue(group.indexOf("@+id/ml_search_icon") < group.indexOf("@+id/ml_video_icon"));
        assertTrue(group.contains("android:src=\"@drawable/kq_ic_search\""));
        assertTrue(group.contains("android:contentDescription=\"@string/chat_action_search\""));
        assertTrue(group.contains("style=\"@style/Widget.KQ.Air.IconButton\"\n                android:layout_gravity="
                                  + "\"center_vertical\"\n                android:contentDescription=\"@string/chat_action_search"
                                  + "\"\n                android:src=\"@drawable/kq_ic_search\"\n                "
                                  + "android:visibility=\"gone\""));
        assertTrue(ChatPinsTest.read(RES + "values/air_bools.xml")
                               .contains("<bool name=\"air_group_search_in_header\">false</bool>"));
        assertTrue(ChatPinsTest.read(RES + "values-w380dp/air_bools.xml")
                               .contains("<bool name=\"air_group_search_in_header\">true</bool>"));
        assertFalse(new File(RES + "values-w400dp/air_bools.xml").exists());
        assertFalse(new File(JAVA + "AirHeaderFit.java").exists());
        assertFalse(ChatPinsTest.read(JAVA + "AirChatPanel.java").contains("air_chat_chevron"));
    }

    @Test
    public void a_persons_search_and_video_call_are_in_the_menu_a_groups_in_the_header()
    {
        final String chat = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "MessageListActivity.java"));
        assertTrue(chat.contains("searchItem.setVisible(true);"));
        assertTrue(chat.contains("videoItem.setVisible(!FavoritesChatHelper.isFavoritesChat(get_friend_pubkey()));"));
        assertTrue(chat.contains("ml_video_icon.setVisibility(View.GONE);"));
        assertFalse(chat.contains("ml_search_icon"));
        final String group = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "GroupMessageListActivity.java"));
        assertTrue(group.contains("GroupChatOverflow.prepare(menu,!searchInHeader(),true,"
                                  + "!HelperGroup.is_group_we_left(group_id));"));
        assertTrue(group.contains("returnGroupChatOverflow.searchInHeader(getResources().getBoolean("
                                  + "R.bool.air_group_search_in_header),getResources().getConfiguration().fontScale);"));
        assertTrue(group.contains("ml_search_icon.setVisibility(searchInHeader()?View.VISIBLE:View.GONE);"));
        assertTrue(group.contains("ml_search_icon.setOnClickListener(v->enterGroupSearchMode());"));
        // The search field takes the row while it is open, and gives it back.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "GroupMessageListActivity.java"),
                                                       "private void enterGroupSearchMode()"))
                           .contains("ml_search_icon.setVisibility(View.GONE);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "GroupMessageListActivity.java"),
                                                       "private void exitGroupSearchMode()"))
                           .contains("applyGroupSearchIcon();"));
        // A turn of the phone keeps the screen and may change its width.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "GroupMessageListActivity.java"),
                                                       "public void onConfigurationChanged("))
                           .contains("applyGroupSearchIcon();}invalidateOptionsMenu();"));
        assertFalse(group.contains("headerFit"));
        assertFalse(group.contains("air_chat_video_in_header"));
    }
}
