package com.zoffcc.applications.trifa;

import android.content.Context;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.trifa.AirModel.PreviewMedia;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): the line under a chat's name when the message it shows is a
 * photo, a video, a voice message or an album, against the cases the clients share, read from the repository
 * (tools/chatlist-line/caption_vectors.json), never from a copy: the glyph of its kind, the member before it in a
 * group, the caption the conversation shows with it, its words, and what a screen reader hears of them
 * (ChatListMediaLine, AirRowPreview). The logs are built as ReplyCaptionTest builds those of tools/replies. And what
 * the list reads for a line (task 48, PWR-03): a line of words reads nothing past the first read of its newest, and
 * an album past that read, when it was full, is read once more by the same index.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {NamesIncomingBypassTest.Tox.class})
public class ChatListCaptionLineTest
{
    private static final String VECTORS = "../../../tools/chatlist-line/caption_vectors.json";
    private static final long T0 = 1_795_000_000_000L; // 2026-11-18, milliseconds, as in ReplyCaptionTest
    private static final String A = key("A1");
    private static final String B = key("B2");
    /** The kit's glyphs a line draws (rule 9), by their names in design/system/icons. */
    private static final String[] GLYPHS = {"image", "video", "mic", "images"};
    /** A video message's id: 3.4 s long, at the side a circle is recorded at (VideoMessages.writeTag). */
    private static final String CIRCLE_TAG = VideoMessages.writeTagHex(3_400L, VideoMessages.SIDE_PX, new byte[20]);
    /** The size a person offered their video message at, as the words of a file of theirs keep it. */
    private static final long CIRCLE_BYTES = 40_000L;
    /** A topic of the group (ForumTopicRules.isTopicId). */
    private static final String TOPIC = "91afa260d5159acd";

    private Context context;
    private String gid;
    private String savedToxId;
    private String savedName;

    @Before
    public void setUp()
    {
        context = ChatListLineTest.appWords();
        TrifaToxService.orma = new InMemoryOrma();
        savedToxId = TRIFAGlobals.global_my_toxid;
        savedName = TRIFAGlobals.global_my_name;
        TRIFAGlobals.global_my_toxid = ReplyCaptionTest.ME + "000000000000";
        TRIFAGlobals.global_my_name = "Self";
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x6D);
        NamesIncomingBypassTest.Tox.reset(109L, chatId);
        NamesIncomingBypassTest.Tox.member(3L, A, "Member A");
        NamesIncomingBypassTest.Tox.member(4L, B, "Member B");
        gid = HelperGroup.tox_group_by_groupnum__wrapper(109L);
        ChatListUiHelper.invalidate_group_last_message(gid);
    }

    @After
    public void tearDown()
    {
        ChatListUiHelper.invalidate_group_last_message(gid);
        TrifaToxService.orma = null;
        TRIFAGlobals.global_my_toxid = savedToxId;
        TRIFAGlobals.global_my_name = savedName;
        NamesIncomingBypassTest.Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void the_head_of_the_vectors_is_the_lines() throws Exception
    {
        final JsonObject vectors = vectors();
        assertEquals("docs/CHATLIST-LINE.md", vectors.get("contract").getAsString());
        assertEquals(5, vectors.get("section").getAsInt());
        assertEquals(1, vectors.get("version").getAsInt());
        // Rule 10: the while of a caption is the conversation's.
        assertEquals(ChatCaptionHelper.CAPTION_WINDOW_MS, vectors.get("captionMs").getAsLong());
        assertEquals(MediaAlbum.CAPTION_WINDOW_MS, vectors.get("captionMs").getAsLong());
        // Rule 9: the kit's glyph of each kind, and an album's own whatever it holds.
        final JsonObject glyphs = vectors.getAsJsonObject("glyphs");
        assertEquals(4, glyphs.size());
        assertEquals(drawable(glyphs.get("photo").getAsString()), AirRowPreview.glyphOf(PreviewMedia.PHOTO));
        assertEquals(drawable(glyphs.get("video").getAsString()), AirRowPreview.glyphOf(PreviewMedia.VIDEO));
        assertEquals(drawable(glyphs.get("voice").getAsString()), AirRowPreview.glyphOf(PreviewMedia.VOICE));
        assertEquals(drawable(glyphs.get("album").getAsString()), AirRowPreview.glyphOf(PreviewMedia.ALBUM));
        // Rule 12: the kind and the words as a label and what it labels (docs/SPOKEN.md section 1), no string of its
        // own.
        assertEquals(vectors.get("spokenFormat").getAsString(),
                     GroupRelayedHistoryTest.AppStrings.value("air_spoken_label_format"));
        assertEquals(": ", SpokenJoin.of(context).label);
    }

    @Test
    public void every_case_of_the_vectors() throws Exception
    {
        final JsonArray cases = vectors().getAsJsonArray("cases");
        assertEquals(46, cases.size());
        final List<String> wrong = new ArrayList<>();
        int number = 0;
        for (final JsonElement e : cases)
        {
            number++;
            final JsonObject one = e.getAsJsonObject();
            final JsonObject line = one.getAsJsonObject("line");
            // JSON's null words: the line is the row's own, as before section 5; only its glyph and caption are
            // asked.
            final boolean own = line.get("words").isJsonNull();
            final String expected = expected(line, own);
            // The same line whichever order its messages are read in: the conversation's, and newest first, as the
            // list reads them (AirRepository.lineLog, ChatListUiHelper.group_last_log, ForumTopicScreens.placeLog).
            for (final boolean newestFirst : new boolean[]{false, true})
            {
                final String got = got(lineOf(one, newestFirst), own);
                if (!expected.equals(got))
                {
                    wrong.add(number + (newestFirst ? " (newest first)" : "") + ". " + one.get("says").getAsString()
                              + "\n    expected " + expected + "\n    got      " + got);
                }
            }
        }
        assertEquals("the cases whose line differs:\n" + String.join("\n", wrong), 0, wrong.size());
    }

    // ---- what the list reads for a line (task 48, PWR-03) ----

    /**
     * The line of a person's words reads nothing past their last: the newest two come with it, by the read of the
     * time they were sent (AirRepository.lastDirectMessage), and say no picture stands beside it (lineLog).
     */
    @Test
    public void a_persons_line_of_words_reads_nothing_past_their_last()
    {
        final InMemoryOrma db = (InMemoryOrma) TrifaToxService.orma;
        db.insertIntoMessage(directRow(caseRow(1, "text", "me", 0L, "Hello"), false));
        db.insertIntoMessage(directRow(caseRow(2, "text", "A", 10_000L, "Hi"), false));
        db.insertIntoMessage(directRow(caseRow(3, "text", "A", 20_000L, "See you at four"), false));
        final List<Message> near = new ArrayList<>();
        final Message last = AirRepository.lastDirectMessage(A, near);
        assertEquals(3L, last.id);
        assertEquals("[3, 2]", ids(near));
        // Its two reads, by the time sent and by the time come (task 48), as before.
        assertEquals(db.messageReads.toString(), 2, db.messageReads.size());
        db.messageReads.clear();
        assertEquals("[3, 2]", ids(AirRepository.lineLog(A, last, near)));
        assertEquals(db.messageReads.toString(), 0, db.messageReads.size());
    }

    /**
     * A person's photo and its caption: the line reads the newest ChatListMediaLine.LOOK around them, once, and says
     * the caption after the glyph of a photo.
     */
    @Test
    public void a_persons_caption_reads_the_newest_around_it_once() throws Exception
    {
        final InMemoryOrma db = (InMemoryOrma) TrifaToxService.orma;
        db.insertIntoMessage(directRow(caseRow(1, "text", "me", 0L, "Hello"), false));
        db.insertIntoMessage(directRow(caseRow(2, "photo", "A", 10_000L, null), false));
        db.insertIntoMessage(directRow(caseRow(3, "text", "A", 11_000L, ReplyCaptionTest.SEA), false));
        final List<Message> near = new ArrayList<>();
        final Message last = AirRepository.lastDirectMessage(A, near);
        assertEquals("[3, 2]", ids(near));
        db.messageReads.clear();
        final List<Message> log = AirRepository.lineLog(A, last, near);
        assertEquals(db.messageReads.toString(), 1, db.messageReads.size());
        assertEquals("[3, 2, 1]", ids(log));
        assertEquals(captionLine("image", null, 3, "Photo: "),
                     got(ChatListMediaLine.direct(context, log, last), false));
    }

    /**
     * A group's album of the most items, its caption and another member's texts between them reach past the first
     * read of its newest, which was full, and its newest is an item of the album: the newest ChatListMediaLine.LOOK
     * are read for its line, once, by the same index (ChatListUiHelper.group_last_log).
     */
    @Test
    public void a_groups_album_past_its_first_read_is_read_to_its_caption() throws Exception
    {
        final InMemoryOrma db = (InMemoryOrma) TrifaToxService.orma;
        insert(db, bigAlbum(null));
        ChatListUiHelper.invalidate_group_last_message(gid);
        db.groupMessageReads.clear();
        final GroupMessage last = ChatListUiHelper.group_last_message(gid);
        assertEquals(23L, last.id);
        final List<String> reads = new ArrayList<>(db.groupMessageReads);
        assertEquals(reads.toString(), 2, reads.size());
        assertTrue(reads.toString(), reads.get(0).endsWith("| limit 20"));
        assertTrue(reads.toString(), reads.get(1).endsWith("| limit " + ChatListMediaLine.LOOK));
        assertEquals(albumLine(2), got(ChatListMediaLine.group(context, ChatListUiHelper.group_last_log(gid), last),
                                       false));
    }

    /**
     * A group's line reads past the first read of its newest only for an item of an album, and only when that read
     * was full: not for twenty-five texts, nor for a photo after them, nor for an album whose group holds fewer
     * messages than that read takes.
     */
    @Test
    public void a_groups_line_reads_past_its_first_read_only_for_an_item_of_an_album()
    {
        final List<JsonObject> texts = new ArrayList<>();
        for (int i = 1; i <= 25; i++)
        {
            texts.add(caseRow(i, "text", (i % 2 == 0) ? "A" : "B", 1_000L * i, "Words " + i));
        }
        final List<JsonObject> photo = new ArrayList<>(texts);
        photo.add(caseRow(26, "photo", "A", 30_000L, null));
        final List<JsonObject> few = Arrays.asList(caseRow(1, "text", "B", 0L, "Hello"), item(2, 0, 2, 1_000L),
                                                   item(3, 1, 2, 1_100L));
        for (final List<JsonObject> rows : List.of(texts, photo, few))
        {
            final InMemoryOrma db = new InMemoryOrma();
            TrifaToxService.orma = db;
            for (final JsonObject r : rows)
            {
                db.insertIntoGroupMessage(groupRow(r));
            }
            ChatListUiHelper.invalidate_group_last_message(gid);
            assertEquals(rows.size(), ChatListUiHelper.group_last_message(gid).id);
            assertEquals(rows.size() + " rows: " + db.groupMessageReads, 1, db.groupMessageReads.size());
        }
    }

    /**
     * A group's caption, the last after an album of the most items and another member's texts: the item it follows
     * stands 0 to 5 s before it, among the first twenty read, and its line says it after the album's glyph with no
     * more read.
     */
    @Test
    public void a_groups_caption_after_its_album_is_read_with_its_newest() throws Exception
    {
        final InMemoryOrma db = (InMemoryOrma) TrifaToxService.orma;
        for (int i = 0; i < MediaAlbum.MAX_COUNT; i++)
        {
            db.insertIntoGroupMessage(groupRow(item(1 + i, i, MediaAlbum.MAX_COUNT, 100L * i)));
        }
        db.insertIntoGroupMessage(groupRow(caseRow(21, "text", "B", 1_950L, "Beautiful")));
        db.insertIntoGroupMessage(groupRow(caseRow(22, "text", "B", 1_975L, "Where is it?")));
        db.insertIntoGroupMessage(groupRow(caseRow(23, "text", "A", 2_000L, ReplyCaptionTest.SEA)));
        ChatListUiHelper.invalidate_group_last_message(gid);
        db.groupMessageReads.clear();
        final GroupMessage last = ChatListUiHelper.group_last_message(gid);
        assertEquals(23L, last.id);
        assertEquals(db.groupMessageReads.toString(), 1, db.groupMessageReads.size());
        assertEquals(albumLine(23), got(ChatListMediaLine.group(context, ChatListUiHelper.group_last_log(gid), last),
                                        false));
    }

    /**
     * A group whose newest twenty are of a member hidden here reads on past them, as before: the album of a member
     * shown, its newest an item of it, takes its caption from that read, and nothing more is read for its line.
     */
    @Test
    public void a_groups_album_past_a_run_of_a_hidden_member_takes_its_caption_from_the_read_on() throws Exception
    {
        final String[] stored = {null};
        GroupHiddenMembers.useStoreForTest(new GroupHiddenMembers.Store()
        {
            @Override
            public String read()
            {
                return stored[0];
            }

            @Override
            public void write(final String value)
            {
                stored[0] = value;
            }
        });
        try
        {
            assertTrue(GroupHiddenMembers.setHidden(gid, B, true));
            final InMemoryOrma db = (InMemoryOrma) TrifaToxService.orma;
            // A's album of three: the item its caption follows, the caption, its other items; then B's run.
            db.insertIntoGroupMessage(groupRow(item(1, 2, 3, 0L)));
            db.insertIntoGroupMessage(groupRow(caseRow(2, "text", "A", 1_000L, ReplyCaptionTest.SEA)));
            db.insertIntoGroupMessage(groupRow(item(3, 0, 3, 2_000L)));
            db.insertIntoGroupMessage(groupRow(item(4, 1, 3, 2_100L)));
            for (int i = 0; i < ChatListMediaLine.LOOK + 3; i++)
            {
                db.insertIntoGroupMessage(groupRow(caseRow(5 + i, "text", "B", 3_000L + 1_000L * i, "Words " + i)));
            }
            ChatListUiHelper.invalidate_group_last_message(gid);
            db.groupMessageReads.clear();
            final GroupMessage last = ChatListUiHelper.group_last_message(gid);
            assertEquals(4L, last.id);
            final List<String> reads = new ArrayList<>(db.groupMessageReads);
            assertEquals(reads.toString(), 2, reads.size());
            assertTrue(reads.toString(), reads.get(1).endsWith("| limit 1000"));
            assertEquals(captionLine("images", "A", 2, "Album: 3 photos: "),
                         got(ChatListMediaLine.group(context, ChatListUiHelper.group_last_log(gid), last), false));
        }
        finally
        {
            GroupHiddenMembers.useStoreForTest(null);
        }
    }

    /**
     * A topic's album of the most items, its caption and another member's texts between them: the rows the topic's
     * newest was read from were full and it is an item of the album, so its line reads the newest
     * ChatListMediaLine.LOOK of the topic, once (ForumTopicScreens.placeLog).
     */
    @Test
    public void a_topics_album_past_its_first_read_is_read_to_its_caption() throws Exception
    {
        final InMemoryOrma db = (InMemoryOrma) TrifaToxService.orma;
        insert(db, bigAlbum(TOPIC));
        final List<GroupMessage> firstRead = new ArrayList<>();
        final GroupMessage last = ForumTopicScreens.newestOfTopic(gid, TOPIC, Collections.emptySet(), firstRead);
        assertEquals(23L, last.id);
        assertEquals(ForumTopicScreens.NEWEST_READ, firstRead.size());
        db.groupMessageReads.clear();
        final List<GroupMessage> log = ForumTopicScreens.placeLog(gid, TOPIC, Collections.emptySet(), last,
                                                                  firstRead);
        final List<String> reads = new ArrayList<>(db.groupMessageReads);
        assertEquals(reads.toString(), 1, reads.size());
        assertTrue(reads.get(0), reads.get(0).contains("forum_topic=" + TOPIC)
                                 && reads.get(0).endsWith("| limit " + ChatListMediaLine.LOOK));
        assertEquals(albumLine(2), got(ChatListMediaLine.group(context, log, last), false));
    }

    /**
     * General's newest is the group's: its line takes General's rows among those the group's newest was read with,
     * its album's caption among them, with no read of its own; the words of member A in a topic between an item of
     * its album and its caption are no caption of it there.
     */
    @Test
    public void generals_album_is_read_with_the_groups_newest() throws Exception
    {
        final InMemoryOrma db = (InMemoryOrma) TrifaToxService.orma;
        insert(db, bigAlbum(null));
        final GroupMessage inTopic = groupRow(caseRow(24, "text", "A", 500L, "In the lesson"));
        inTopic.forum_topic = TOPIC;
        db.insertIntoGroupMessage(inTopic);
        ChatListUiHelper.invalidate_group_last_message(gid);
        final List<GroupMessage> firstRead = new ArrayList<>();
        final GroupMessage last = ForumTopicScreens.newestOfGeneral(gid, Collections.emptySet(), firstRead);
        assertEquals(23L, last.id);
        assertTrue(ids(firstRead), firstRead.isEmpty());
        db.groupMessageReads.clear();
        final List<GroupMessage> log = ForumTopicScreens.placeLog(gid, null, Collections.emptySet(), last,
                                                                  firstRead);
        for (final String read : new ArrayList<>(db.groupMessageReads))
        {
            assertFalse(read, read.contains("forum_topic"));
        }
        assertEquals(albumLine(2), got(ChatListMediaLine.group(context, log, last), false));
    }

    /**
     * The group's newest stands in a topic: General's line reads General's own rows from their newest on and, as
     * that read was full and its newest is an item of an album, its newest ChatListMediaLine.LOOK, once.
     */
    @Test
    public void generals_own_album_is_read_to_its_caption_when_the_groups_newest_is_in_a_topic() throws Exception
    {
        final InMemoryOrma db = (InMemoryOrma) TrifaToxService.orma;
        insert(db, bigAlbum(null));
        final GroupMessage inTopic = groupRow(caseRow(24, "text", "B", 9_000L, "In the lesson"));
        inTopic.forum_topic = TOPIC;
        db.insertIntoGroupMessage(inTopic);
        ChatListUiHelper.invalidate_group_last_message(gid);
        final List<GroupMessage> firstRead = new ArrayList<>();
        final GroupMessage last = ForumTopicScreens.newestOfGeneral(gid, Collections.emptySet(), firstRead);
        assertEquals(23L, last.id);
        assertEquals(ForumTopicScreens.NEWEST_READ, firstRead.size());
        db.groupMessageReads.clear();
        final List<GroupMessage> log = ForumTopicScreens.placeLog(gid, null, Collections.emptySet(), last,
                                                                  firstRead);
        final List<String> reads = new ArrayList<>(db.groupMessageReads);
        assertEquals(reads.toString(), 1, reads.size());
        assertTrue(reads.get(0), reads.get(0).contains("forum_topic IS NULL")
                                 && reads.get(0).endsWith("| limit " + ChatListMediaLine.LOOK));
        assertEquals(albumLine(2), got(ChatListMediaLine.group(context, log, last), false));
    }

    /**
     * The line of a place reads nothing past the rows its newest was read from unless that read was full and its
     * newest is an item of an album: not for a topic of words, nor for General's own words when the group's newest
     * stands in a topic, nor for an album in a topic of a few messages.
     */
    @Test
    public void a_places_line_reads_past_its_first_read_only_for_an_item_of_an_album()
    {
        final InMemoryOrma db = (InMemoryOrma) TrifaToxService.orma;
        // General's words (rows 1 to 25), then the topic's, each half a second after General's (rows 26 to 50); then
        // a text and an album of two in another topic (rows 51 to 53).
        for (final String topic : new String[]{null, TOPIC})
        {
            for (int i = 1; i <= 25; i++)
            {
                final GroupMessage m = groupRow(caseRow((topic == null) ? i : 25 + i, "text",
                                                        (i % 2 == 0) ? "A" : "B",
                                                        1_000L * i + ((topic == null) ? 0L : 500L), "Words " + i));
                m.forum_topic = topic;
                db.insertIntoGroupMessage(m);
            }
        }
        final String fewTopic = "71ff5caae09d3612";
        for (final JsonObject r : Arrays.asList(caseRow(51, "text", "B", 100L, "Hello"), item(52, 0, 2, 200L),
                                                item(53, 1, 2, 300L)))
        {
            final GroupMessage m = groupRow(r);
            m.forum_topic = fewTopic;
            db.insertIntoGroupMessage(m);
        }
        ChatListUiHelper.invalidate_group_last_message(gid);
        for (final String topic : new String[]{TOPIC, null, fewTopic})
        {
            final List<GroupMessage> firstRead = new ArrayList<>();
            final GroupMessage last = (topic == null)
                                      ? ForumTopicScreens.newestOfGeneral(gid, Collections.emptySet(), firstRead)
                                      : ForumTopicScreens.newestOfTopic(gid, topic, Collections.emptySet(),
                                                                        firstRead);
            assertEquals(topic, (topic == null) ? 25L : TOPIC.equals(topic) ? 50L : 53L, last.id);
            db.groupMessageReads.clear();
            final List<GroupMessage> log = ForumTopicScreens.placeLog(gid, topic, Collections.emptySet(), last,
                                                                      firstRead);
            assertEquals(topic + ": " + db.groupMessageReads, 0, db.groupMessageReads.size());
            assertEquals(topic + ": " + ids(log), fewTopic.equals(topic) ? 3 : ForumTopicScreens.NEWEST_READ,
                         log.size());
        }
    }

    // ---- the line of a case ----

    private ChatListMediaLine.Line lineOf(final JsonObject one, final boolean newestFirst)
    {
        final JsonArray log = one.getAsJsonArray("log");
        if (one.get("group").getAsBoolean())
        {
            final List<GroupMessage> rows = new ArrayList<>();
            for (final JsonElement r : log)
            {
                rows.add(groupRow(r.getAsJsonObject()));
            }
            return ChatListMediaLine.group(context, read(rows, newestFirst), rows.get(rows.size() - 1));
        }
        final boolean saved = one.get("saved").getAsBoolean();
        final List<Message> rows = new ArrayList<>();
        for (final JsonElement r : log)
        {
            rows.add(directRow(r.getAsJsonObject(), saved));
        }
        return ChatListMediaLine.direct(context, read(rows, newestFirst), rows.get(rows.size() - 1));
    }

    /** The rows of a log as the line is given them: in the order of the log, or newest first. */
    private static <T> List<T> read(final List<T> rows, final boolean newestFirst)
    {
        final List<T> read = new ArrayList<>(rows);
        if (newestFirst)
        {
            Collections.reverse(read);
        }
        return read;
    }

    private static String expected(final JsonObject line, final boolean own)
    {
        final String glyph = line.get("glyph").isJsonNull() ? "none" : line.get("glyph").getAsString();
        final String caption = line.get("caption").isJsonNull() ? "none" : line.get("caption").getAsString();
        if (own)
        {
            return "glyph " + glyph + ", caption " + caption;
        }
        final String author = line.get("author").isJsonNull() ? "" : nameOf(line.get("author").getAsString());
        return "glyph " + glyph + ", author [" + author + "], caption " + caption + ", words ["
               + line.get("words").getAsString() + "], spoken [" + line.get("spoken").getAsString() + "]";
    }

    private String got(final ChatListMediaLine.Line line, final boolean own) throws Exception
    {
        final String glyph = glyphName(AirRowPreview.glyphOf(line.preview.media));
        final String caption = (line.caption == null) ? "none" : Long.toString(MediaAlbumUi.idOf(line.caption));
        if (own)
        {
            return "glyph " + glyph + ", caption " + caption;
        }
        return "glyph " + glyph + ", author [" + line.preview.author + "], caption " + caption + ", words ["
               + line.preview.text + "], spoken [" + spoken(line.preview) + "]";
    }

    /** What TalkBack hears of the line in the row's one sentence, after the member as before (AirRowPreview). */
    private String spoken(final ChatListUiHelper.Preview preview)
    {
        final AirModel.Entry row = new AirModel.Entry("f:" + A, AirModel.EntryKind.DIRECT, "Member A",
                                                      AirModel.Reach.LOCAL, preview.text,
                                                      AirModel.PreviewStyle.MESSAGE, null, "", 0L, 0, 0, false, null,
                                                      0);
        return AirRowPreview.spoken(context, row.withPreview("", preview.media, preview.kind));
    }

    private static int drawable(final String glyph) throws Exception
    {
        return R.drawable.class.getField("kq_ic_" + glyph).getInt(null);
    }

    private static String glyphName(final int drawable) throws Exception
    {
        if (drawable == 0)
        {
            return "none";
        }
        for (final String glyph : GLYPHS)
        {
            if (drawable(glyph) == drawable)
            {
                return glyph;
            }
        }
        return "drawable " + drawable;
    }

    // ---- rows, as ReplyCaptionTest builds them, with the kinds of section 5 ----

    private static Message directRow(final JsonObject row, final boolean saved)
    {
        final String kind = row.get("kind").getAsString();
        final long id = number(row, "row");
        final String author = row.get("author").getAsString();
        final long ms = number(row, "ms");
        final boolean text = isText(kind);
        final Message m = text ? ReplyCaptionTest.directText(id, author, ms, row.get("words").getAsString())
                               : ReplyCaptionTest.directFile(id, author, ms, fileName(row));
        if (!text)
        {
            // Where the file is kept, under its name: the list names a picture by the type of its name.
            m.filename_fullpath = "content://khandaq/" + id + "/" + fileName(row);
        }
        if ("circle".equals(kind))
        {
            // A video message of theirs: its id, and its name and size as the words of a file of theirs keep them.
            m.ft_id_anchor_hex = CIRCLE_TAG;
            m.text = fileName(row) + "\n" + CIRCLE_BYTES + " bytes";
        }
        if (saved)
        {
            m.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        }
        // A person's text that came after the second it says, as their phone stores it.
        if (row.has("arrived"))
        {
            m.rcvd_timestamp = T0 + number(row, "arrived");
        }
        if (row.has("album"))
        {
            if (text)
            {
                m.msg_idv3_hash = tagOf(row);
            }
            else
            {
                m.ft_id_anchor_hex = tagOf(row);
            }
        }
        return m;
    }

    private GroupMessage groupRow(final JsonObject row)
    {
        final String kind = row.get("kind").getAsString();
        final long id = number(row, "row");
        final String author = row.get("author").getAsString();
        final boolean text = isText(kind);
        final GroupMessage m = new GroupMessage();
        m.id = id;
        m.group_identifier = gid;
        m.tox_group_peer_pubkey = keyOf(author);
        m.direction = "me".equals(author) ? 1 : 0;
        m.TRIFA_MESSAGE_TYPE = text ? TRIFA_MSG_TYPE_TEXT.value : TRIFA_MSG_FILE.value;
        m.sent_timestamp = T0 + number(row, "ms");
        m.rcvd_timestamp = T0 + (row.has("arrived") ? number(row, "arrived") : number(row, "ms"));
        m.text = text ? row.get("words").getAsString() : fileName(row);
        if (!text)
        {
            m.file_name = fileName(row);
            m.filename_fullpath = "content://khandaq/" + id + "/" + fileName(row);
        }
        if (!row.get("confirmed").getAsBoolean())
        {
            m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
        }
        if (row.has("album") && !text)
        {
            m.msg_id_hash = tagOf(row);
        }
        m.private_message = (row.has("private") && row.get("private").getAsBoolean()) ? 1 : 0;
        return m;
    }

    /** A text, or a place, which travels as a text. */
    private static boolean isText(final String kind)
    {
        return "text".equals(kind) || "place".equals(kind);
    }

    private static String fileName(final JsonObject row)
    {
        if (row.has("name"))
        {
            return row.get("name").getAsString();
        }
        final long id = number(row, "row");
        switch (row.get("kind").getAsString())
        {
            case "photo":
                return "photo" + id + ".jpg";
            case "video":
                return "clip" + id + ".mp4";
            case "voice":
                return "voice" + id + ".file.m4a";
            case "circle":
                return "circle_1a2b3c4d.mp4";
            default:
                return "report" + id + ".pdf";
        }
    }

    /** The id of an item or of the caption of an album, as ReplyCaptionTest writes it, with its videos. */
    private static String tagOf(final JsonObject row)
    {
        final JsonObject album = row.getAsJsonObject("album");
        final String id = String.format(Locale.ROOT, "%016x", 0x0123456789abcdefL + number(album, "of"));
        return MediaAlbumTest.item(id, (int) number(album, "index"), (int) number(album, "count"),
                                   (int) number(album, "videos"), album.get("caption").getAsBoolean());
    }

    private static String keyOf(final String author)
    {
        switch (author)
        {
            case "me":
                return ReplyCaptionTest.ME;
            case "A":
                return A;
            default:
                return B;
        }
    }

    /** The name of a member of the case as the group gives it (setUp). */
    private static String nameOf(final String author)
    {
        return "A".equals(author) ? "Member A" : "Member B";
    }

    private static String key(final String pair)
    {
        final StringBuilder key = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            key.append(pair);
        }
        return key.toString();
    }

    private static long number(final JsonObject from, final String name)
    {
        return from.get(name).getAsLong();
    }

    // ---- rows of the reads ----

    /** A row as a case writes it: its number, kind, author and millisecond; the words of a text, null for a file. */
    private static JsonObject caseRow(final long row, final String kind, final String author, final long ms,
                                      final String words)
    {
        final JsonObject r = new JsonObject();
        r.addProperty("row", row);
        r.addProperty("kind", kind);
        r.addProperty("author", author);
        r.addProperty("confirmed", true);
        r.addProperty("ms", ms);
        if (words != null)
        {
            r.addProperty("words", words);
        }
        return r;
    }

    /** A photo of member A, item {@code index} of an album of {@code count} that says it has a caption (rule 11). */
    private static JsonObject item(final long row, final int index, final int count, final long ms)
    {
        final JsonObject album = new JsonObject();
        album.addProperty("index", index);
        album.addProperty("count", count);
        album.addProperty("of", 1);
        album.addProperty("caption", true);
        album.addProperty("videos", 0);
        final JsonObject r = caseRow(row, "photo", "A", ms, null);
        r.add("album", album);
        return r;
    }

    /**
     * The album of the most items of member A and its caption, with two texts of member B between them, in
     * {@code topic} (null for General): the item its caption follows came first (row 1), the caption a second after
     * it (row 2), the texts of member B after that (rows 3 and 4), the other items of the album last (rows 5 to 23).
     * The newest twenty hold neither that item nor the caption.
     */
    private List<GroupMessage> bigAlbum(final String topic)
    {
        final List<JsonObject> rows = new ArrayList<>();
        rows.add(item(1, MediaAlbum.MAX_COUNT - 1, MediaAlbum.MAX_COUNT, 0L));
        rows.add(caseRow(2, "text", "A", 1_000L, ReplyCaptionTest.SEA));
        rows.add(caseRow(3, "text", "B", 1_500L, "Beautiful"));
        rows.add(caseRow(4, "text", "B", 2_000L, "Where is it?"));
        for (int i = 0; i < MediaAlbum.MAX_COUNT - 1; i++)
        {
            rows.add(item(5 + i, i, MediaAlbum.MAX_COUNT, 3_000L + 100L * i));
        }
        final List<GroupMessage> log = new ArrayList<>();
        for (final JsonObject r : rows)
        {
            final GroupMessage m = groupRow(r);
            m.forum_topic = topic;
            log.add(m);
        }
        return log;
    }

    /** Stores {@code rows} in their order, which numbers them as they are numbered (InMemoryOrma). */
    private static void insert(final InMemoryOrma db, final List<GroupMessage> rows)
    {
        for (final GroupMessage m : rows)
        {
            db.insertIntoGroupMessage(m);
        }
    }

    /** The line of the album of the most items of member A (bigAlbum) whose caption is row {@code caption}. */
    private static String albumLine(final long caption)
    {
        return captionLine("images", "A", caption, "Album: " + MediaAlbum.MAX_COUNT + " photos: ");
    }

    /**
     * The line of a picture or an album whose caption, row {@code caption}, says ReplyCaptionTest.SEA, as a case
     * writes it: what a screen reader hears is {@code kind} before the words.
     */
    private static String captionLine(final String glyph, final String author, final long caption, final String kind)
    {
        final JsonObject line = new JsonObject();
        line.addProperty("glyph", glyph);
        line.addProperty("author", author);
        line.addProperty("caption", caption);
        line.addProperty("words", ReplyCaptionTest.SEA);
        line.addProperty("spoken", kind + ReplyCaptionTest.SEA);
        return expected(line, false);
    }

    /** The ids of {@code rows}, in their order. */
    private static String ids(final List<?> rows)
    {
        final List<Long> ids = new ArrayList<>();
        for (final Object row : rows)
        {
            ids.add(MediaAlbumUi.idOf(row));
        }
        return ids.toString();
    }

    private static JsonObject vectors() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }
}
