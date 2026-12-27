package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 3.1): a private message of a group has no edit, sent or taken,
 * below the menu too. The edit of a group (0x41) goes to every member, so an edit of ours of a private message changes
 * nothing and sends nothing, whoever asks for it; and an edit that names a private message (from another client, or a
 * build before the rule) changes nothing, as a delete for everyone that names one (GroupPrivateMessageDeleteTest). The
 * rule of the menu and of Save is the vectors' (tools/message-time-edit).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupPrivateMessageEditTest.Tox.class})
public class GroupPrivateMessageEditTest
{
    private static final long GROUP = 23L;
    private static final long PERSON_A = 3L;
    private static final String SELF_KEY = "0F2652A3B4C5D6E7F8091A2B3C4D5E6F708192A3B4C5D6E7F8091A2B3C4D5E6F";
    private static final String PERSON_A_KEY = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855";
    /** When the texts were written, in seconds: an hour ago. */
    private static final long WRITTEN = System.currentTimeMillis() / 1000L - 3600L;

    private InMemoryOrma db;
    private String group;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x23);
        Tox.reset(GROUP, chatId);
        Tox.member(PERSON_A, PERSON_A_KEY);
        group = HelperGroup.tox_group_by_groupnum__wrapper(GROUP);
        assertNotNull(group);
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void an_edit_of_our_private_message_changes_nothing_and_sends_nothing()
    {
        // Our private message to PersonA under our own timer, with the id we gave it, and our text to the group.
        final GroupMessage secret = stored(ours("0a1b0606", "Only for you", true));
        final GroupMessage open = stored(ours("0a1b0707", "For everyone", false));

        assertFalse(HelperMessageEdit.sendOwnGroupEdit(GROUP, secret, "Only for you, changed"));
        final GroupMessage kept = reread(secret);
        assertEquals("Only for you", kept.text);
        assertFalse(kept.edited);
        assertFalse(kept.edit_pending);
        assertEquals("Only for you", secret.text);
        assertTrue("nothing went to the group, nor to Ample", Tox.sent().isEmpty());

        // Our text to the group is edited as before: the row changes and its edit goes to the group.
        assertTrue(HelperMessageEdit.sendOwnGroupEdit(GROUP, open, "For everyone, changed"));
        final GroupMessage changed = reread(open);
        assertEquals("For everyone, changed", changed.text);
        assertTrue(changed.edited);
        final List<byte[]> edits = Tox.edits();
        assertEquals(1, edits.size());
        final byte[] edit = edits.get(0);
        assertArrayEquals(new byte[]{0x0a, 0x1b, 0x07, 0x07}, Arrays.copyOfRange(edit, 8, 12));
        assertEquals("For everyone, changed", new String(edit, 16, edit.length - 16, StandardCharsets.UTF_8));
    }

    @Test
    public void an_edit_never_takes_a_private_message()
    {
        // PersonA's private message to us, which the end of their timer named with their id (AutoDeleteGroup), and
        // their text to the group.
        final GroupMessage secret = stored(personAs("0a1b0808", "Only between us", true));
        final GroupMessage open = stored(personAs("0a1b0909", "To all of you", false));

        editsFromPersonA("0a1b0808", "Only between us, changed");
        final GroupMessage kept = reread(secret);
        assertEquals("Only between us", kept.text);
        assertFalse(kept.edited);

        // Her text to the group takes her edit as before.
        editsFromPersonA("0a1b0909", "To all of you, changed");
        final GroupMessage changed = reread(open);
        assertEquals("To all of you, changed", changed.text);
        assertTrue(changed.edited);
    }

    // ---- rows and packets ----

    private GroupMessage ours(final String messageId, final String words, final boolean toPersonA)
    {
        final GroupMessage m = text(SELF_KEY, messageId, words, toPersonA);
        m.direction = 1;
        m.read = true;
        if (toPersonA)
        {
            m.sent_privately_to_tox_group_peer_pubkey = PERSON_A_KEY;
        }
        return m;
    }

    private GroupMessage personAs(final String messageId, final String words, final boolean toUs)
    {
        final GroupMessage m = text(PERSON_A_KEY, messageId, words, toUs);
        m.direction = 0;
        return m;
    }

    private GroupMessage text(final String author, final String messageId, final String words, final boolean privately)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = author;
        m.message_id_tox = messageId;
        m.private_message = privately ? 1 : 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = words;
        m.sent_timestamp = WRITTEN * 1000L;
        m.rcvd_timestamp = m.sent_timestamp;
        return m;
    }

    private GroupMessage stored(final GroupMessage m)
    {
        m.id = db.insertIntoGroupMessage(m);
        return m;
    }

    private GroupMessage reread(final GroupMessage m)
    {
        final List<GroupMessage> rows = db.selectFromGroupMessage().idEq(m.id).toList();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    /** An edit (0x41) from PersonA, as a client builds it, through the packet callback of the group. */
    private static void editsFromPersonA(final String messageId, final String words)
    {
        final byte[] packet = HelperMessageEdit.buildGroupEditPacket(messageId, WRITTEN + 60L, words);
        assertNotNull(packet);
        HelperMessageEdit.handleIncomingGroupEdit(GROUP, PERSON_A, packet, packet.length);
    }

    /** Stands in for toxcore: one group, you and PersonA in it, and what goes to the group and to a member. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        private static final long SELF = 0L;
        private static volatile long group = -1L;
        private static volatile byte[] chatId = new byte[32];
        private static final Map<Long, String> KEYS = new ConcurrentHashMap<>();
        private static final List<byte[]> SENT = new CopyOnWriteArrayList<>();

        static void reset(final long groupNumber, final byte[] id)
        {
            group = groupNumber;
            chatId = id.clone();
            KEYS.clear();
            SENT.clear();
        }

        static void member(final long peer, final String publicKey)
        {
            KEYS.put(peer, publicKey);
        }

        /** Every packet that went, to the group or to a member. */
        static List<byte[]> sent()
        {
            return new ArrayList<>(SENT);
        }

        /** The edits (0x41) among them. */
        static List<byte[]> edits()
        {
            final List<byte[]> out = new ArrayList<>();
            for (final byte[] p : SENT)
            {
                if (p.length >= 16 && p[6] == 0x01 && p[7] == HelperMessageEdit.NGC_PKT_MSG_EDIT)
                {
                    out.add(p);
                }
            }
            return out;
        }

        @Implementation
        protected static long tox_group_self_get_peer_id(final long group_number)
        {
            return group_number == group ? SELF : -1L;
        }

        @Implementation
        protected static String tox_group_self_get_public_key(final long group_number)
        {
            return group_number == group ? SELF_KEY : "-1";
        }

        @Implementation
        protected static int tox_group_get_chat_id(final long group_number, final ByteBuffer chat_id_buffer)
        {
            if (group_number != group)
            {
                return -1;
            }
            chat_id_buffer.put(chatId);
            chat_id_buffer.rewind();
            return 0;
        }

        @Implementation
        protected static long tox_group_by_chat_id(final ByteBuffer chat_id_buffer)
        {
            final byte[] id = new byte[32];
            chat_id_buffer.rewind();
            chat_id_buffer.get(id);
            chat_id_buffer.rewind();
            return Arrays.equals(id, chatId) ? group : -1L;
        }

        @Implementation
        protected static String tox_group_peer_get_public_key(final long group_number, final long peer_id)
        {
            if (group_number != group)
            {
                return null;
            }
            return peer_id == SELF ? SELF_KEY : KEYS.get(peer_id);
        }

        @Implementation
        protected static int tox_group_send_custom_packet(final long group_number, final int lossless,
                                                          final byte[] data, final int data_length)
        {
            if (group_number != group)
            {
                return -1;
            }
            SENT.add(Arrays.copyOf(data, data_length));
            return 1;
        }

        @Implementation
        protected static int tox_group_send_custom_private_packet(final long group_number, final long peer_id,
                                                                  final int lossless, final byte[] data,
                                                                  final int data_length)
        {
            if (group_number != group)
            {
                return -1;
            }
            SENT.add(Arrays.copyOf(data, data_length));
            return 1;
        }
    }
}
