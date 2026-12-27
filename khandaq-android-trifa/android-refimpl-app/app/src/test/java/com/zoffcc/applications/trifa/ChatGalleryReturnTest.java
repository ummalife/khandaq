package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 6 item 7 and section 10): the conversation takes the gallery's result
 * only for its own chat and kind, brings the message up when its log holds it and says it is not on this device when
 * it does not; the dossier's Attachments opens the gallery, the one way there (the old filter of files only is gone
 * from it). The result comes before onResume, the conversation paused: the screen keeps the message for its log,
 * which takes it as it resumes, and a group's screen opens the gallery and reads its result for the group it keeps
 * while paused.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ChatGalleryReturnTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String PERSON_A = "0A1B2C3D4E5F0A1B2C3D4E5F0A1B2C3D4E5F0A1B2C3D4E5F0A1B2C3D4E5F0A1B";
    private static final String PERSON_B = "1F2E3D4C5B6A1F2E3D4C5B6A1F2E3D4C5B6A1F2E3D4C5B6A1F2E3D4C5B6A1F2E";
    private static final String GROUP = "c0ffee00c0ffee00c0ffee00c0ffee00c0ffee00c0ffee00c0ffee00c0ffee00";
    private static final String OTHER_GROUP = "d00dfeedd00dfeedd00dfeedd00dfeedd00dfeedd00dfeedd00dfeedd00dfeed";

    private static Intent result(final String key, final boolean group, final long id)
    {
        return new Intent().putExtra(ChatGalleryReturn.EXTRA_CHAT_KEY, key)
                           .putExtra(ChatGalleryReturn.EXTRA_GROUP, group)
                           .putExtra(ChatGalleryReturn.EXTRA_MESSAGE_ID, id);
    }

    /** A log holding the messages {@code held}, which says what it was asked to do. */
    private static final class Log implements ChatGalleryReturn.Log
    {
        final long[] held;
        final List<String> did = new ArrayList<>();

        Log(final long... held)
        {
            this.held = held;
        }

        @Override
        public int positionOf(final long id)
        {
            for (int i = 0; i < held.length; i++)
            {
                if (held[i] == id)
                {
                    return i;
                }
            }
            return -1;
        }

        @Override
        public void bringUp(final long id)
        {
            did.add("up " + id);
        }

        @Override
        public void notInChat()
        {
            did.add("not here");
        }
    }

    @Test
    public void the_result_of_its_own_chat_is_the_message_to_go_to()
    {
        assertEquals(42L, ChatGalleryReturn.messageFor(Activity.RESULT_OK, result(PERSON_A, false, 42L), PERSON_A, false));
        // A key as the chat keeps it, in either case.
        assertEquals(42L, ChatGalleryReturn.messageFor(Activity.RESULT_OK, result(PERSON_A.toLowerCase(), false, 42L),
                                                       PERSON_A, false));
        assertEquals(7L, ChatGalleryReturn.messageFor(Activity.RESULT_OK, result(GROUP, true, 7L), GROUP, true));
    }

    @Test
    public void a_result_of_another_chat_or_kind_is_none()
    {
        assertEquals(ChatGalleryReturn.NONE,
                     ChatGalleryReturn.messageFor(Activity.RESULT_OK, result(PERSON_B, false, 42L), PERSON_A, false));
        // The same key as a group is not the person's chat, nor the other way.
        assertEquals(ChatGalleryReturn.NONE,
                     ChatGalleryReturn.messageFor(Activity.RESULT_OK, result(PERSON_A, true, 42L), PERSON_A, false));
        assertEquals(ChatGalleryReturn.NONE,
                     ChatGalleryReturn.messageFor(Activity.RESULT_OK, result(GROUP, false, 7L), GROUP, true));
        final Intent noKind = new Intent().putExtra(ChatGalleryReturn.EXTRA_CHAT_KEY, PERSON_A)
                                          .putExtra(ChatGalleryReturn.EXTRA_MESSAGE_ID, 42L);
        assertEquals(ChatGalleryReturn.NONE, ChatGalleryReturn.messageFor(Activity.RESULT_OK, noKind, PERSON_A, false));
    }

    @Test
    public void back_without_a_result_or_without_a_message_is_none()
    {
        assertEquals(ChatGalleryReturn.NONE,
                     ChatGalleryReturn.messageFor(Activity.RESULT_CANCELED, result(PERSON_A, false, 42L), PERSON_A, false));
        assertEquals(ChatGalleryReturn.NONE, ChatGalleryReturn.messageFor(Activity.RESULT_OK, null, PERSON_A, false));
        assertEquals(ChatGalleryReturn.NONE,
                     ChatGalleryReturn.messageFor(Activity.RESULT_OK, result(PERSON_A, false, 42L), null, false));
        final Intent noMessage = new Intent().putExtra(ChatGalleryReturn.EXTRA_CHAT_KEY, PERSON_A)
                                             .putExtra(ChatGalleryReturn.EXTRA_GROUP, false);
        assertEquals(ChatGalleryReturn.NONE, ChatGalleryReturn.messageFor(Activity.RESULT_OK, noMessage, PERSON_A, false));
    }

    @Test
    public void a_message_the_log_holds_comes_up_and_one_it_does_not_hold_is_said_not_here()
    {
        final Log log = new Log(3L, 42L, 50L);
        ChatGalleryReturn.land(42L, log);
        ChatGalleryReturn.land(99L, log);
        ChatGalleryReturn.land(ChatGalleryReturn.NONE, log);
        assertEquals("[up 42, not here]", log.did.toString());
    }

    @Test
    public void without_a_chat_it_opens_nothing_and_attachments_has_one_way()
    {
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        ChatGalleryReturn.open(screen, null, false);
        ChatGalleryReturn.open(screen, "", true);
        assertNull(shadowOf(screen).getNextStartedActivity());

        final String panel = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirChatPanel.java"),
                                                                 "public void onDossierFiles()"));
        assertTrue(panel, panel.contains("ChatGalleryReturn.open(activity,activity.get_friend_pubkey(),false);"));
        assertFalse(panel, panel.contains("show_all_attachments"));
        assertFalse(ChatPinsTest.read(JAVA + "MessageListActivity.java").contains("show_all_attachments"));
        final String group = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "GroupMessageListActivity.java"));
        final String files = group.substring(group.indexOf("AirGroupDossierActivity.ACTION_FILES.equals(action)"));
        assertTrue("group", files.startsWith("AirGroupDossierActivity.ACTION_FILES.equals(action)){"
                                             + "ChatGalleryReturn.open(this,shown_group_id(),true);}"));
        assertFalse(ChatPinsTest.read(JAVA + "ChatGalleryReturn.java").contains("getActivityInfo"));
    }

    @Test
    public void it_opens_the_gallery_for_a_result_with_the_chat()
    {
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        ChatGalleryReturn.open(screen, GROUP, true);
        final ShadowActivity.IntentForResult opened = shadowOf(screen).getNextStartedActivityForResult();
        assertEquals(ChatGalleryReturn.REQUEST_CODE, opened.requestCode);
        assertEquals(ChatMediaGalleryActivity.class.getName(), opened.intent.getComponent().getClassName());
        assertEquals(GROUP, opened.intent.getStringExtra(ChatGalleryReturn.EXTRA_CHAT_KEY));
        assertTrue(opened.intent.getBooleanExtra(ChatGalleryReturn.EXTRA_GROUP, false));
    }

    /**
     * Each conversation takes the result of its own chat, the whole chat shown again, and keeps the message for its
     * log: the result comes before onResume, while the log's fragment is paused and MainActivity holds none (its
     * onPause), so a message handed to MainActivity's went nowhere. The log brings it up once its load is laid out.
     */
    @Test
    public void each_conversation_takes_the_result_for_its_own_chat_and_lands_after_the_load()
    {
        for (final String[] side : new String[][]{
                {"MessageListActivity.java", "MessageListFragment.java", "get_friend_pubkey(),false",
                        "MessageListFragment.show_only_files=false;", "MainActivity.message_list_fragment",
                        "ChatGalleryReturn.land(landing,gallery_log)"},
                {"GroupMessageListActivity.java", "GroupMessageListFragment.java", "shown_group_id(),true",
                        "GroupMessageListFragment.group_show_only_files=false;",
                        "MainActivity.group_message_list_fragment", "land_gallery(landing)"}})
        {
            final String activity = ChatPinsTest.bare(ChatPinsTest.read(JAVA + side[0]));
            assertTrue(side[0], activity.contains("if(requestCode==ChatGalleryReturn.REQUEST_CODE)"
                                                  + "{on_gallery_result(resultCode,data);return;}"));
            final String taken = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + side[0]),
                                                                     "private void on_gallery_result("));
            ChatPinsTest.assertInOrder(taken,
                                       "finallongid=ChatGalleryReturn.messageFor(resultCode,data," + side[2] + ");",
                                       "if(id==ChatGalleryReturn.NONE){return;}",
                                       side[3],
                                       "landing=id;");
            assertFalse(side[0], taken.contains(side[4]));
            assertFalse(side[0], taken.contains("land_gallery_message("));

            final String loaded = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + side[1]),
                                                                      "void on_log_loaded()"));
            assertTrue(side[1], loaded.contains("gallery_landing=ChatGalleryReturn.NONE;listingsView.post(()->"
                                                + side[5] + ");"));
            final String log = ChatPinsTest.bare(ChatPinsTest.read(JAVA + side[1]));
            assertTrue(side[1], log.contains("return(adapter==null)?-1:adapter.shown_position_of_id(id);"));
            assertTrue(side[1], log.contains("publicvoidbringUp(finallongid){bring_up_search_match(id);}"));
            assertTrue(side[1], log.contains("ReplyTargetJump.notInChat(getContext());"));
        }
    }

    /**
     * KHANDAQ (MED-29): the conversation of a person. The result comes before onResume, the log's fragment paused, and
     * MainActivity holds none then (MessageListFragment.onPause): the message was handed to none, and the log that
     * loaded on the return brought nothing up. The screen keeps it, and the log takes it as it resumes, before its
     * load, which brings it up.
     */
    @Test
    public void a_person_s_conversation_keeps_the_message_for_its_log_until_the_log_resumes()
    {
        final String taken = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "MessageListActivity.java"),
                                                                 "private void on_gallery_result("));
        ChatPinsTest.assertInOrder(taken, "if(id==ChatGalleryReturn.NONE){return;}",
                                   "MessageListFragment.show_only_files=false;", "landing=id;");
        assertFalse(taken, taken.contains("MainActivity.message_list_fragment"));
        final String resumed = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "MessageListFragment.java"),
                                                                   "public void onResume()"));
        ChatPinsTest.assertInOrder(resumed, "if(mla!=null){", "finallonglanding=mla.take_landing();",
                                   "if(landing!=ChatGalleryReturn.NONE){land_gallery_message(landing);}",
                                   "update_all_messages_async(true,false,true);");
    }

    /**
     * KHANDAQ (MED-29): a person's conversation paused under the gallery keeps the message of its own chat for its log,
     * taken once as the log resumes; another person's, a group's of the same key and none keep nothing.
     */
    @Test
    public void a_person_s_conversation_paused_keeps_the_message_of_its_chat_once()
    {
        final MessageListFragment shown = MainActivity.message_list_fragment;
        final boolean filesOnly = MessageListFragment.show_only_files;
        final MessageListActivity chat = Robolectric.buildActivity(MessageListActivity.class).get();
        try
        {
            chat.friend_pubkey = PERSON_A;
            MainActivity.message_list_fragment = null;
            MessageListFragment.show_only_files = false;
            chat.onActivityResult(ChatGalleryReturn.REQUEST_CODE, Activity.RESULT_OK, result(PERSON_A, false, 42L));
            assertEquals(42L, chat.take_landing());
            assertEquals(ChatGalleryReturn.NONE, chat.take_landing());
            chat.onActivityResult(ChatGalleryReturn.REQUEST_CODE, Activity.RESULT_OK, result(PERSON_B, false, 43L));
            chat.onActivityResult(ChatGalleryReturn.REQUEST_CODE, Activity.RESULT_OK, result(PERSON_A, true, 44L));
            chat.onActivityResult(ChatGalleryReturn.REQUEST_CODE, Activity.RESULT_CANCELED, null);
            assertEquals(ChatGalleryReturn.NONE, chat.take_landing());
        }
        finally
        {
            MainActivity.message_list_fragment = shown;
            MessageListFragment.show_only_files = filesOnly;
        }
    }

    /**
     * KHANDAQ (MED-29): the conversation of a group, paused under its dossier and then under the gallery, as onPause
     * leaves it: group_id says "-1", the group on screen is the one it keeps, and MainActivity holds no log. The
     * dossier's Files opened the gallery of "-1", which holds nothing, and the gallery's message of the group was read
     * for "-1" and lost. The gallery is the group's, and its message is kept for the log, which takes it once as it
     * resumes (GroupMessageListFragment.onResume); another group's, a person's and none keep nothing.
     */
    @Test
    public void a_group_s_conversation_paused_opens_its_own_gallery_and_keeps_the_message_for_its_log()
    {
        final String open = GroupMessageListActivity.group_id;
        final GroupMessageListFragment shown = MainActivity.group_message_list_fragment;
        final boolean filesOnly = GroupMessageListFragment.group_show_only_files;
        final GroupMessageListActivity chat = Robolectric.buildActivity(GroupMessageListActivity.class).get();
        try
        {
            chat.group_id_prev = GROUP;
            GroupMessageListActivity.group_id = "-1";
            MainActivity.group_message_list_fragment = null;
            GroupMessageListFragment.group_show_only_files = false;
            chat.onActivityResult(AirGroupDossierActivity.REQUEST_CODE, Activity.RESULT_OK,
                                  new Intent().putExtra(AirGroupDossierActivity.EXTRA_ACTION,
                                                        AirGroupDossierActivity.ACTION_FILES));
            final ShadowActivity.IntentForResult opened = shadowOf(chat).getNextStartedActivityForResult();
            assertEquals(ChatGalleryReturn.REQUEST_CODE, opened.requestCode);
            assertEquals(GROUP, opened.intent.getStringExtra(ChatGalleryReturn.EXTRA_CHAT_KEY));
            assertTrue(opened.intent.getBooleanExtra(ChatGalleryReturn.EXTRA_GROUP, false));

            chat.onActivityResult(ChatGalleryReturn.REQUEST_CODE, Activity.RESULT_OK, result(GROUP, true, 42L));
            assertEquals(42L, chat.take_landing());
            assertEquals(ChatGalleryReturn.NONE, chat.take_landing());
            chat.onActivityResult(ChatGalleryReturn.REQUEST_CODE, Activity.RESULT_OK, result(OTHER_GROUP, true, 43L));
            chat.onActivityResult(ChatGalleryReturn.REQUEST_CODE, Activity.RESULT_OK, result(GROUP, false, 44L));
            chat.onActivityResult(ChatGalleryReturn.REQUEST_CODE, Activity.RESULT_CANCELED, null);
            assertEquals(ChatGalleryReturn.NONE, chat.take_landing());
        }
        finally
        {
            GroupMessageListActivity.group_id = open;
            MainActivity.group_message_list_fragment = shown;
            GroupMessageListFragment.group_show_only_files = filesOnly;
            ReflectionHelpers.setStaticField(AppLockHelper.class, "suppress_next_lock", false);
        }
    }
}
