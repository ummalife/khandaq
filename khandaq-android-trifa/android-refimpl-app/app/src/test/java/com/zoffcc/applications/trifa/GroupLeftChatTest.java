package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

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
 * Nothing goes from the chat of a group we left with its history (docs/GROUP-SETTINGS.md section 8, rule 2; GRP-19):
 * its menus offer no Reply, no Edit, no reaction and no Delete for everyone (MESSAGE-MENU.md 2.2), and a reaction chip,
 * a swipe to reply or a Save of an edit begun before does nothing. Before, all of them were offered: a reaction waited
 * to go (reactions_pending) and went at a join again, an edit packet and a delete for everyone were tried. The desktop
 * sends none of them. A group we are in offers them as before. Robolectric for the database's rows in memory.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupLeftChatTest
{
    private static final String GROUP = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String US = "0F2652A3B4C5D6E7F8091A2B3C4D5E6F708192A3B4C5D6E7F8091A2B3C4D5E6F";
    private static final String PERSON_A = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855";

    private OrmaDatabase ormaBefore;
    private final List<Long> selectedBefore = new ArrayList<>();
    private final List<Long> textOnlyBefore = new ArrayList<>();

    @Before
    public void keepTheAppsState()
    {
        ormaBefore = TrifaToxService.orma;
        selectedBefore.addAll(MainActivity.selected_group_messages);
        textOnlyBefore.addAll(MainActivity.selected_group_messages_text_only);
    }

    @After
    public void putItBack()
    {
        TrifaToxService.orma = ormaBefore;
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.addAll(selectedBefore);
        MainActivity.selected_group_messages_text_only.clear();
        MainActivity.selected_group_messages_text_only.addAll(textOnlyBefore);
    }

    /** A database in memory with the group, left or not, and one text: ours with its id, or PersonA's. */
    private static GroupMessage chat(final boolean left, final boolean ours)
    {
        final InMemoryOrma db = new InMemoryOrma();
        final GroupDB group = new GroupDB();
        group.group_identifier = GROUP;
        group.group_active = !left;
        group.group_we_left = left;
        db.insertIntoGroupDB(group);
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.direction = ours ? 1 : 0;
        m.tox_group_peer_pubkey = ours ? US : PERSON_A;
        m.message_id_tox = "a1b2c3d4";
        m.msg_id_hash = "";
        m.text = "the time of the meeting";
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = System.currentTimeMillis() - 60_000L;
        m.rcvd_timestamp = m.sent_timestamp;
        // Delivered: a member confirmed it.
        m.sync_confirmations = 1;
        m.id = db.insertIntoGroupMessage(m);
        TrifaToxService.orma = db;
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.add(m.id);
        MainActivity.selected_group_messages_text_only.clear();
        MainActivity.selected_group_messages_text_only.add(m.id);
        return m;
    }

    @Test
    public void a_group_we_are_in_takes_a_reply_an_edit_a_reaction_and_a_delete_for_everyone()
    {
        final GroupMessage ours = chat(false, true);
        assertTrue(HelperGroup.group_takes_our_messages(GROUP));
        assertTrue(HelperReply.canReplyToCurrentSelection());
        assertTrue(HelperMessageReaction.canReactToCurrentSelection());
        assertTrue(HelperMessageEdit.canEditCurrentSelection());
        assertEquals(HelperMessageEdit.EditWay.PACKET, HelperMessageEdit.groupEditWayHere(ours, System.currentTimeMillis()));
        assertEquals(HelperMessageDelete.GroupDeleteReach.FOR_EVERYONE,
                     HelperMessageDelete.groupDeleteReach(Collections.singletonList(ours)));
    }

    @Test
    public void nothing_goes_from_a_group_we_left()
    {
        final GroupMessage ours = chat(true, true);
        assertFalse(HelperGroup.group_takes_our_messages(GROUP));
        assertFalse(HelperGroup.group_takes_our_messages(null));
        assertFalse("Reply", HelperReply.canReplyToCurrentSelection());
        assertFalse("the quick reactions", HelperMessageReaction.canReactToCurrentSelection());
        assertFalse("Edit", HelperMessageEdit.canEditCurrentSelection());
        assertEquals(R.string.group_send_left_group, HelperMessageEdit.editBlockReasonForCurrentSelection());
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.groupEditWayHere(ours, System.currentTimeMillis()));
        // The rule of edits itself knows no group: the way it gives stays the same.
        assertEquals(HelperMessageEdit.EditWay.PACKET, HelperMessageEdit.groupEditWay(ours, System.currentTimeMillis()));
        // Our messages there are deleted for us alone.
        assertEquals(HelperMessageDelete.GroupDeleteReach.FOR_ME,
                     HelperMessageDelete.groupDeleteReach(Collections.singletonList(ours)));
        assertEquals(1, HelperMessageDelete.groupDeleteChoices(HelperMessageDelete.GroupDeleteReach.FOR_ME).length);
        // A Save of an edit begun before goes nowhere.
        assertEquals(HelperMessageEdit.SaveOutcome.NO_WAY, HelperMessageEdit.saveGroupEdit(-1L, ours, "new words"));
    }

    @Test
    public void a_text_that_never_left_is_not_changed_in_place_in_a_group_we_left()
    {
        final GroupMessage waiting = chat(true, true);
        waiting.message_id_tox = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
        TrifaToxService.orma.updateGroupMessage().idEq(waiting.id).message_id_tox(waiting.message_id_tox).execute();
        // The rule alone would change it where it waits; in a group we left it never goes, so it stays as it was.
        assertEquals(HelperMessageEdit.EditWay.IN_PLACE, HelperMessageEdit.groupEditWay(waiting, System.currentTimeMillis()));
        assertEquals(HelperMessageEdit.SaveOutcome.NO_WAY, HelperMessageEdit.saveGroupEdit(-1L, waiting, "new words"));
        assertEquals("the time of the meeting",
                     TrifaToxService.orma.selectFromGroupMessage().idEq(waiting.id).toList().get(0).text);
    }

    @Test
    public void a_member_s_message_in_a_group_we_left_takes_no_reaction_either()
    {
        chat(true, false);
        assertFalse(HelperReply.canReplyToCurrentSelection());
        assertFalse(HelperMessageReaction.canReactToCurrentSelection());
        chat(false, false);
        assertTrue(HelperReply.canReplyToCurrentSelection());
        assertTrue(HelperMessageReaction.canReactToCurrentSelection());
    }

    @Test
    public void a_chip_under_a_message_of_a_group_we_left_changes_nothing() throws Exception
    {
        final GroupMessage theirs = chat(true, false);
        HelperMessageReaction.toggleOwnGroupReaction(theirs, "👍");
        // The reaction runs on an executor; a change would be there by the time a task queued after it ran.
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        HelperMessageReaction.reaction_executor.execute(done::countDown);
        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS));
        final GroupMessage row = TrifaToxService.orma.selectFromGroupMessage().idEq(theirs.id).toList().get(0);
        assertTrue(row.reactions == null || row.reactions.isEmpty());
        assertFalse(row.reactions_pending);
    }
}
