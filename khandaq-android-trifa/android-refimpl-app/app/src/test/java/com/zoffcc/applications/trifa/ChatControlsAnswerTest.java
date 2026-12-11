package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Element;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19A, APP-09): every control of a chat answers; nothing in a chat, its header, menus and rows promises
 * an action and does nothing. The group's overflow loses Members (a second member list in a hidden drawer) and Add
 * (an old picker): the group dossier has both. The hidden views of the old headers go with their listeners and the
 * repaint of a status icon nobody sees. Information of a group's row opens the group dossier, as a contact's opens
 * theirs. A removed contact's title is a heading, not a button. The old conference screen loses a microphone that
 * only said "long press", a call button whose handler does not exist and a "Userlist" header that did nothing. An
 * album's Forward goes to any chat since inbox #122 (MediaAlbumWiringTest). The screens need an activity, so the wiring is read from
 * the sources and the layouts; GroupChatOverflowTest presses every item of the group's overflow.
 */
public class ChatControlsAnswerTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void the_groups_overflow_has_no_members_and_no_add()
    {
        final String menu = PresenceInTitleTest.read(RES + "menu/menu_group_chat_header.xml");
        assertFalse(menu.contains("action_group_members"));
        assertFalse(menu.contains("action_group_add"));
        for (final String kept : new String[]{"action_group_search", "action_group_video", "action_group_filter_all",
                                              "action_group_filter_files", "action_group_filter_audio",
                                              "action_group_filter_voice"})
        {
            assertTrue(kept, menu.contains("@+id/" + kept));
        }
        final String activity = PresenceInTitleTest.read(JAVA + "GroupMessageListActivity.java");
        assertFalse(activity.contains("toggleMembersDrawer"));
        assertFalse(activity.contains("show_add_friend_group"));
    }

    @Test
    public void the_hidden_header_views_of_a_group_and_their_listeners_are_gone()
    {
        final Element root = PresenceInTitleTest.xml(RES + "layout/activity_group_message_list.xml")
                .getDocumentElement();
        for (final String id : new String[]{"ml_members_icon", "add_friend_conference", "ml_phone_icon", "ml_icon",
                                            "ml_status_icon", "ml_group_avatar"})
        {
            assertFalse(id, PresenceInTitleTest.hasId(root, id));
        }
        final String activity = PresenceInTitleTest.read(JAVA + "GroupMessageListActivity.java");
        for (final String gone : new String[]{"R.id.ml_members_icon", "R.id.ml_icon", "R.id.ml_status_icon",
                                              "R.id.ml_phone_icon", "R.id.ml_group_avatar",
                                              "set_group_connection_status_icon"})
        {
            assertFalse(gone, activity.contains(gone));
        }
        // Nobody else repaints it either.
        for (final String caller : new String[]{"TrifaToxService.java", "HelperGroup.java", "MainActivity.java"})
        {
            assertFalse(caller, PresenceInTitleTest.read(JAVA + caller).contains("set_group_connection_status_icon"));
        }
    }

    @Test
    public void the_old_member_drawer_of_a_group_is_no_longer_fed_and_cannot_be_opened()
    {
        final String activity = PresenceInTitleTest.read(JAVA + "GroupMessageListActivity.java");
        assertFalse(activity.contains("set_peer_names_and_avatars"));
        assertFalse(activity.contains("GROUP_MEMBER_READER"));
        assertFalse(activity.contains("group_message_drawer.addItem("));
        assertTrue(ChatPinsTest.bare(activity).contains(
                "group_message_drawer.getDrawerLayout().setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);"));
    }

    @Test
    public void information_of_a_groups_row_opens_the_group_dossier()
    {
        final String row = ChatPinsTest.bare(ChatPinsTest.body(PresenceInTitleTest.read(JAVA + "GroupListHolder.java"),
                                                               "private static void show_row_menu_now("));
        final String info = row.substring(row.indexOf("caseR.id.item_info:"), row.indexOf("caseR.id.item_leave:"));
        assertFalse(info, info.contains("GroupInfoActivity"));
        assertTrue(info, info.contains("putExtra(MessageListActivity.EXTRA_OPEN_DOSSIER,true);"));

        final String activity = ChatPinsTest.bare(PresenceInTitleTest.read(JAVA + "GroupMessageListActivity.java"));
        // At the start of the conversation, and when it is already open.
        assertTrue(count(activity, "open_dossier_if_asked(") >= 3);
    }

    @Test
    public void a_removed_contacts_title_is_not_offered_as_a_button()
    {
        final String panel = PresenceInTitleTest.read(JAVA + "AirChatPanel.java");
        final String start = ChatPinsTest.bare(ChatPinsTest.body(panel, "void start()"));
        assertFalse(start.contains("AirUi.markAsButton(profileTap);"));
        final String header = ChatPinsTest.bare(ChatPinsTest.body(panel, "private void bindHeader("));
        // A button while it opens the dossier; a heading with no button role, no click and no chevron otherwise.
        assertTrue(header.contains("if(opens){AirUi.markAsButton(profileTap);"));
        assertTrue(header.contains("ViewCompat.setAccessibilityDelegate(profileTap,null);"));
        assertTrue(header.contains("profileTap.setClickable(opens);"));
    }

    @Test
    public void the_old_conference_screen_has_no_dead_microphone_call_button_or_userlist()
    {
        final String layout = PresenceInTitleTest.read(RES + "layout/activity_conference_message_list.xml");
        assertFalse(layout.contains("ml_phone_icon"));
        assertFalse(layout.contains("start_call_to_friend"));
        final String text = PresenceInTitleTest.read(JAVA + "ConferenceMessageListActivity.java");
        assertFalse(text.contains("MessageListActivity_longpress_to_record_audiomsg"));
        assertFalse(text.contains("bindMicSendTextWatcher"));
        assertFalse(text.contains("ml_phone_icon"));
        assertFalse(text.contains("\"Userlist\""));
        assertFalse(text.contains("withAccountHeader("));
        final String audio = PresenceInTitleTest.read(JAVA + "ConferenceAudioActivity.java");
        assertFalse(audio.contains("R.string.ConferenceAudioActivity_10"));
        assertFalse(audio.contains("withAccountHeader("));
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }
}
