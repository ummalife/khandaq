package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): where the app asks the hidden members, the drafts and who sees whom online
 * while a read of them may fail. Hide and Show of the person, and the choice in Settings, are refused with the words of
 * a profile not ready; an offer that came or one we make waits for the hidden members, and so does the notification of
 * a text, live and from the history; a backup fails while any of them does not read; the chats' list is drawn again
 * once the drafts read.
 */
public class HiddenDraftsOnlineWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String bare(final String file)
    {
        try
        {
            return new String(Files.readAllBytes(Paths.get(JAVA + file)), StandardCharsets.UTF_8)
                    .replaceAll("\\s+", "");
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    /** The block that follows {@code signature}, braces and all. */
    private static String body(final String text, final String signature)
    {
        final int at = text.indexOf(signature);
        assertTrue(signature, at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if ((c == '}') && (--depth == 0))
            {
                return text.substring(at, i + 1);
            }
        }
        throw new AssertionError("no end of " + signature);
    }

    private static void assertInOrder(final String text, final String... parts)
    {
        int from = 0;
        for (final String part : parts)
        {
            final int at = text.indexOf(part, from);
            assertTrue(part, at >= 0);
            from = at + part.length();
        }
    }

    @Test
    public void hide_and_show_of_the_person_are_refused_while_the_hidden_members_do_not_read()
    {
        final String actions = bare("GroupMemberActions.java");
        final String set = body(actions, "staticbooleansetMemberHidden(");
        assertInOrder(set, "finalGroupHiddenMembers.Changedchanged=GroupHiddenMembers.setHiddenByThePerson(group_id,"
                           + "peer_pubkey,hidden);",
                      "if(changed==GroupHiddenMembers.Changed.NOT_READ){returnfalse;}",
                      "GroupHiddenMembers.afterChange(group_id,peer_pubkey,hidden);");
        assertFalse(set.contains("GroupHiddenMembers.setHidden("));
        assertInOrder(actions, "if(!setMemberHidden(group_id,peer_pubkey,hide)){toast(context,context.getString("
                               + "R.string.add_friend_failed_not_ready),null);break;}",
                      "R.string.air_group_member_hidden_format");

        final String list = bare("AirHiddenMembersActivity.java");
        assertTrue(list.contains("finalGroupHiddenMembers.Changedchanged=GroupHiddenMembers.setHiddenByThePerson("
                                 + "shown.entry.groupId,shown.entry.memberKey,false);if(changed==GroupHiddenMembers"
                                 + ".Changed.NOT_READ){toast(R.string.add_friend_failed_not_ready);}"));
        assertFalse(list.contains("GroupHiddenMembers.setHidden("));
    }

    @Test
    public void an_offer_waits_for_the_hidden_members_and_one_of_a_member_hidden_is_not_taken()
    {
        final String exchange = bare("GroupContactExchange.java");
        assertInOrder(body(exchange, "privatestaticvoidonOffer("), "AirBlockList.holdsUntilRead(",
                      "AirRequestStore.holdsUntilRead(",
                      "if(GroupHiddenMembers.holdsUntilRead(()->WORK.execute(()->onOffer(gid,member,packet)))){",
                      "if(GroupHiddenMembers.isHidden(gid,member)){", "return;}",
                      "finalLonglast=LAST_OFFER_FROM.get(from);");
        assertInOrder(body(exchange, "staticbooleanofferToContact("), "AirBlockList.holdsUntilRead(",
                      "if(GroupHiddenMembers.holdsUntilRead(()->offerToContactLater(groupId,memberKey,contactKey,"
                      + "invitedMsAgo+(System.currentTimeMillis()-now)))){",
                      "returnfalse;}", "finalbooleanhidden=GroupHiddenMembers.isHidden(gid,member);");
    }

    @Test
    public void the_notification_of_a_text_waits_for_the_hidden_members_live_and_from_the_history()
    {
        final String helper = bare("HelperGroup.java");
        assertTrue(body(helper, "staticvoidandroid_tox_callback_group_message_cb_method_wrapper(").contains(
                "GroupHiddenMembers.notifyUnlessHidden(group_id,peer_pubkey,()->{change_msg_notification("
                + "NOTIFICATION_EDIT_ACTION_ADD.value,ForumTopicPlace.chatIdOfRow(m),groupname,notificationText,"
                + "m.sent_timestamp,peer_pubkey,event);});"));
        assertTrue(body(helper, "staticbooleangroup_message_add_from_sync(").contains(
                "GroupHiddenMembers.notifyUnlessHidden(group_identifier,peer_pubkey,()->{change_msg_notification("
                + "NOTIFICATION_EDIT_ACTION_ADD.value,ForumTopicPlace.chatIdOfRow(m),groupname,m.text,"));
    }

    @Test
    public void a_backup_fails_while_the_hidden_members_the_drafts_or_who_sees_whom_do_not_read()
    {
        final String source = bare("AndroidBackupSource.java");
        for (final String read : new String[]{"ChatDraftHelper.load_friend_draft(", "ChatDraftHelper.load_group_draft(",
                                              "ChatDraftHelper.topic_drafts_of(", "GroupHiddenMembers.keysIn(",
                                              "OnlineAsks.told()"})
        {
            assertFalse(read, source.contains(read));
        }
        assertInOrder(source, "returnOnlineAsks.toldOrFail();",
                      "thrownewIllegalStateException(\"whoseesthepersononlinedidnotread\",e);");
        assertInOrder(source, "returnChatDraftHelper.load_friend_draft_or_fail(key);",
                      "thrownewIllegalStateException(\"thedraftsdidnotread\",e);");
        assertTrue(source.contains("ChatDraftHelper.load_group_draft_or_fail(gid)"));
        assertTrue(source.contains("ChatDraftHelper.topic_drafts_of_or_fail(gid)"));
        assertInOrder(source, "GroupHiddenMembers.keysInOrFail(gid)",
                      "thrownewIllegalStateException(\"thehiddenmembersdidnotread\",e);");
    }

    @Test
    public void the_choice_of_who_sees_the_person_online_reads_again_and_is_refused_while_it_does_not_read()
    {
        assertInOrder(body(bare("SettingsTabFragment.java"), "privateAirSettingRowonlineSeenByRow("),
                      "if(!OnlineAsks.readsNow()){HelperGeneric.display_toast_with_context(context,getString("
                      + "R.string.add_friend_failed_not_ready),false,0);return;}",
                      "AirOptionChoice.show(",
                      "if(!OnlineAsks.choose(OnlineSeenBy.values()[which])){HelperGeneric.display_toast_with_context("
                      + "context,getString(R.string.add_friend_failed_not_ready),false,0);return;}",
                      "row.setValue(choices[which]);");
    }

    @Test
    public void the_chats_list_is_drawn_again_once_the_drafts_read()
    {
        assertTrue(body(bare("ChatDraftHelper.java"), "privatestaticvoidafter_read(")
                           .contains("AirRepository.requestRefresh();"));
    }
}
