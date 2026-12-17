package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, W1): the header of a conversation as the kit's: the call and the menu (a group: its live video
 * from 400dp up, and the menu); Search, and the video call of a person, are in the menu; a tap on the name opens the
 * dossier, with no chevron beside it. Nothing steps aside for a long name any more (the old AirHeaderFit).
 */
public class ChatHeaderKitTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void the_header_holds_no_search_and_no_chevron()
    {
        for (final String layout : new String[]{"activity_message_list.xml", "activity_group_message_list.xml"})
        {
            final String xml = ChatPinsTest.read(RES + "layout/" + layout);
            assertFalse(layout, xml.contains("@+id/ml_search_icon"));
            assertFalse(layout, xml.contains("@+id/air_chat_chevron") || xml.contains("@+id/air_group_chevron"));
        }
        assertFalse(new File(JAVA + "AirHeaderFit.java").exists());
        assertFalse(ChatPinsTest.read(JAVA + "AirChatPanel.java").contains("air_chat_chevron"));
    }

    @Test
    public void search_and_the_persons_video_call_are_in_the_menu()
    {
        final String chat = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "MessageListActivity.java"));
        assertTrue(chat.contains("searchItem.setVisible(true);"));
        assertTrue(chat.contains("videoItem.setVisible(!FavoritesChatHelper.isFavoritesChat(get_friend_pubkey()));"));
        assertTrue(chat.contains("ml_video_icon.setVisibility(View.GONE);"));
        assertFalse(chat.contains("ml_search_icon"));
        final String group = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "GroupMessageListActivity.java"));
        assertTrue(group.contains("GroupChatOverflow.prepare(menu,true,"));
        assertFalse(group.contains("ml_search_icon"));
        assertFalse(group.contains("headerFit"));
    }
}
