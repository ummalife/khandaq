package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.zoffcc.applications.trifa.PowerWiringTest.bare;
import static com.zoffcc.applications.trifa.PowerWiringTest.body;
import static com.zoffcc.applications.trifa.PowerWiringTest.code;
import static com.zoffcc.applications.trifa.PowerWiringTest.count;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A private message of a group is deleted on this device alone (docs/AUTO-DELETE.md section 6, rule 2;
 * docs/MESSAGE-MENU.md 2.2). Since our private messages under our own timer carry an id of ours (#1455), the delete of
 * a selection sent a delete for everyone (0x42) with that id to every member of the group, which named the private
 * message to them all. The desktop deletes a private entry only here (GroupChatForm::deleteFacts), iOS likewise. And a
 * 0x42 that names a private message (a build before the rule, another client) takes nothing here.
 */
public class GroupPrivateMessageDeleteTest
{
    private static final String GROUP = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String US = "0F2652A3B4C5D6E7F8091A2B3C4D5E6F708192A3B4C5D6E7F8091A2B3C4D5E6F";
    private static final String AMINA = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855";
    private static final String YUSUF = "7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71";
    private static final String TRANSFER = "9C1F0E2D3B4A59687766554433221100FFEEDDCCBBAA99887766554433221100";
    private static final long TS = 0x01020304L;
    private static final long NOW = 1_763_800_000_000L;

    /** A text of ours to the group, with the id toxcore gave it. */
    private static GroupMessage ours(final String messageId)
    {
        final GroupMessage m = new GroupMessage();
        m.direction = 1;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = US;
        m.message_id_tox = messageId;
        m.text = "the time of the meeting";
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        return m;
    }

    /** Our private message to Amina under our own timer, with the id we gave it (GroupMemberActions). */
    private static GroupMessage oursToAmina(final String messageId)
    {
        final GroupMessage m = ours(messageId);
        m.private_message = 1;
        m.sent_privately_to_tox_group_peer_pubkey = AMINA;
        return m;
    }

    /** Amina's text to the group, with the id toxcore gave it. */
    private static GroupMessage aminas(final String messageId)
    {
        final GroupMessage m = ours(messageId);
        m.direction = 0;
        m.tox_group_peer_pubkey = AMINA;
        return m;
    }

    /** Amina's private message to us, with the id her end of kind 3 gave it here (AutoDeleteGroup, rule 3a). */
    private static GroupMessage aminasToUs(final String messageId)
    {
        final GroupMessage m = aminas(messageId);
        m.private_message = 1;
        return m;
    }

    @Test
    public void a_delete_for_everyone_never_takes_a_private_message()
    {
        // Amina's delete of her own message of the group takes it, as before.
        assertTrue(HelperMessageDelete.takesGroupDelete(aminas("a1b2c3d4"), AMINA));
        assertTrue(HelperMessageDelete.takesGroupDelete(aminas("a1b2c3d4"), AMINA.toLowerCase(java.util.Locale.ROOT)));
        // Her private message to us is never deleted by a 0x42, even one from her own peer with its id.
        assertFalse(HelperMessageDelete.takesGroupDelete(aminasToUs("a1b2c3d4"), AMINA));
        // Nor, as before, from anybody but its author, a sender not resolved, ours, or none.
        assertFalse(HelperMessageDelete.takesGroupDelete(aminas("a1b2c3d4"), YUSUF));
        assertFalse(HelperMessageDelete.takesGroupDelete(aminas("a1b2c3d4"),
                                                         TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY));
        assertFalse(HelperMessageDelete.takesGroupDelete(ours("a1b2c3d4"), US));
        assertFalse(HelperMessageDelete.takesGroupDelete(null, AMINA));

        // The receive path asks it before it keeps a tombstone or deletes anything; a private row it found is not
        // a message missing here either (no tombstone of a message not here).
        final String incoming = bare(body(code("trifa/HelperMessageDelete.java"),
                                          "static void handleIncomingGroupDelete(final long group_number,"));
        final int gate = incoming.indexOf("if(!takesGroupDelete(gm,senderPubkey)){return;}");
        assertTrue(gate > 0);
        assertTrue(gate < incoming.indexOf("GROUP_TOMBSTONES.record(gm,GroupMessageTombstones.Origin.REMOTE,"));
        assertTrue(gate < incoming.indexOf("orma.deleteFromGroupMessage().idEq(gm.id).execute();"));
        assertTrue(incoming.indexOf("if(gm==null){GROUP_TOMBSTONES.recordUnseen(") < gate);
    }

    @Test
    public void our_private_message_has_no_delete_for_everyone()
    {
        assertNull(HelperMessageDelete.ownGroupDeletePacket(oursToAmina("a1b2c3d4"), TS));
        // Whatever it holds: an id of ours, or none (no timer).
        assertNull(HelperMessageDelete.ownGroupDeletePacket(oursToAmina(null), TS));
        assertNull(HelperMessageDelete.ownGroupDeletePacket(oursToAmina(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX), TS));
    }

    @Test
    public void our_messages_of_the_group_still_go_for_everyone()
    {
        // The same text to the group goes as before: the packet of its id.
        final byte[] text = HelperMessageDelete.ownGroupDeletePacket(ours("a1b2c3d4"), TS);
        assertArrayEquals(HelperMessageDelete.buildGroupDeletePacket("a1b2c3d4", TS), text);
        assertEquals(16, text.length);

        final GroupMessage photo = ours("");
        photo.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        photo.msg_id_hash = TRANSFER;
        final byte[] file = HelperMessageDelete.ownGroupDeletePacket(photo, TS);
        assertNotNull(file);
        assertArrayEquals(HelperMessageDelete.buildGroupDeleteFilePacket(TRANSFER, TS), file);

        // None, as before, for a member's, a text that has not gone yet and a file without its transfer id.
        final GroupMessage members = ours("a1b2c3d4");
        members.direction = 0;
        members.tox_group_peer_pubkey = AMINA;
        assertNull(HelperMessageDelete.ownGroupDeletePacket(members, TS));
        assertNull(HelperMessageDelete.ownGroupDeletePacket(ours(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX), TS));
        photo.msg_id_hash = null;
        assertNull(HelperMessageDelete.ownGroupDeletePacket(photo, TS));
        assertNull(HelperMessageDelete.ownGroupDeletePacket(null, TS));
    }

    @Test
    public void a_private_message_leaves_no_tombstone_and_nothing_to_send_again()
    {
        final Map<String, String> rows = new HashMap<>();
        final GroupMessageTombstones.Store store = new GroupMessageTombstones.Store(new GroupMessageTombstones.Rows()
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
        assertFalse(store.record(oursToAmina("a1b2c3d4"), GroupMessageTombstones.Origin.OWN, NOW));
        assertTrue(rows.isEmpty());
        assertTrue(store.ownToResend(GROUP, NOW).isEmpty());
        // Nor is a member's private message to us kept when it is deleted here.
        assertFalse(store.record(aminasToUs("a1b2c3d4"), GroupMessageTombstones.Origin.LOCAL, NOW));
        assertTrue(rows.isEmpty());
        // A text of ours to the group is kept, to go again to a member who joins without it.
        assertTrue(store.record(ours("0e0f1011"), GroupMessageTombstones.Origin.OWN, NOW));
        final List<GroupMessageTombstones.Entry> own = store.ownToResend(GROUP, NOW);
        assertEquals(1, own.size());
        assertEquals("0e0f1011", own.get(0).anchor);

        // The delete of a selection asks for the packet first: without one nothing is kept, sent or sent again.
        final String send = bare(body(code("trifa/HelperMessageDelete.java"),
                                      "static void sendOwnGroupDelete(final GroupMessage gm)"));
        assertTrue(send.startsWith("try{finalbyte[]pkt=ownGroupDeletePacket(gm,System.currentTimeMillis()/1000);"
                                   + "if(pkt==null){return;}"));
        // Nor is the packet built a second way past that question.
        assertFalse(send.contains("buildGroupDeletePacket("));
        assertFalse(send.contains("buildGroupDeleteFilePacket("));
        final String task = bare(body(code("trifa/MainActivity.java"),
                                      "static class delete_selected_group_messages_asynchtask"));
        assertTrue(task.contains("HelperMessageDelete.sendOwnGroupDelete(m_to_delete);"));
    }

    @Test
    public void the_delete_of_a_group_offers_no_delete_for_everyone()
    {
        // The menu of our private message offers Delete, as every message's (MESSAGE-MENU.md 2.1, item 13).
        final AirMessageMenu.Facts facts = new AirMessageMenu.Facts();
        facts.own = true;
        facts.group = true;
        facts.isText = true;
        facts.hasText = true;
        assertTrue(AirMessageMenu.items(facts).contains(AirMessageMenu.Item.DELETE));
        assertTrue(bare(body(code("trifa/AirMessagePopup.java"), "private void act(final AirMessageMenu.Item item)"))
                           .contains("caseDELETE:ToolbarActionMode.perform(activity,R.id.action_delete,end,end);break;"));

        // Its Delete asks nothing in a group: the delete of the selection takes it, whose packet for everyone
        // (ownGroupDeletePacket) a private message has none of. The question with Delete for everyone is the chat with
        // a person's alone; a group that came to ask it would have to leave it out for a private message.
        final String toolbar = code("trifa/ToolbarActionMode.java");
        final String act = bare(body(toolbar, "private boolean act(final int itemId,"));
        assertTrue(act.contains("if((selected_group_messages.isEmpty())&&(MainActivity.group_message_list_activity"
                                + "==null)){showDeleteScopeFor1on1(end,cancelled);returntrue;}"
                                + "else{delete_selected_group_messages(context,true,\"deletingMessages...\");}"));
        assertEquals(1, count(act, "showDeleteScopeFor1on1("));
        assertEquals(1, count(bare(toolbar), "R.string.delete_for_everyone"));
        final String scope = bare(body(toolbar, "private void showDeleteScopeFor1on1("));
        assertTrue(scope.contains("R.string.delete_for_everyone"));
        assertFalse(scope.contains("selected_group_messages"));
    }
}
