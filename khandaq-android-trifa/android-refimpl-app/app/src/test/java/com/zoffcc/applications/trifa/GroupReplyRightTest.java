package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Reply is offered only where we may write (docs/MESSAGE-MENU.md 2.2): in a group, not as an observer, whose field is
 * not there; a private message of the group, answered privately, not either, as toxcore refuses an observer's private
 * message. The quick reactions neither: a reaction is a custom packet, which toxcore refuses to an observer
 * (gc_send_custom_packet), and Android kept an observer's as one waiting to go that never went; those kept are taken
 * off (dropOwnUnsentGroupReactions), the members' stay. The desktop (GroupChatForm::canReactTo) offers none either.
 * Before, the menu and the Select bar offered Reply by the count of the selection alone, so an observer's Reply opened
 * a reply with no field to write it in. iOS (ChatGroupController.canReply) and the desktop
 * (GenericChatForm::canReplyTo, a read-only field) offer none. Our role comes from the stand-in of AirLiveOverride, as
 * the group screens read it; the database is in memory.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupReplyRightTest
{
    private static final String GROUP = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String AMINA = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855";

    private OrmaDatabase ormaBefore;
    private AirLiveOverride.Source sourceBefore;
    private final List<Long> selectedBefore = new ArrayList<>();
    private int role = AirGroupModel.ROLE_USER;

    @Before
    public void keepTheAppsState()
    {
        ormaBefore = TrifaToxService.orma;
        sourceBefore = AirLiveOverride.source;
        selectedBefore.addAll(MainActivity.selected_group_messages);
        AirLiveOverride.source = new AirLiveOverride.Source()
        {
            @Override
            public boolean ownsFriend(final String publicKey)
            {
                return false;
            }

            @Override
            public boolean ownsGroup(final String groupId)
            {
                return GROUP.equalsIgnoreCase(groupId);
            }

            @Override
            public boolean groupConnected(final String groupId)
            {
                return true;
            }

            @Override
            public int groupSelfRole(final String groupId)
            {
                return role;
            }

            @Override
            public String groupSelfPublicKey(final String groupId)
            {
                return null;
            }

            @Override
            public List<HelperGroup.GroupMemberDisplay> groupMembers(final String groupId)
            {
                return Collections.emptyList();
            }

            @Override
            public long[] groupCounts(final String groupId)
            {
                return new long[]{1, 0};
            }
        };
    }

    @After
    public void putItBack()
    {
        TrifaToxService.orma = ormaBefore;
        AirLiveOverride.source = sourceBefore;
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.addAll(selectedBefore);
    }

    /** Amina's message to the group, or to us privately, chosen. */
    private static GroupMessage chosen(final boolean privately)
    {
        final InMemoryOrma db = new InMemoryOrma();
        final GroupDB group = new GroupDB();
        group.group_identifier = GROUP;
        group.group_active = true;
        db.insertIntoGroupDB(group);
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.direction = 0;
        m.tox_group_peer_pubkey = AMINA;
        m.message_id_tox = "a1b2c3d4";
        m.text = "the time of the meeting";
        m.private_message = privately ? 1 : 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = System.currentTimeMillis() - 60_000L;
        m.id = db.insertIntoGroupMessage(m);
        TrifaToxService.orma = db;
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.add(m.id);
        return m;
    }

    @Test
    public void a_member_replies_and_an_observer_does_not()
    {
        chosen(false);
        role = AirGroupModel.ROLE_USER;
        assertEquals(AirGroupModel.ComposeRight.WRITE, AirGroupPanel.composeRight(GROUP));
        assertTrue(HelperReply.canReplyToCurrentSelection());
        role = AirGroupModel.ROLE_OBSERVER;
        assertEquals(AirGroupModel.ComposeRight.OBSERVER, AirGroupPanel.composeRight(GROUP));
        assertFalse(HelperReply.canReplyToCurrentSelection());
        assertFalse(HelperGroup.group_may_reply(GROUP, false));
        role = AirGroupModel.ROLE_FOUNDER;
        assertTrue(HelperReply.canReplyToCurrentSelection());
    }

    @Test
    public void a_private_message_is_answered_privately_but_never_by_an_observer()
    {
        chosen(true);
        role = AirGroupModel.ROLE_USER;
        assertTrue(HelperReply.canReplyToCurrentSelection());
        role = AirGroupModel.ROLE_OBSERVER;
        assertFalse(HelperReply.canReplyToCurrentSelection());
        assertFalse(HelperGroup.group_may_reply(GROUP, true));
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §6): a reply stands in the topic of what it quotes, and a topic takes
     * no text before its block is written (stage 3b, ForumTopicScreenWiringTest): a message of a topic gets no Reply,
     * in the menu, the Select bar or by a swipe, in its topic or in the feed, so that no reply meant for a topic goes to
     * General. A message of General gets one as before, and so does a private message, which stands in no topic.
     */
    @Test
    public void a_message_of_a_topic_gets_no_reply_before_a_topic_takes_text() throws Exception
    {
        final GroupMessage aminas = chosen(false);
        role = AirGroupModel.ROLE_USER;
        assertTrue(HelperReply.canReplyToCurrentSelection());
        TrifaToxService.orma.updateGroupMessage().idEq(aminas.id).forum_topic("a1b2c3d4e5f60718").execute();
        assertFalse(HelperReply.canReplyToCurrentSelection());
        // A place that is no topic's id is General (12.8).
        TrifaToxService.orma.updateGroupMessage().idEq(aminas.id).forum_topic(ForumTopicRules.GENERAL).execute();
        assertTrue(HelperReply.canReplyToCurrentSelection());
        final GroupMessage privately = chosen(true);
        TrifaToxService.orma.updateGroupMessage().idEq(privately.id).forum_topic(ForumTopicRules.NONE).execute();
        assertTrue(HelperReply.canReplyToCurrentSelection());
        // A swipe asks it too, before it answers privately or starts a reply.
        final String controller = read("ChatReplyPreviewController.java");
        final int start = controller.indexOf("static void startReplyToGroupMessage(");
        final int right = controller.indexOf(
                "if (!HelperGroup.group_may_reply(message.group_identifier, message.private_message != 0))", start);
        final int topic = controller.indexOf("if (!ForumTopicPlace.ofTopic(message.forum_topic).writes())", start);
        assertTrue(start > 0 && right > start && topic > right
                   && topic < controller.indexOf("answerPrivately(context, message);", start));
    }

    /** A text of ours in General that reached the group a minute ago, chosen alone, under Amina's. */
    private static GroupMessage ownTextChosen()
    {
        chosen(false);
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.direction = 1;
        m.message_id_tox = "e5f60718";
        m.text = "the time of the meeting, at four";
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = System.currentTimeMillis() - 60_000L;
        m.sync_confirmations = 1;
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.add(m.id);
        MainActivity.selected_group_messages_text_only.clear();
        MainActivity.selected_group_messages_text_only.add(m.id);
        return m;
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2): every edit of a text of a topic carries its block
     * again, which stage 3b writes. Until then a text of ours in a topic gets no Edit, in the menu or the Select bar,
     * from its topic or the feed, and no edit of it goes: the save asks the same way. A text of ours in General is
     * edited as before.
     */
    @Test
    public void a_text_of_ours_in_a_topic_gets_no_edit_before_a_topic_takes_text()
    {
        final List<Long> textsBefore = new ArrayList<>(MainActivity.selected_group_messages_text_only);
        try
        {
            final GroupMessage ours = ownTextChosen();
            final long now = System.currentTimeMillis();
            assertEquals(HelperMessageEdit.EditWay.PACKET, HelperMessageEdit.groupEditWayHere(ours, now));
            assertTrue(HelperMessageEdit.canEditCurrentSelection());
            TrifaToxService.orma.updateGroupMessage().idEq(ours.id).forum_topic("a1b2c3d4e5f60718").execute();
            ours.forum_topic = "a1b2c3d4e5f60718";
            assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.groupEditWayHere(ours, now));
            assertFalse(HelperMessageEdit.canEditCurrentSelection());
            assertTrue(HelperMessageEdit.editBlockReasonForCurrentSelection() != 0);
            assertEquals(HelperMessageEdit.SaveOutcome.NO_WAY,
                         HelperMessageEdit.saveGroupEdit(0L, ours, "the time of the meeting, at five"));
        }
        finally
        {
            MainActivity.selected_group_messages_text_only.clear();
            MainActivity.selected_group_messages_text_only.addAll(textsBefore);
        }
    }

    @Test
    public void a_role_toxcore_does_not_say_yet_leaves_reply_offered()
    {
        chosen(false);
        role = -1;
        assertEquals(AirGroupModel.ComposeRight.WRITE, AirGroupPanel.composeRight(GROUP));
        assertTrue(HelperReply.canReplyToCurrentSelection());
    }

    @Test
    public void an_observer_gets_no_quick_reactions_and_a_chip_changes_nothing() throws Exception
    {
        final GroupMessage aminas = chosen(false);
        role = AirGroupModel.ROLE_USER;
        assertTrue(HelperMessageReaction.canReactToCurrentSelection());
        assertTrue(HelperGroup.group_may_react(GROUP));
        role = AirGroupModel.ROLE_OBSERVER;
        assertFalse(HelperMessageReaction.canReactToCurrentSelection());
        assertFalse(HelperGroup.group_may_react(GROUP));
        HelperMessageReaction.toggleOwnGroupReaction(aminas, "\uD83D\uDC4D");
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        HelperMessageReaction.reaction_executor.execute(done::countDown);
        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS));
        final GroupMessage row = TrifaToxService.orma.selectFromGroupMessage().idEq(aminas.id).toList().get(0);
        assertTrue(row.reactions == null || row.reactions.isEmpty());
        assertFalse(row.reactions_pending);
        // A member whose founder lets only the moderators write still reacts: toxcore refuses an observer alone.
        role = AirGroupModel.ROLE_USER;
        assertTrue(HelperGroup.group_may_react(GROUP));
    }

    @Test
    public void an_observer_s_reactions_that_never_went_are_taken_off_and_the_members_stay()
    {
        final GroupMessage aminas = chosen(false);
        final String theirs = HelperMessageReaction.applyActor(null, AMINA, "\u2764\uFE0F", true);
        final String both = HelperMessageReaction.applyActor(theirs, HelperMessageReaction.OWN_MARKER, "\uD83D\uDC4D",
                                                             true);
        TrifaToxService.orma.updateGroupMessage().idEq(aminas.id).reactions(both).reactions_pending(true).execute();
        // A second message whose reaction of ours went: not touched.
        final GroupMessage went = new GroupMessage();
        went.group_identifier = GROUP;
        went.direction = 0;
        went.tox_group_peer_pubkey = AMINA;
        went.message_id_tox = "b1b2c3d4";
        went.text = "another";
        went.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        went.reactions = both;
        went.reactions_pending = false;
        went.id = TrifaToxService.orma.insertIntoGroupMessage(went);

        assertEquals(1, HelperMessageReaction.dropOwnUnsentGroupReactions(GROUP));
        final GroupMessage row = TrifaToxService.orma.selectFromGroupMessage().idEq(aminas.id).toList().get(0);
        assertFalse(row.reactions_pending);
        assertEquals(null, HelperMessageReaction.actorEmoji(row.reactions, HelperMessageReaction.OWN_MARKER));
        assertEquals("\u2764\uFE0F", HelperMessageReaction.actorEmoji(row.reactions, AMINA));
        final GroupMessage other = TrifaToxService.orma.selectFromGroupMessage().idEq(went.id).toList().get(0);
        assertEquals("\uD83D\uDC4D",
                     HelperMessageReaction.actorEmoji(other.reactions, HelperMessageReaction.OWN_MARKER));
        assertEquals(0, HelperMessageReaction.dropOwnUnsentGroupReactions(GROUP));
    }

    @Test
    public void an_observer_s_kept_reactions_go_when_made_one_and_when_the_group_connects() throws Exception
    {
        final String main = read("MainActivity.java");
        final int made = main.indexOf("if ((target_role == ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_OBSERVER.value)\n"
                                      + "                    && (target_peer_id == "
                                      + "tox_group_self_get_peer_id(group_number)))");
        final String drops = "HelperMessageReaction.dropOwnUnsentGroupReactionsLater(group_identifier);";
        assertTrue(made > 0 && main.indexOf(drops, made) > made);
        final String group = read("HelperGroup.java");
        final int connected = group.indexOf("static void on_group_connected(final long group_num)");
        final int drop = group.indexOf("if (tox_group_self_get_role(group_num) == AirGroupModel.ROLE_OBSERVER)\n"
                                       + "        {\n            "
                                       + "HelperMessageReaction.dropOwnUnsentGroupReactionsLater(group_identifier);",
                                       connected);
        assertTrue(connected > 0 && drop > connected);
    }

    private static String read(final String name) throws Exception
    {
        return new String(java.nio.file.Files.readAllBytes(new java.io.File(
                "src/main/java/com/zoffcc/applications/trifa/" + name).toPath()),
                          java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    public void a_swipe_starts_no_reply_where_we_may_not_write() throws Exception
    {
        final String controller = new String(java.nio.file.Files.readAllBytes(new java.io.File(
                "src/main/java/com/zoffcc/applications/trifa/ChatReplyPreviewController.java").toPath()),
                                             java.nio.charset.StandardCharsets.UTF_8);
        final int start = controller.indexOf("static void startReplyToGroupMessage(");
        final int guard = controller.indexOf(
                "if (!HelperGroup.group_may_reply(message.group_identifier, message.private_message != 0))", start);
        assertTrue(start > 0 && guard > start
                   && guard < controller.indexOf("answerPrivately(context, message);", start));
    }
}
