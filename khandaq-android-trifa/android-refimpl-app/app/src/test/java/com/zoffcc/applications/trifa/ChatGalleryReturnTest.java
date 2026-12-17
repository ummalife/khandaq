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
 * from it).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ChatGalleryReturnTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String AMINA = "0A1B2C3D4E5F0A1B2C3D4E5F0A1B2C3D4E5F0A1B2C3D4E5F0A1B2C3D4E5F0A1B";
    private static final String OMAR = "1F2E3D4C5B6A1F2E3D4C5B6A1F2E3D4C5B6A1F2E3D4C5B6A1F2E3D4C5B6A1F2E";
    private static final String GROUP = "c0ffee00c0ffee00c0ffee00c0ffee00c0ffee00c0ffee00c0ffee00c0ffee00";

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
        assertEquals(42L, ChatGalleryReturn.messageFor(Activity.RESULT_OK, result(AMINA, false, 42L), AMINA, false));
        // A key as the chat keeps it, in either case.
        assertEquals(42L, ChatGalleryReturn.messageFor(Activity.RESULT_OK, result(AMINA.toLowerCase(), false, 42L),
                                                       AMINA, false));
        assertEquals(7L, ChatGalleryReturn.messageFor(Activity.RESULT_OK, result(GROUP, true, 7L), GROUP, true));
    }

    @Test
    public void a_result_of_another_chat_or_kind_is_none()
    {
        assertEquals(ChatGalleryReturn.NONE,
                     ChatGalleryReturn.messageFor(Activity.RESULT_OK, result(OMAR, false, 42L), AMINA, false));
        // The same key as a group is not the person's chat, nor the other way.
        assertEquals(ChatGalleryReturn.NONE,
                     ChatGalleryReturn.messageFor(Activity.RESULT_OK, result(AMINA, true, 42L), AMINA, false));
        assertEquals(ChatGalleryReturn.NONE,
                     ChatGalleryReturn.messageFor(Activity.RESULT_OK, result(GROUP, false, 7L), GROUP, true));
        final Intent noKind = new Intent().putExtra(ChatGalleryReturn.EXTRA_CHAT_KEY, AMINA)
                                          .putExtra(ChatGalleryReturn.EXTRA_MESSAGE_ID, 42L);
        assertEquals(ChatGalleryReturn.NONE, ChatGalleryReturn.messageFor(Activity.RESULT_OK, noKind, AMINA, false));
    }

    @Test
    public void back_without_a_result_or_without_a_message_is_none()
    {
        assertEquals(ChatGalleryReturn.NONE,
                     ChatGalleryReturn.messageFor(Activity.RESULT_CANCELED, result(AMINA, false, 42L), AMINA, false));
        assertEquals(ChatGalleryReturn.NONE, ChatGalleryReturn.messageFor(Activity.RESULT_OK, null, AMINA, false));
        assertEquals(ChatGalleryReturn.NONE,
                     ChatGalleryReturn.messageFor(Activity.RESULT_OK, result(AMINA, false, 42L), null, false));
        final Intent noMessage = new Intent().putExtra(ChatGalleryReturn.EXTRA_CHAT_KEY, AMINA)
                                             .putExtra(ChatGalleryReturn.EXTRA_GROUP, false);
        assertEquals(ChatGalleryReturn.NONE, ChatGalleryReturn.messageFor(Activity.RESULT_OK, noMessage, AMINA, false));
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
                                             + "ChatGalleryReturn.open(this,group_id,true);}"));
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

    @Test
    public void each_conversation_takes_the_result_for_its_own_chat_and_lands_after_the_load()
    {
        for (final String[] side : new String[][]{
                {"MessageListActivity.java", "MessageListFragment.java", "get_friend_pubkey(),false",
                        "MessageListFragment.show_only_files=false;", "MainActivity.message_list_fragment;"},
                {"GroupMessageListActivity.java", "GroupMessageListFragment.java", "group_id,true",
                        "GroupMessageListFragment.group_show_only_files=false;",
                        "MainActivity.group_message_list_fragment;"}})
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
                                       side[4],
                                       "log.land_gallery_message(id);");

            final String loaded = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + side[1]),
                                                                      "void on_log_loaded()"));
            assertTrue(side[1], loaded.contains("gallery_landing=ChatGalleryReturn.NONE;listingsView.post(()->"
                                                + "ChatGalleryReturn.land(landing,gallery_log));"));
            final String log = ChatPinsTest.bare(ChatPinsTest.read(JAVA + side[1]));
            assertTrue(side[1], log.contains("return(adapter==null)?-1:adapter.shown_position_of_id(id);"));
            assertTrue(side[1], log.contains("publicvoidbringUp(finallongid){bring_up_search_match(id);}"));
            assertTrue(side[1], log.contains("ReplyTargetJump.notInChat(getContext());"));
        }
    }
}
