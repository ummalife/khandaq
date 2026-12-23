package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48): whether a text of a group mentions us is asked of each text that comes, and again for its
 * notification, and each time every member of the group was read: toxcore's list, and the database for each member.
 * A text with no "@" and no block of mentions names nobody, and asks nothing now. What any other text answers is as
 * before: a block that names us by our key, its words with or without "@"; our handle typed by a sender that makes no
 * block. Through GroupMentionHelper.isSelfMentioned, with toxcore the stand-in of GroupJoinExitCostTest and its
 * database, which count what the check asks.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupJoinExitCostTest.Tox.class})
public class SelfMentionCheckTest
{
    /** Our key in the group, as the stand-in of toxcore gives it. */
    private static final String SELF = String.format(Locale.ROOT, "%064X", 0x0EL);
    private static final String AMINA = GroupPresenceCostTest.key(1);
    private static final String BILAL = GroupPresenceCostTest.key(2);

    private final boolean startedBefore = TrifaToxService.is_tox_started;
    private final OrmaDatabase ormaBefore = TrifaToxService.orma;
    private GroupJoinExitCostTest.Counted db;
    private String group;
    /** The handles of the members, ours among them, as the app derives them. */
    private Map<String, String> handles;

    @Before
    public void group()
    {
        db = new GroupJoinExitCostTest.Counted();
        TrifaToxService.orma = db;
        TrifaToxService.is_tox_started = true;
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x3A);
        GroupJoinExitCostTest.Tox.reset(700L, chatId);
        GroupJoinExitCostTest.Tox.member(1L, AMINA, "Amina");
        GroupJoinExitCostTest.Tox.member(2L, BILAL, "Bilal");
        group = HelperGroup.tox_group_by_groupnum__wrapper(GroupJoinExitCostTest.Tox.group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Mentions";
        db.insertIntoGroupDB(g);
        handles = GroupMentionHelper.mentionHandles(
                HelperGroup.dedupe_group_members_for_display(HelperGroup.collect_group_members_for_display(group)));
        assertNotNull(handles.get(SELF));
        assertNotNull(handles.get(AMINA));
    }

    @After
    public void tearDown()
    {
        GroupJoinExitCostTest.Tox.COUNTED = null;
        GroupJoinExitCostTest.Tox.reset(-1L, new byte[32]);
        TrifaToxService.is_tox_started = startedBefore;
        TrifaToxService.orma = ormaBefore;
    }

    @Test
    public void a_text_with_no_at_and_no_block_of_mentions_asks_toxcore_nothing_and_reads_no_member()
    {
        for (final String text : new String[]{"Salam, how are you?",
                                              reply("Are you coming?") + "Yes, in ten minutes",
                                              "[KQ|zz|1|2]A form this build cannot read"})
        {
            assertFalse(text, mentions(text));
            assertEquals(text, 0L, GroupJoinExitCostTest.Tox.CALLS.get());
            assertEquals(text, 0L, db.queries.get());
        }
    }

    @Test
    public void a_block_that_names_us_by_our_key_is_a_mention_with_no_at_in_its_words()
    {
        final String me = handles.get(SELF);
        assertTrue(mentions(block(SELF, me) + "Look at this"));
        assertTrue(mentions(reply("The photo") + block(SELF, me) + "Look at this"));
        assertTrue(mentions(block(SELF, me) + "@" + me + " look at this"));
        // A block that names another member is no mention of us.
        assertFalse(mentions(block(AMINA, handles.get(AMINA)) + "Look at this"));
    }

    @Test
    public void our_handle_typed_by_a_sender_that_makes_no_block_is_a_mention()
    {
        assertTrue(mentions("@" + handles.get(SELF) + " look at this"));
        assertFalse(mentions("@" + handles.get(AMINA) + " look at this"));
        assertFalse(mentions("Write to me at isa@example.org"));
    }

    /** Whether the text mentions us; what it asks of toxcore and of the database, counted from here. */
    private boolean mentions(final String text)
    {
        GroupJoinExitCostTest.Tox.CALLS.set(0);
        GroupJoinExitCostTest.Tox.BY_NAME.clear();
        db.queries.set(0);
        db.byName.clear();
        GroupJoinExitCostTest.Tox.COUNTED = Thread.currentThread();
        try
        {
            return GroupMentionHelper.isSelfMentioned(text, group);
        }
        finally
        {
            GroupJoinExitCostTest.Tox.COUNTED = null;
        }
    }

    /** The block of mentions as the clients write it before the words: a member's key and handle. */
    private static String block(final String key, final String handle)
    {
        final GroupMentionHelper.MentionEntry entry = new GroupMentionHelper.MentionEntry();
        entry.pubkey = key;
        entry.handle = handle;
        return GroupMentionHelper.encodeMentionsBlock("", Arrays.asList(entry));
    }

    /** The header of a reply to a text of Bilal's, as the app writes it before the words. */
    private static String reply(final String quoted)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = 41L;
        meta.senderPubkeyTail = BILAL.substring(BILAL.length() - 8);
        meta.sortTimestampMs = 1_795_870_000_000L;
        meta.senderName = "Bilal";
        meta.previewText = quoted;
        return MessageReplyHelper.encode(meta, "");
    }
}
