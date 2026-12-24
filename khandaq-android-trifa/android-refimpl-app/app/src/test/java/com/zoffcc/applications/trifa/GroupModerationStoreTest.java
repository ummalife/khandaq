package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.trifa.GroupModerationRules.Entry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 31, 32, 33 and 36): what the entries of a group's moderation keep out
 * of this device, through the receive paths as they are, their database included (InMemoryOrma), with toxcore the
 * stand-in GroupHistoryPrivacyTest.Tox: a text that comes live, one that a member hands over as history (01 02), an
 * edit and a reaction. Where each path asks the entries is GroupModerationFiltersWiringTest's.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupHistoryPrivacyTest.Tox.class})
public class GroupModerationStoreTest
{
    private static final long BANNED = 5L;
    private static final long MEMBER = 6L;
    private static final long RELAY = 7L;
    private static final String BANNED_KEY = key("A5");
    private static final String MEMBER_KEY = key("B6");
    private static final String RELAY_KEY = key("C7");
    private static final int PUBLIC = 0;
    private static final String THUMBS_UP = "\uD83D\uDC4D";

    /** The caches of the receive path are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    private InMemoryOrma db;
    private String group;
    private boolean wasStarted;
    private GroupModerationTest.World world;
    /** Now, in seconds, as the moderation and the receive paths read it. */
    private long nowS;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        wasStarted = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        NgcHistorySyncBudget.resetAllForTest();
        NgcHistoryServeLedger.reset();

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = filled(32, 0x7D);
        chatId[31] = (byte) n;
        GroupHistoryPrivacyTest.Tox.reset(900L + n, chatId);
        GroupHistoryPrivacyTest.Tox.privacy = PUBLIC;
        GroupHistoryPrivacyTest.Tox.member(BANNED, BANNED_KEY, "Visitor");
        GroupHistoryPrivacyTest.Tox.member(MEMBER, MEMBER_KEY, "Amina");
        GroupHistoryPrivacyTest.Tox.member(RELAY, RELAY_KEY, "Relay");
        group = HelperGroup.tox_group_by_groupnum__wrapper(GroupHistoryPrivacyTest.Tox.group);
        assertNotNull(group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Family";
        db.insertIntoGroupDB(g);

        world = new GroupModerationTest.World();
        world.now = System.currentTimeMillis();
        nowS = world.now / 1000L;
    }

    @After
    public void tearDown()
    {
        GroupModeration.use(null);
        TrifaToxService.is_tox_started = wasStarted;
        TrifaToxService.orma = null;
        GroupHistoryPrivacyTest.Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void no_text_of_a_banned_member_is_taken_live_and_after_an_unban_their_next_one_is()
    {
        hold(Entry.ban(raw(BANNED_KEY), nowS - 60L));
        comesLive(BANNED, 0x0D000001, "Words of a banned member");
        comesLive(MEMBER, 0x0D000002, "Salam");
        assertTrue(rows(0x0D000001).isEmpty());
        assertEquals(1, rows(0x0D000002).size());

        // An unban newer than the ban: what they send from then on is taken, and nothing comes back (rule 33).
        hold(Entry.ban(raw(BANNED_KEY), nowS - 60L), Entry.unban(raw(BANNED_KEY), nowS - 30L));
        comesLive(BANNED, 0x0D000003, "Sorry");
        assertEquals(1, rows(0x0D000003).size());
        assertTrue(rows(0x0D000001).isEmpty());
    }

    @Test
    public void the_history_keeps_what_a_banned_member_wrote_before_the_ban_and_nothing_dated_after_it()
    {
        final long ban = nowS - 1800L;
        hold(Entry.ban(raw(BANNED_KEY), ban));
        handOver(RELAY, BANNED_KEY, 0x0D000011, ban - 60L, "Written before the ban");
        handOver(RELAY, BANNED_KEY, 0x0D000012, ban + 60L, "Written after the ban");
        assertEquals("a ban hides nothing (rule 32)", 1, rows(0x0D000011).size());
        assertTrue(rows(0x0D000012).isEmpty());
    }

    @Test
    public void the_history_stores_no_text_that_a_deletion_names_and_none_up_to_a_purge_of_its_author()
    {
        final long purge = nowS - 1200L;
        hold(Entry.deletionOfText(raw(MEMBER_KEY), nowS - 60L, 0x0D000021L), Entry.purge(raw(BANNED_KEY), purge));
        handOver(RELAY, MEMBER_KEY, 0x0D000021, nowS - 1800L, "Deleted by a moderator");
        handOver(RELAY, MEMBER_KEY, 0x0D000022, nowS - 1800L, "Another text of hers");
        handOver(RELAY, BANNED_KEY, 0x0D000023, purge, "Written up to the purge");
        handOver(RELAY, BANNED_KEY, 0x0D000024, purge + 60L, "Written after the purge");
        assertTrue(rows(0x0D000021).isEmpty());
        assertEquals(1, rows(0x0D000022).size());
        assertTrue(rows(0x0D000023).isEmpty());
        assertEquals("what they send later is taken as any member's (rule 31)", 1, rows(0x0D000024).size());
    }

    @Test
    public void an_edit_or_a_reaction_of_a_banned_member_changes_nothing_and_a_members_is_taken()
    {
        final GroupMessage theirs = stored(text(BANNED_KEY, 0x0D000031, "Written before the ban", nowS - 3600L));
        final GroupMessage hers = stored(text(MEMBER_KEY, 0x0D000032, "Salam", nowS - 3600L));
        hold(Entry.ban(raw(BANNED_KEY), nowS - 600L));

        editsLive(BANNED, 0x0D000031, nowS, "Changed while banned");
        reacts(BANNED, 0x0D000032, MEMBER_KEY);
        assertEquals("Written before the ban", reread(theirs).text);
        assertNull(reread(hers).reactions);

        editsLive(MEMBER, 0x0D000032, nowS, "Salam alaykum");
        reacts(MEMBER, 0x0D000031, BANNED_KEY);
        assertEquals("Salam alaykum", reread(hers).text);
        assertEquals(THUMBS_UP, HelperMessageReaction.actorEmoji(reread(theirs).reactions, MEMBER_KEY));
    }

    // ---- the entries ----

    private void hold(final Entry... entries)
    {
        GroupModerationAdmitsTest.hold(world, group, entries);
    }

    private static byte[] raw(final String keyHex)
    {
        return GroupContactPackets.fromHex(keyHex, GroupModerationRules.KEY_SIZE);
    }

    // ---- what the members send ----

    /** A text that comes live (toxcore's group message callback) from the member toxcore names. */
    private static void comesLive(final long fromPeer, final int msgId, final String text)
    {
        HelperGroup.android_tox_callback_group_message_cb_method_wrapper(GroupHistoryPrivacyTest.Tox.group, fromPeer, 0,
                                                                         text, text.length(), msgId & 0xffffffffL,
                                                                         false);
    }

    /** A text of the history, unsigned (0x01 0x02), as HelperGroup.send_ngch_syncmsg puts it together. */
    private static void handOver(final long fromPeer, final String authorKey, final int msgId, final long tsSeconds,
                                 final String text)
    {
        final byte[] body = text.getBytes(StandardCharsets.UTF_8);
        final byte[] packet = new byte[73 + body.length];
        System.arraycopy(new byte[]{0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35}, 0, packet, 0, 6);
        packet[6] = 0x01;
        packet[7] = 0x02;
        System.arraycopy(bigEndian(msgId), 0, packet, 8, 4);
        System.arraycopy(HelperGeneric.hex_to_bytes(authorKey), 0, packet, 12, 32);
        System.arraycopy(bigEndian((int) tsSeconds), 0, packet, 44, 4);
        final byte[] name = "Member".getBytes(StandardCharsets.UTF_8);
        System.arraycopy(name, 0, packet, 48, name.length);
        System.arraycopy(body, 0, packet, 73, body.length);
        HelperGroup.handle_incoming_sync_group_message(GroupHistoryPrivacyTest.Tox.group, fromPeer, packet,
                                                       packet.length);
    }

    /** An edit of a text (0x41), as HelperMessageEdit.sendOwnGroupEdit builds it. */
    private static void editsLive(final long fromPeer, final int msgId, final long editSeconds, final String text)
    {
        final byte[] packet = HelperMessageEdit.buildGroupEditPacket(hexId(msgId), editSeconds, text);
        assertNotNull(packet);
        HelperMessageEdit.handleIncomingGroupEdit(GroupHistoryPrivacyTest.Tox.group, fromPeer, packet, packet.length);
    }

    /** A reaction (0x43) to the text with that id and author, as a client builds it. */
    private void reacts(final long fromPeer, final int msgId, final String authorKey)
    {
        final byte[] packet = HelperMessageReaction.buildGroupReactionPacket(HelperMessageReaction.ANCHOR_MSGV3_HASH,
                                                                             hexId(msgId), authorKey, nowS,
                                                                             THUMBS_UP, true);
        assertNotNull(packet);
        HelperMessageReaction.handleIncomingGroupReaction(GroupHistoryPrivacyTest.Tox.group, fromPeer, packet,
                                                          packet.length);
    }

    // ---- rows ----

    /** A member's text of the group that came here live, at {@code sentS}. */
    private GroupMessage text(final String author, final int msgId, final String words, final long sentS)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = author;
        m.direction = 0;
        m.read = true;
        m.private_message = 0;
        m.message_id_tox = hexId(msgId);
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.text = words;
        m.sent_timestamp = sentS * 1000L;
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

    private List<GroupMessage> rows(final int msgId)
    {
        final String id = hexId(msgId);
        final List<GroupMessage> out = new ArrayList<>();
        for (final GroupMessage row : db.groupMessages.all())
        {
            if (id.equals(row.message_id_tox))
            {
                out.add(row);
            }
        }
        return out;
    }

    // ---- values ----

    private static String hexId(final int msgId)
    {
        return String.format(Locale.ROOT, "%08x", msgId);
    }

    private static String key(final String twoHex)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            sb.append(twoHex);
        }
        return sb.toString().toUpperCase(Locale.ROOT);
    }

    private static byte[] bigEndian(final int v)
    {
        return new byte[]{(byte) (v >>> 24), (byte) (v >>> 16), (byte) (v >>> 8), (byte) v};
    }

    private static byte[] filled(final int length, final int value)
    {
        final byte[] out = new byte[length];
        Arrays.fill(out, (byte) value);
        return out;
    }
}
