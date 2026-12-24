package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;
import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 4 and 5): a text of a topic is read as the text after its
 * block, by every reader of a group text: what its bubble shows, its reply head and its mentions
 * (GroupMentionHelper.parse), what is copied, quoted and forwarded (GroupMessageLayoutHelper.plainTextForMessage), the
 * list of chats, the notification and the push preview's b and m (ChatListUiHelper, GroupMentionHelper,
 * PushPreviewSender), the search in a chat (ChatSearchWords), the time its reply head names (MessageReplyHelper
 * .headTimeMs, which the redraw of the replies near a message reads), the run of its author (AirTranscript
 * .groupRunKey), and an edit, which keeps the block as the markup before the words. The texts are the vectors "blocks"
 * of tools/topics/topic_vectors.json whose block reads; the block itself is never shown.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForumTopicReadersTest
{
    private static final String VECTORS = "../../../tools/topics/topic_vectors.json";
    private static final String GROUP = "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20";
    private static final String MEMBER = "2222222222222222222222222222222222222222222222222222222222222222";
    private static final long AT = 1_798_106_400_000L;
    private static final String HEART = "\u2764\uFE0F";

    private static final class Case
    {
        final String id;
        final String text;
        final String topic;
        final String rest;

        Case(final String id, final String text, final String topic, final String rest)
        {
            this.id = id;
            this.text = text;
            this.topic = topic;
            this.rest = rest;
        }
    }

    private static final List<Case> CASES = new ArrayList<>();

    private Context before;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        final JsonObject vectors = JsonParser.parseString(
                new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
        CASES.clear();
        for (final JsonElement one : vectors.getAsJsonArray("blocks"))
        {
            final JsonObject c = one.getAsJsonObject();
            final JsonObject expect = c.getAsJsonObject("expect");
            if (expect.get("topic").isJsonNull())
            {
                continue;
            }
            CASES.add(new Case(c.get("id").getAsString(), c.get("text").getAsString(),
                               expect.get("topic").getAsString(), expect.get("rest").getAsString()));
        }
        assertTrue(CASES.size() >= 10);
        // The set of emoji the app draws, as it installs it at its start.
        EmojiManager.install(new GoogleEmojiProvider());
    }

    /** The words come as the name of their resource: the unit tests run without the app's resources. */
    @Before
    public void setUp()
    {
        before = MainActivity.context_s;
        final Context app = RuntimeEnvironment.getApplication();
        final Resources named = new Resources(app.getAssets(), app.getResources().getDisplayMetrics(),
                                              app.getResources().getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                return "#" + id;
            }
        };
        MainActivity.context_s = new ContextWrapper(app)
        {
            @Override
            public Resources getResources()
            {
                return named;
            }
        };
    }

    @After
    public void tearDown()
    {
        MainActivity.context_s = before;
    }

    private static GroupMessage row(final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.id = 7L;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = MEMBER;
        m.tox_group_peername = "Amina";
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = AT;
        m.rcvd_timestamp = AT;
        m.text = text;
        return m;
    }

    private static List<String> keys(final GroupMentionHelper.ParsedGroupText parsed)
    {
        final List<String> keys = new ArrayList<>();
        for (final GroupMentionHelper.MentionEntry entry : parsed.mentions)
        {
            keys.add(entry.pubkey.toUpperCase(Locale.ROOT) + ":" + entry.handle);
        }
        return keys;
    }

    private static String unknownFormat()
    {
        return "#" + R.string.air_message_unknown_format;
    }

    @Test
    public void every_reader_reads_a_text_of_a_topic_as_the_text_after_its_block()
    {
        final Context c = MainActivity.context_s;
        int replies = 0;
        for (final Case one : CASES)
        {
            final String id = one.id;
            final GroupMentionHelper.ParsedGroupText read = GroupMentionHelper.parse(one.text);
            if (one.rest.isEmpty())
            {
                // Rule 4: a block with nothing after it says so, as markup with nothing after it does.
                assertEquals(id, unknownFormat(), read.bodyText);
                assertNull(id, read.reply);
                assertTrue(id, read.mentions.isEmpty());
                assertEquals(id, unknownFormat(), GroupMentionHelper.cleanForClipboard(one.text));
                assertEquals(id, unknownFormat(), GroupMentionHelper.notificationPreviewText(one.text));
                assertEquals(id, unknownFormat(), PushPreviewSender.previewText(one.text));
                continue;
            }
            final GroupMentionHelper.ParsedGroupText rest = GroupMentionHelper.parse(one.rest);
            assertEquals(id + ": the words", rest.bodyText, read.bodyText);
            assertFalse(id + ": no block shown", read.bodyText.contains("[KQ|t|"));
            assertEquals(id + ": the mentions", keys(rest), keys(read));
            assertEquals(id + ": a reply", rest.reply != null, read.reply != null);
            if (rest.reply != null)
            {
                replies++;
                assertEquals(id, rest.reply.senderPubkeyTail, read.reply.senderPubkeyTail);
                assertEquals(id, rest.reply.sortTimestampMs, read.reply.sortTimestampMs);
                assertEquals(id, rest.reply.senderName, read.reply.senderName);
                assertEquals(id, rest.reply.previewText, read.reply.previewText);
                assertEquals(id, rest.reply.legacyQuote, read.reply.legacyQuote);
            }
            assertEquals(id + ": copied", GroupMentionHelper.cleanForClipboard(one.rest),
                         GroupMentionHelper.cleanForClipboard(one.text));
            assertEquals(id + ": copied, quoted, forwarded",
                         GroupMessageLayoutHelper.plainTextForMessage(c, row(one.rest)),
                         GroupMessageLayoutHelper.plainTextForMessage(c, row(one.text)));
            assertEquals(id + ": the notification", GroupMentionHelper.notificationPreviewText(one.rest),
                         GroupMentionHelper.notificationPreviewText(one.text));
            assertEquals(id + ": the list of chats", ChatListUiHelper.sanitize_preview_body(one.rest),
                         ChatListUiHelper.sanitize_preview_body(one.text));
            assertEquals(id + ": the push preview's b", PushPreviewSender.previewText(one.rest),
                         PushPreviewSender.previewText(one.text));
            assertEquals(id + ": the push preview's m", PushPreviewSender.mentionedKeys(one.rest),
                         PushPreviewSender.mentionedKeys(one.text));
            assertEquals(id + ": the search in the chat", ChatSearchWords.ofGroup(row(one.rest)),
                         ChatSearchWords.ofGroup(row(one.text)));
            assertEquals(id + ": the time of its reply head", MessageReplyHelper.headTimeMs(one.rest),
                         MessageReplyHelper.headTimeMs(one.text));
        }
        assertTrue("the vectors hold replies of a topic", replies >= 2);
    }

    /** Rule 2: every edit carries the block again: it is the markup before the words, kept byte for byte. */
    @Test
    public void an_edit_of_a_text_of_a_topic_keeps_its_block()
    {
        for (final Case one : CASES)
        {
            if (one.rest.isEmpty())
            {
                continue;
            }
            final String block = one.text.substring(0, one.text.length() - one.rest.length());
            assertTrue(one.id, block.startsWith("[KQ|t|" + one.topic + "]"));
            final String rest = HelperMessageEdit.editedGroupText(row(one.rest), "new words");
            final String edited = HelperMessageEdit.editedGroupText(row(one.text), "new words");
            if (rest == null)
            {
                assertNull(one.id, edited);
                continue;
            }
            assertEquals(one.id, block + rest, edited);
            assertEquals(one.id, HelperMessageEdit.groupEditBody(rest), HelperMessageEdit.groupEditBody(edited));
        }
    }

    /** A large emoji of a topic is drawn as one of General: large, and a run of its own. */
    @Test
    public void a_large_emoji_of_a_topic_stands_alone_as_one_of_general()
    {
        final GroupMessage general = row(HEART);
        final GroupMessage topic = row("[KQ|t|91afa260d5159acd]\n" + HEART);
        assertTrue(AirTranscript.isLargeEmoji(general, GroupMentionHelper.parse(general.text)));
        assertTrue(AirTranscript.isLargeEmoji(topic, GroupMentionHelper.parse(topic.text)));
        assertFalse(AirTranscript.groupRunKey(general).joins);
        assertFalse(AirTranscript.groupRunKey(topic).joins);
        // Words after the block join the run, as words do.
        assertTrue(AirTranscript.groupRunKey(row("[KQ|t|91afa260d5159acd]\nHello")).joins);
    }

    /** A block that does not read is no block: a reply after it is not read as one, as on every client today. */
    @Test
    public void a_reply_after_a_block_that_does_not_read_is_no_reply()
    {
        final String head = "[KQ|5|AB12CD34|1798106400000|Amina]\nquoted words\n[KQ/end]\nmy reply";
        assertEquals(1_798_106_400_000L, MessageReplyHelper.headTimeMs(head));
        for (final String block : new String[]{"[KQ|t|91AFA260D5159ACD]\n", "[KQ|t|0000000000000000]\n",
                                               "[KQ|t|91afa260d5159ac]\n"})
        {
            assertNull(block, GroupMentionHelper.parse(block + head).reply);
            assertTrue(block, MessageReplyHelper.headTimeMs(block + head) != 1_798_106_400_000L);
        }
    }
}
