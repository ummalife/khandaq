package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48): whether a text of a group mentions us is asked of each text that comes, and again for its
 * notification, and each time every member of the group was read: toxcore's list, and the database for each member.
 * A text with no "@" and no block of mentions names nobody, and asks nothing now. What any other text answers is as
 * before: a block that names us by our key, its words with or without "@"; our handle typed by a sender that makes no
 * block. Through GroupMentionHelper.isSelfMentioned, with toxcore the stand-in of GroupJoinExitCostTest and its
 * database, which count what the check asks.
 *
 * <p>KHANDAQ (parity GRP-08, docs/DESIGN-group-mentions-hidden.md section 1): a block that lists a key this profile had
 * in the group before a rejoin names us by that key alone, as the chat list counts it (GRP-15), for the notification,
 * the switch Only when someone mentions you and the colour in the chat; our key now still needs the handle we derive
 * for it (docs/NAMES.md §4). The keys are the profile's row as OwnGroupKeys writes it.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupJoinExitCostTest.Tox.class})
public class SelfMentionCheckTest
{
    /** Our key in the group, as the stand-in of toxcore gives it. */
    private static final String SELF = String.format(Locale.ROOT, "%064X", 0x0EL);
    private static final String PERSON_A = GroupPresenceCostTest.key(1);
    private static final String PERSON_C = GroupPresenceCostTest.key(2);
    /** A key this profile had in the group before a rejoin. */
    private static final String EARLIER = String.format(Locale.ROOT, "%064X", 0xE1L);
    /** Another group, and a key this profile had there only. */
    private static final String OTHER_GROUP = String.format(Locale.ROOT, "%064X", 0xC4L);
    private static final String OTHER_EARLIER = String.format(Locale.ROOT, "%064X", 0xD5L);
    /** A key that was never ours, and is no member's now. */
    private static final String STRANGER = String.format(Locale.ROOT, "%064X", 0xB7L);

    private final boolean startedBefore = TrifaToxService.is_tox_started;
    private final OrmaDatabase ormaBefore = TrifaToxService.orma;
    private GroupJoinExitCostTest.Counted db;
    private String group;
    /** The handles of the members, ours among them, as the app derives them. */
    private Map<String, String> handles;

    @Before
    public void group()
    {
        OwnGroupKeys.forgetRead();
        db = new GroupJoinExitCostTest.Counted();
        TrifaToxService.orma = db;
        TrifaToxService.is_tox_started = true;
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x3A);
        GroupJoinExitCostTest.Tox.reset(700L, chatId);
        GroupJoinExitCostTest.Tox.member(1L, PERSON_A, "Ample");
        GroupJoinExitCostTest.Tox.member(2L, PERSON_C, "Birch");
        group = HelperGroup.tox_group_by_groupnum__wrapper(GroupJoinExitCostTest.Tox.group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Mentions";
        db.insertIntoGroupDB(g);
        handles = GroupMentionHelper.mentionHandles(
                HelperGroup.dedupe_group_members_for_display(HelperGroup.collect_group_members_for_display(group)));
        assertNotNull(handles.get(SELF));
        assertNotNull(handles.get(PERSON_A));
    }

    @After
    public void tearDown()
    {
        OwnGroupKeys.forgetRead();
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
        assertFalse(mentions(block(PERSON_A, handles.get(PERSON_A)) + "Look at this"));
    }

    @Test
    public void our_handle_typed_by_a_sender_that_makes_no_block_is_a_mention()
    {
        assertTrue(mentions("@" + handles.get(SELF) + " look at this"));
        assertFalse(mentions("@" + handles.get(PERSON_A) + " look at this"));
        assertFalse(mentions("Write to me at isa@example.org"));
    }

    @Test
    public void a_block_that_lists_a_key_we_had_in_the_group_before_a_rejoin_is_a_mention_by_that_key_alone()
    {
        rejoined();
        // No member has that key now, so no handle can be derived for it (docs/NAMES.md §4): whatever handle the
        // sender gave it, of a name we had then or of the one we have now. And no member is read for it.
        assertTrue("a key we had, a name we had then", mentions(block(EARLIER, "Isa") + "Look at this"));
        assertNull("the member list read", GroupJoinExitCostTest.Tox.BY_NAME.get("tox_group_peer_count"));
        assertNull("the rows of the members read", db.byName.get("selectFromGroupPeerDB"));
        assertTrue("a key we had, our handle now", mentions(block(EARLIER, handles.get(SELF)) + "Look at this"));
        assertTrue("a key we had, its handle typed", mentions(block(EARLIER, "Isa") + "@Isa look at this"));
        assertTrue("a key we had, after the head of a reply",
                   mentions(reply("The photo") + block(EARLIER, "Isa") + "Look at this"));
        assertTrue("a key we had, in lower case",
                   mentions(block(EARLIER.toLowerCase(Locale.ROOT), "Isa") + "Look at this"));
    }

    @Test
    public void a_key_we_had_in_another_group_or_never_had_is_none_and_our_key_now_still_needs_its_handle()
    {
        rejoined();
        assertFalse("a key we had in another group", mentions(block(OTHER_EARLIER, "Isa") + "Look at this"));
        assertFalse("a key never ours", mentions(block(STRANGER, "Isa") + "Look at this"));
        // Our key now is among the keys the row keeps; it names us only by the handle we derive for it, as before.
        assertFalse("our key now, a member's handle", mentions(block(SELF, handles.get(PERSON_A)) + "Look at this"));
        assertTrue("our key now, our handle", mentions(block(SELF, handles.get(SELF)) + "Look at this"));
    }

    @Test
    public void with_only_when_someone_mentions_you_on_a_text_to_a_key_we_had_is_not_kept_quiet()
    {
        rejoined();
        final boolean switchBefore = GroupAttention.mentionsOnly;
        GroupAttention.mentionsOnly = true;
        try
        {
            assertFalse("a key we had", quiets(block(EARLIER, "Isa") + "Look at this"));
            assertFalse("our key now", quiets(block(SELF, handles.get(SELF)) + "Look at this"));
            assertTrue("a key we had in another group", quiets(block(OTHER_EARLIER, "Isa") + "Look at this"));
            assertTrue("a key never ours", quiets(block(STRANGER, "Isa") + "@Isa look at this"));
        }
        finally
        {
            GroupAttention.mentionsOnly = switchBefore;
        }
    }

    @Test
    public void the_chat_colours_a_text_to_a_key_we_had_as_one_that_mentions_us() throws Exception
    {
        rejoined();
        assertTrue("a key we had, no @ in the words", colours(block(EARLIER, "Isa") + "Look at this"));
        assertTrue("a key we had, its handle typed", colours(block(EARLIER, "Isa") + "@Isa look at this"));
        assertTrue("our key now", colours(block(SELF, handles.get(SELF)) + "Look at this"));
        assertFalse("a key we had in another group", colours(block(OTHER_EARLIER, "Isa") + "Look at this"));
        assertFalse("a key never ours", colours(block(STRANGER, "Isa") + "@Isa look at this"));
    }

    /**
     * Our keys as OwnGroupKeys keeps them in the profile's rows after a rejoin: in the group the key we have now, the
     * newest, then the one before; in another group a key we had there.
     */
    private void rejoined()
    {
        OwnGroupKeys.note(group, SELF, true);
        OwnGroupKeys.note(group, EARLIER, false);
        OwnGroupKeys.note(OTHER_GROUP, OTHER_EARLIER, true);
        assertEquals(Arrays.asList(SELF.toLowerCase(Locale.ROOT), EARLIER.toLowerCase(Locale.ROOT)),
                     OwnGroupKeys.keysOf(group));
    }

    /** Whether a text to the group is kept quiet, as its receive paths ask it (HelperGroup). */
    private boolean quiets(final String text)
    {
        return GroupAttention.switchQuietsNow(GroupAttention.Kind.TEXT, mentions(text));
    }

    /** Whether the chat colours a text that came as one that mentions us (the holder of a member's text). */
    private boolean colours(final String text) throws Exception
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.text = text;
        final Method check = GroupMessageListHolder_text_incoming_not_read.class.getDeclaredMethod(
                "mentionsSelf", GroupMentionHelper.ParsedGroupText.class, GroupMessage.class);
        check.setAccessible(true);
        return (Boolean) check.invoke(null, GroupMentionHelper.parse(text), m);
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

    /** The header of a reply to a text of PersonC's, as the app writes it before the words. */
    private static String reply(final String quoted)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = 41L;
        meta.senderPubkeyTail = PERSON_C.substring(PERSON_C.length() - 8);
        meta.sortTimestampMs = 1_795_870_000_000L;
        meta.senderName = "Birch";
        meta.previewText = quoted;
        return MessageReplyHelper.encode(meta, "");
    }
}
