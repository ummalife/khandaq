package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static com.zoffcc.applications.trifa.HelperMessageDelete.GroupDeleteReach.FOR_EVERYONE;
import static com.zoffcc.applications.trifa.HelperMessageDelete.GroupDeleteReach.FOR_ME;
import static com.zoffcc.applications.trifa.HelperMessageDelete.GroupDeleteReach.HERE;
import static com.zoffcc.applications.trifa.PowerWiringTest.bare;
import static com.zoffcc.applications.trifa.PowerWiringTest.body;
import static com.zoffcc.applications.trifa.PowerWiringTest.code;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The Delete of a group asks as the chat with a person's does (docs/MESSAGE-MENU.md 2.2, main 14.12.2026): Delete for
 * everyone and Delete for me on messages that are all ours with their id; Delete for me alone when one of ours cannot
 * go for everyone (a private message of the group, a text not sent yet) or a member's is with ours; no question on a
 * member's message, deleted here as before. Before, Android asked nothing in a group and our messages went for
 * everyone; the desktop (Air::deleteReach) and iOS asked. Robolectric for the log of a tombstone kept.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupDeleteQuestionTest
{
    private static final String GROUP = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String US = "0F2652A3B4C5D6E7F8091A2B3C4D5E6F708192A3B4C5D6E7F8091A2B3C4D5E6F";
    private static final String AMINA = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855";
    private static final String TRANSFER = "9C1F0E2D3B4A59687766554433221100FFEEDDCCBBAA99887766554433221100";
    private static final String TEXT = "the time of the meeting";

    private GroupMessageTombstones.Store appStore;
    private final Map<String, String> rows = new HashMap<>();

    @Before
    public void useAStoreOfItsOwn()
    {
        appStore = HelperMessageDelete.GROUP_TOMBSTONES;
        HelperMessageDelete.GROUP_TOMBSTONES = new GroupMessageTombstones.Store(new GroupMessageTombstones.Rows()
        {
            @Override
            public boolean ready()
            {
                return true;
            }

            @Override
            public String get(final String key)
            {
                return rows.get(key);
            }

            @Override
            public void put(final String key, final String value)
            {
                rows.put(key, value);
            }

            @Override
            public void remove(final String key)
            {
                rows.remove(key);
            }
        });
    }

    @After
    public void putTheAppsStoreBack()
    {
        HelperMessageDelete.GROUP_TOMBSTONES = appStore;
    }

    /** A text of ours to the group, with the id toxcore gave it. */
    private static GroupMessage ours(final String messageId)
    {
        final GroupMessage m = new GroupMessage();
        m.direction = 1;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = US;
        m.message_id_tox = messageId;
        m.text = TEXT;
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        return m;
    }

    private static GroupMessage oursToAmina(final String messageId)
    {
        final GroupMessage m = ours(messageId);
        m.private_message = 1;
        m.sent_privately_to_tox_group_peer_pubkey = AMINA;
        return m;
    }

    private static GroupMessage aminas(final String messageId)
    {
        final GroupMessage m = ours(messageId);
        m.direction = 0;
        m.tox_group_peer_pubkey = AMINA;
        return m;
    }

    private static GroupMessage ourPhoto()
    {
        final GroupMessage m = ours("");
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.msg_id_hash = TRANSFER;
        return m;
    }

    private static int[] choices(final GroupMessage... chosen)
    {
        return HelperMessageDelete.groupDeleteChoices(HelperMessageDelete.groupDeleteReach(Arrays.asList(chosen)));
    }

    @Test
    public void our_message_of_the_group_asks_for_everyone_or_for_me()
    {
        final int[] both = {R.string.delete_for_everyone, R.string.delete_for_me};
        assertEquals(FOR_EVERYONE, HelperMessageDelete.groupDeleteReach(Collections.singletonList(ours("a1b2c3d4"))));
        assertArrayEquals(both, choices(ours("a1b2c3d4")));
        assertArrayEquals(both, choices(ourPhoto()));
        assertArrayEquals(both, choices(ours("a1b2c3d4"), ourPhoto()));
    }

    @Test
    public void a_members_message_asks_nothing()
    {
        assertEquals(HERE, HelperMessageDelete.groupDeleteReach(Collections.singletonList(aminas("a1b2c3d4"))));
        assertArrayEquals(new int[0], choices(aminas("a1b2c3d4")));
        final GroupMessage hersPrivately = aminas("a1b2c3d4");
        hersPrivately.private_message = 1;
        assertArrayEquals(new int[0], choices(hersPrivately));
        assertArrayEquals(new int[0], choices());
    }

    @Test
    public void our_private_message_asks_only_for_me()
    {
        final int[] me = {R.string.delete_for_me};
        assertEquals(FOR_ME, HelperMessageDelete.groupDeleteReach(Collections.singletonList(oursToAmina("a1b2c3d4"))));
        assertArrayEquals(me, choices(oursToAmina("a1b2c3d4")));
        assertArrayEquals(me, choices(oursToAmina(null)));
        // With a message of ours to the group, or a member's, as the contract has it: every one ours with its id.
        assertArrayEquals(me, choices(ours("a1b2c3d4"), oursToAmina("0e0f1011")));
        assertArrayEquals(me, choices(ours("a1b2c3d4"), aminas("0e0f1011")));
        // A text of ours not sent yet has no id the others know.
        assertArrayEquals(me, choices(ours(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX)));
    }

    @Test
    public void delete_for_me_keeps_ours_deleted_here_and_sends_nothing_again()
    {
        final GroupMessage text = ours("a1b2c3d4");
        HelperMessageDelete.rememberOwnGroupMessageDeletedHere(text);
        // A member's serve of it is not stored again,
        assertTrue(HelperMessageDelete.isDeletedGroupText(GROUP, US, "a1b2c3d4", TEXT));
        // and it is no delete of ours for everyone, to go again at a join.
        assertTrue(HelperMessageDelete.GROUP_TOMBSTONES.ownToResend(GROUP, System.currentTimeMillis()).isEmpty());

        // A private message leaves nothing, nor does a member's (rememberDeletedGroupMessage keeps that).
        rows.clear();
        HelperMessageDelete.rememberOwnGroupMessageDeletedHere(oursToAmina("0e0f1011"));
        HelperMessageDelete.rememberOwnGroupMessageDeletedHere(aminas("10111213"));
        assertTrue(rows.isEmpty());
    }

    @Test
    public void the_menus_delete_asks_the_groups_question_and_its_answer_reaches_the_delete()
    {
        // The menu of a message offers Delete (MESSAGE-MENU.md 2.1, item 13), which is the selection's Delete.
        final AirMessageMenu.Facts facts = new AirMessageMenu.Facts();
        facts.own = true;
        facts.group = true;
        facts.isText = true;
        facts.hasText = true;
        assertTrue(AirMessageMenu.items(facts).contains(AirMessageMenu.Item.DELETE));
        final String popup = bare(body(code("trifa/AirMessagePopup.java"),
                                       "private void act(final AirMessageMenu.Item item)"));
        assertTrue(popup.contains("caseDELETE:ToolbarActionMode.perform(activity,R.id.action_delete,end,end);break;"));

        final String toolbar = code("trifa/ToolbarActionMode.java");
        final String act = bare(body(toolbar, "private boolean act(final int itemId,"));
        assertTrue(act.contains("{showDeleteScopeFor1on1(end,cancelled);returntrue;}"
                                + "else{showDeleteScopeForGroup(end,cancelled);returntrue;}"));

        final String group = bare(body(toolbar, "private void showDeleteScopeForGroup("));
        assertTrue(group.contains("finalint[]choices=HelperMessageDelete.groupDeleteChoices("
                                  + "HelperMessageDelete.groupDeleteReach(chosen));"));
        // No question: deleted here alone.
        assertTrue(group.contains("if(choices.length==0){delete_selected_group_messages(context,true,"
                                  + "\"deletingMessages...\",false);end.run();return;}"));
        // X-8, as the person's question: each answer in danger, shown the design's way.
        assertTrue(group.contains("items[i]=AirUi.inDanger(context,context.getString(choices[i]));"));
        assertTrue(group.contains("delete_selected_group_messages(context,true,\"deletingMessages...\","
                                  + "choices[which]==R.string.delete_for_everyone);end.run();"));
        assertTrue(group.contains(".setOnCancelListener(d->cancelled.run()).create();"
                                  + "AirUi.showDialog(context,scope,true);"));
        assertFalse(group.contains(".show();"));

        // The answer reaches the task: for everyone the 0x42 of ours, for me a tombstone of this device alone.
        final String task = bare(body(code("trifa/MainActivity.java"),
                                      "static class delete_selected_group_messages_asynchtask"));
        assertTrue(task.contains("if(for_everyone){HelperMessageDelete.sendOwnGroupDelete(m_to_delete);}"
                                 + "else{HelperMessageDelete.rememberOwnGroupMessageDeletedHere(m_to_delete);}"));
        assertTrue(task.contains("this(c,progressDialog2,update_group_message_list,dialog_text,true);"));
        // The callers that asked nothing keep their delete for everyone (an empty caption, a group's files).
        assertTrue(bare(code("trifa/HelperConference.java")).contains(
                "delete_selected_group_messages(c,update_group_message_list,dialog_text,true);"));
    }
}
