package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.11 and 12.4 rule 15): what this client shows of a topic when it
 * reads it as every client reads it today, held to tools/topics/topic_vectors.json: the vectors "oldView" through the
 * phones' reader of a group text as every build before topics has it (GroupMentionHelper.withMentions over
 * MessageReplyHelper.parseAfterBlock, the reader that MessageReplyHelper.parse runs once a block is gone, and its
 * readableBody first), and the file ids of "fileIds" with what each reader of a file id of today takes them for
 * (MediaAlbum.readTag, ForwardLine.read, VideoMessages.readTag). An older client never reads a topic's block as a
 * reply, shows the words after it, still reads the mentions, and takes a file of a topic as the file it is.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForumTopicOldViewTest
{
    private static final String VECTORS = "../../../tools/topics/topic_vectors.json";

    private static JsonObject vectors;

    private Context before;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                .getAsJsonObject();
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

    private static JsonArray family(final String name)
    {
        final JsonArray a = vectors.getAsJsonArray(name);
        assertTrue(name + " has cases", a.size() > 0);
        return a;
    }

    /** The phones' reader of a group text as every shipped client has it. */
    private static GroupMentionHelper.ParsedGroupText readToday(final String text)
    {
        return GroupMentionHelper.withMentions(MessageReplyHelper.parseAfterBlock(text));
    }

    /** The reply head of a text as the readers of today take it. */
    private static MessageReplyHelper.ReplyMeta replyToday(final String text)
    {
        return MessageReplyHelper.parseAfterBlock(text).reply;
    }

    @Test
    public void an_older_client_shows_the_words_of_a_topic_and_reads_its_mentions()
    {
        int seen = 0;
        for (final JsonElement one : family("oldView"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final String text = c.get("text").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            assertEquals(id + ": never read as a reply", expect.get("reply").getAsBoolean(), replyToday(text) != null);
            final GroupMentionHelper.ParsedGroupText parsed = readToday(text);
            assertNull(id + ": no reply", parsed.reply);
            if (expect.get("unknownFormat").getAsBoolean())
            {
                // Nothing after the markup: readableBody puts the sentence of air_message_unknown_format there.
                assertEquals(id + ": markup with nothing after it", "",
                             MessageReplyHelper.textAfterUnknownMarkup(text));
                assertEquals(id + ": the sentence for it", "#" + R.string.air_message_unknown_format,
                             parsed.bodyText);
                assertEquals(id, "", expect.get("words").getAsString());
                assertEquals(id, 0, expect.getAsJsonArray("mentions").size());
                assertTrue(id, parsed.mentions.isEmpty());
                seen++;
                continue;
            }
            assertEquals(id + ": the words", expect.get("words").getAsString(), parsed.bodyText);
            final List<String> mentions = new ArrayList<>();
            for (final GroupMentionHelper.MentionEntry entry : parsed.mentions)
            {
                mentions.add(entry.pubkey.toUpperCase(Locale.ROOT));
            }
            final List<String> expected = new ArrayList<>();
            for (final JsonElement key : expect.getAsJsonArray("mentions"))
            {
                expected.add(key.getAsString().toUpperCase(Locale.ROOT));
            }
            assertEquals(id + ": the mentions", expected, mentions);
            seen++;
        }
        assertEquals(family("oldView").size(), seen);
    }

    @Test
    public void an_older_client_takes_the_file_of_a_topic_for_the_file_it_is()
    {
        for (final JsonElement one : family("fileIds"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final String hex = c.get("hex").getAsString();
            final JsonObject today = c.getAsJsonObject("expect").getAsJsonObject("today");
            final String kind = today.get("kind").getAsString();
            final MediaAlbum.Tag album = MediaAlbum.readTag(hex, MediaAlbum.Where.FILE);
            final ForwardLine.Tag forward = ForwardLine.read(hex);
            final VideoMessages.Tag circle = VideoMessages.readTag(hex);
            switch (kind)
            {
                case "ordinary":
                    assertNull(id + ": no album", album);
                    assertEquals(id + ": no forward", "none", forward.kind);
                    assertNull(id + ": no circle", circle);
                    break;
                case "album":
                    assertNotNull(id + ": an album item", album);
                    assertTrue(id, today.get("album").getAsString().equalsIgnoreCase(album.albumId));
                    assertEquals(id, today.get("index").getAsInt(), album.index);
                    assertEquals(id, today.get("count").getAsInt(), album.count);
                    assertEquals(id, today.get("videos").getAsInt(), album.videos);
                    assertEquals(id, today.get("caption").getAsBoolean(), album.hasCaption);
                    assertEquals(id, "album", forward.kind);
                    assertEquals(id + ": forwarded", today.get("forwarded").getAsBoolean(), forward.forwarded);
                    assertNull(id, circle);
                    break;
                case "forward":
                    assertNull(id, album);
                    assertEquals(id, "forward", forward.kind);
                    assertTrue(id, today.get("forward").getAsString().equalsIgnoreCase(forward.forwardId));
                    assertEquals(id, today.get("index").getAsInt(), forward.index);
                    assertNull(id, circle);
                    break;
                case "circle":
                    assertNull(id, album);
                    assertNotNull(id + ": a circle", circle);
                    assertEquals(id, today.get("lengthMs").getAsInt(), circle.durationMs);
                    assertEquals(id, today.get("side").getAsInt(), circle.side);
                    assertEquals(id, "circle", forward.kind);
                    assertEquals(id + ": forwarded", today.get("forwarded").getAsBoolean(), forward.forwarded);
                    if (today.get("forwarded").getAsBoolean())
                    {
                        assertTrue(id, today.get("forward").getAsString().equalsIgnoreCase(forward.forwardId));
                    }
                    break;
                default:
                    throw new AssertionError(id + ": a kind of today this test does not know: " + kind);
            }
        }
    }
}
