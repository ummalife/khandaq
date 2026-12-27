package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (23.12.2026): a private message of a group takes no reaction from the group. None goes for one from here
 * (HelperMessageReaction.groupRowAddressable), and a reaction (0x43) that names one, from another client or a build
 * before the rule, changes nothing and tells nobody: PersonA's on their private message to us and theirs on ours. Their
 * reaction to a text of the group is taken as before. As the edit and the delete for everyone of a private message
 * (GroupPrivateMessageEditTest, GroupPrivateMessageDeleteTest), through the receive path as it is, its database
 * included (InMemoryOrma), with the stand-in for toxcore of GroupPrivateMessageEditTest.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupPrivateMessageEditTest.Tox.class})
public class GroupPrivateMessageReactionTest
{
    private static final long GROUP = 43L;
    private static final long PERSON_A = 3L;
    private static final String PERSON_A_KEY = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855";
    private static final String THUMBS_UP = "\uD83D\uDC4D";
    /** When the texts were written, in seconds: an hour ago. */
    private static final long WRITTEN = System.currentTimeMillis() / 1000L - 3600L;

    private InMemoryOrma db;
    private String group;
    /** Our key in the group, as the stand-in for toxcore gives it. */
    private String ourKey;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x43);
        GroupPrivateMessageEditTest.Tox.reset(GROUP, chatId);
        GroupPrivateMessageEditTest.Tox.member(PERSON_A, PERSON_A_KEY);
        group = HelperGroup.tox_group_by_groupnum__wrapper(GROUP);
        assertNotNull(group);
        ourKey = MainActivity.tox_group_self_get_public_key(GROUP);
        assertNotNull(ourKey);
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        GroupPrivateMessageEditTest.Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void a_reaction_never_takes_a_private_message()
    {
        // PersonA's private message to us, which the end of their timer named with their id (AutoDeleteGroup), ours
        // to them with the id we gave it, and their text to the group.
        final GroupMessage hersToUs = stored(text(PERSON_A_KEY, 0, "0a1b0808", "Only between us", true));
        final GroupMessage oursToHer = stored(text(ourKey, 1, "0a1b0606", "Only for you", true));
        final GroupMessage open = stored(text(PERSON_A_KEY, 0, "0a1b0909", "To all of you", false));

        reactsFromPersonA("0a1b0808", PERSON_A_KEY);
        reactsFromPersonA("0a1b0606", ourKey);
        assertNull("her reaction took her private message", reread(hersToUs).reactions);
        assertNull("her reaction took our private message", reread(oursToHer).reactions);

        // Her reaction to her text of the group is taken as before.
        reactsFromPersonA("0a1b0909", PERSON_A_KEY);
        assertEquals(THUMBS_UP, HelperMessageReaction.actorEmoji(reread(open).reactions, PERSON_A_KEY));
        assertTrue(GroupPrivateMessageEditTest.Tox.sent().isEmpty());
    }

    // ---- rows and packets ----

    private GroupMessage text(final String author, final int direction, final String messageId, final String words,
                              final boolean privately)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = author;
        m.direction = direction;
        m.read = true;
        m.message_id_tox = messageId;
        m.private_message = privately ? 1 : 0;
        if (privately && direction == 1)
        {
            m.sent_privately_to_tox_group_peer_pubkey = PERSON_A_KEY;
        }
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

    /** PersonA's reaction to the text with that id and author, as a client builds it, through the packet callback. */
    private static void reactsFromPersonA(final String messageId, final String author)
    {
        final byte[] packet = HelperMessageReaction.buildGroupReactionPacket(HelperMessageReaction.ANCHOR_MSGV3_HASH,
                                                                             messageId, author, WRITTEN + 60L,
                                                                             THUMBS_UP, true);
        assertNotNull(packet);
        HelperMessageReaction.handleIncomingGroupReaction(GROUP, PERSON_A, packet, packet.length);
    }
}
