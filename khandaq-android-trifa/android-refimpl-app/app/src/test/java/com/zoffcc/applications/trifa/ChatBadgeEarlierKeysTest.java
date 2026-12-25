package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import androidx.annotation.Nullable;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (parity GRP-15, docs/DESIGN-chatlist-badges.md 2.2): an unread mention of us goes by our keys in the group,
 * the one toxcore gives now and those this profile had there before a rejoin (OwnGroupKeys), as iOS counts them. NGC
 * gives a member a new key at every join, and the history sync hands the texts of before over again: a mention of a
 * key we had, a reply to a message we wrote under it and an edit that puts it in are mentions of us, and a message
 * under a key we had is ours. The keys are read from the profile's row as OwnGroupKeys keeps it; the messages go
 * through the hooks the app calls where a message of a group is stored and where its author's edit comes.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatBadgeEarlierKeysTest
{
    private static final String GROUP = key("3c");
    private static final String OTHER_GROUP = key("c4");
    /** Our key in the group now, as toxcore gives it. */
    private static final String NOW = key("0f");
    /** A key we had in the group before a rejoin. */
    private static final String EARLIER = key("e1");
    /** A key we had in the other group only. */
    private static final String OTHER_EARLIER = key("d5");
    private static final String MEMBER = key("a1");
    /** A key that was never ours. */
    private static final String STRANGER = key("b7");

    private GroupMessageTombstones.Rows appRows;
    private ChatBadgeBook.SelfKeys appSelfKeys;
    private MemoryRows rows;
    private ChatBadgesTest.MemoryStore store;
    private long nextRow = 100L;

    @Before
    public void setUp()
    {
        appRows = OwnSentLedger.ROWS;
        appSelfKeys = ChatBadgeBook.selfKeys;
        rows = new MemoryRows();
        OwnSentLedger.ROWS = rows;
        OwnGroupKeys.forgetRead();
        store = new ChatBadgesTest.MemoryStore();
        ChatBadgeBook.useStoreForTest(store);
        ChatBadgeBook.blocked = key -> false;
        ChatBadgeBook.selfKeys = groupIdentifier -> GROUP.equalsIgnoreCase(groupIdentifier) ? NOW : null;
        // The rows as OwnGroupKeys writes them: lower case, the newest first, the key we have now among them.
        keep(GROUP, NOW, EARLIER);
        keep(OTHER_GROUP, OTHER_EARLIER);
    }

    @After
    public void tearDown()
    {
        OwnGroupKeys.forgetRead();
        OwnSentLedger.ROWS = appRows;
        ChatBadgeBook.selfKeys = appSelfKeys;
        ChatBadgeBook.blocked = ChatBadgeBook.BLOCKED_OR_HIDDEN;
        ChatBadgeBook.useStoreForTest(null);
    }

    /** (a) A mention that lists a key we had in the group before a rejoin is a mention of us. */
    @Test
    public void aMentionOfAKeyWeHadInTheGroupBeforeARejoinIsAMention()
    {
        final GroupMessage m = stored(MEMBER, words("Earlier key", null, EARLIER));
        assertEquals(1, summary().mentions);
        assertEquals(ChatBadgeBook.entryOf(m.id), summary().mentionTarget);
    }

    /** (b) A reply to a message we wrote under a key we had before is a mention of us (rule 2.2.2). */
    @Test
    public void aReplyToAMessageWeWroteUnderAnEarlierKeyIsAMention()
    {
        final GroupMessage m = stored(MEMBER, words("An answer", EARLIER));
        assertEquals(1, summary().mentions);
        assertEquals(ChatBadgeBook.entryOf(m.id), summary().mentionTarget);
    }

    /**
     * (c) An edit that puts a key we had into a message not seen yet makes a mention, one that takes it out takes it
     * back, and one into a message already seen makes none (rule 2.2.5).
     */
    @Test
    public void anEditThatPutsAnEarlierKeyOfOursIntoAnUnseenMessageMakesAMention()
    {
        final GroupMessage m = stored(MEMBER, words("Words", null));
        assertEquals(0, summary().mentions);
        m.text = words("Words", null, EARLIER);
        ChatBadgeBook.groupMessageEdited(m);
        assertEquals(1, summary().mentions);
        m.text = words("Words", null);
        ChatBadgeBook.groupMessageEdited(m);
        assertEquals(0, summary().mentions);

        final GroupMessage seen = stored(MEMBER, words("Seen", null));
        seen.is_new = false;
        seen.text = words("Seen", null, EARLIER);
        ChatBadgeBook.groupMessageEdited(seen);
        assertEquals(0, summary().mentions);
    }

    /**
     * (d) A message under a key we had in the group is ours (rule 2.2.3), whatever it names: our key now, or our own
     * message of before by a reply.
     */
    @Test
    public void aMessageUnderAKeyWeHadIsOursAndNoMention()
    {
        stored(EARLIER, words("Our own words", null, NOW));
        assertEquals(0, summary().mentions);
        stored(EARLIER.toLowerCase(Locale.ROOT), words("Our own answer", EARLIER));
        assertEquals(0, summary().mentions);
    }

    /**
     * (e) A key that was never ours in the group makes no mention: a stranger's, nor a key we had in another group
     * only. Our key now still makes one.
     */
    @Test
    public void aKeyThatWasNeverOursInTheGroupIsNoMention()
    {
        stored(MEMBER, words("A stranger", STRANGER, STRANGER));
        stored(MEMBER, words("Another group", OTHER_EARLIER, OTHER_EARLIER));
        stored(STRANGER, words("A member", null, MEMBER));
        assertEquals(0, summary().mentions);
        final GroupMessage now = stored(MEMBER, words("Our key now", null, NOW));
        assertEquals(1, summary().mentions);
        assertEquals(ChatBadgeBook.entryOf(now.id), summary().mentionTarget);
    }

    /**
     * The bound: our key now is among the keys kept too, and counts once; a message that names us in several ways is
     * one mention, and an edit of a message that is one already adds none.
     */
    @Test
    public void ourKeyNowThatIsKeptTooCountsOnceAndAMessageOnce()
    {
        final GroupMessage first = stored(MEMBER, words("Our key now", null, NOW));
        assertEquals(1, summary().mentions);
        stored(MEMBER, words("Every way", NOW, NOW, EARLIER, NOW.toLowerCase(Locale.ROOT)));
        assertEquals(2, summary().mentions);
        first.text = words("Our key now", null, NOW, EARLIER);
        ChatBadgeBook.groupMessageEdited(first);
        assertEquals(2, summary().mentions);
        assertEquals(ChatBadgeBook.entryOf(first.id), summary().mentionTarget);
        assertEquals("one row a message", 2, store.rows.size());
    }

    // ---- helpers ----

    /** A key or a chat id: 64 hexadecimal digits in upper case. */
    private static String key(final String twoHex)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            sb.append(twoHex);
        }
        return sb.toString().toUpperCase(Locale.ROOT);
    }

    /** The row of {@code group} as OwnGroupKeys writes it. */
    private void keep(final String group, final String... keys)
    {
        final List<String> stored = new ArrayList<>();
        for (final String k : keys)
        {
            stored.add(k.toLowerCase(Locale.ROOT));
        }
        rows.put(OwnGroupKeys.rowKey(group), OwnGroupKeys.encode(stored));
    }

    /** The words a message carries on the wire: the mention block listing {@code listed}, a reply head to a key. */
    private static String words(final String body, @Nullable final String repliesTo, final String... listed)
    {
        final List<GroupMentionHelper.MentionEntry> mentions = new ArrayList<>();
        for (final String k : listed)
        {
            final GroupMentionHelper.MentionEntry entry = new GroupMentionHelper.MentionEntry();
            entry.pubkey = k;
            entry.handle = "m" + mentions.size();
            mentions.add(entry);
        }
        String text = GroupMentionHelper.encodeMentionsBlock(body, mentions);
        if (repliesTo != null)
        {
            final MessageReplyHelper.ReplyMeta head = new MessageReplyHelper.ReplyMeta();
            head.localMessageId = 7;
            head.senderPubkeyTail = MessageReplyHelper.pubkeyTail(repliesTo);
            head.sortTimestampMs = 1_700_000_000_000L;
            head.senderName = "Before";
            head.previewText = "Earlier words";
            text = MessageReplyHelper.encode(head, text);
        }
        return text;
    }

    /** A message of someone in the group, new here, stored as HelperGroup stores it and told to the book. */
    private GroupMessage stored(final String author, final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.id = nextRow++;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = author;
        m.direction = 0;
        m.private_message = 0;
        m.sent_timestamp = 1_700_000_000_000L + m.id * 1000L;
        m.text = text;
        m.is_new = true;
        ChatBadgeBook.groupMessageStored(m, m.id);
        return m;
    }

    private static ChatBadges.Summary summary()
    {
        return ChatBadgeBook.get().summary(ChatBadgeBook.groupChat(GROUP));
    }

    /** The profile's g_opts as a map. */
    private static final class MemoryRows implements GroupMessageTombstones.Rows
    {
        final Map<String, String> rows = new HashMap<>();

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
    }
}
