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
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): the line under a chat's name when the message it shows is a
 * photo, a video, a voice message or an album, against the cases the clients share, read from the repository
 * (tools/chatlist-line/caption_vectors.json), never from a copy: the glyph of its kind, the member before it in a
 * group, the caption the conversation shows with it, its words, and what a screen reader hears of them
 * (ChatListMediaLine, AirRowPreview). The logs are built as ReplyCaptionTest builds those of tools/replies.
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
    }

    @After
    public void tearDown()
    {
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

    private static JsonObject vectors() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }
}
