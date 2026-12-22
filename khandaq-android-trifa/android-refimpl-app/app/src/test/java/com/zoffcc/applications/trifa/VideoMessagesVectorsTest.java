package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 26): the port of tools/video-messages/video_messages.py against every vector of
 * video_message_vectors.json (docs/VIDEO-MESSAGES.md section 9), read from the repository, never from a copy.
 */
public class VideoMessagesVectorsTest
{
    private static final String VECTORS = "../../../tools/video-messages/video_message_vectors.json";

    private static JsonObject vectors;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
    }

    @Test
    public void the_limits_are_the_contracts_in_one_place()
    {
        final JsonObject l = vectors.getAsJsonObject("limits");
        assertEquals(l.get("min-ms").getAsLong(), VideoMessages.MIN_MS);
        assertEquals(l.get("max-ms").getAsLong(), VideoMessages.MAX_MS);
        assertEquals(l.get("side-px").getAsInt(), VideoMessages.SIDE_PX);
        assertEquals(l.get("fps").getAsInt(), VideoMessages.FPS);
        assertEquals(l.get("video-kbps").getAsInt(), VideoMessages.VIDEO_KBPS);
        assertEquals(l.get("video-max-kbps").getAsInt(), VideoMessages.VIDEO_MAX_KBPS);
        assertEquals(l.get("audio-kbps").getAsInt(), VideoMessages.AUDIO_KBPS);
        assertEquals(l.get("cap-bytes").getAsLong(), VideoMessages.CAP_BYTES);
        assertEquals(l.get("retry-video-kbps").getAsInt(), VideoMessages.RETRY_VIDEO_KBPS);
        assertEquals(l.get("tag-side-min").getAsInt(), VideoMessages.TAG_SIDE_MIN);
        assertEquals(l.get("tag-side-max").getAsInt(), VideoMessages.TAG_SIDE_MAX);
        assertEquals(l.get("magic").getAsString() + String.format("%02X", l.get("version").getAsInt()),
                     VideoMessages.TAG_PREFIX_HEX);
        assertEquals(l.get("version").getAsInt(), VideoMessages.VERSION);
        assertEquals(l.get("voice-suffix").getAsString(), VideoMessages.VOICE_SUFFIX);
        assertEquals(strings(l.getAsJsonArray("video-extensions")), VideoMessages.VIDEO_EXTENSIONS);
        assertEquals(strings(l.getAsJsonArray("photo-extensions")), VideoMessages.PHOTO_EXTENSIONS);
    }

    @Test
    public void tags_are_written_exactly()
    {
        final JsonArray all = vectors.getAsJsonArray("tags_written");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            final String tag = VideoMessages.writeTagHex(v.get("duration_ms").getAsLong(), v.get("side").getAsInt(),
                                                         MediaAlbum.unhex(v.get("random").getAsString()));
            assertEquals(v.toString(), v.get("tag").getAsString(), tag);
        }
    }

    @Test
    public void tags_are_read()
    {
        final JsonArray all = vectors.getAsJsonArray("tags_read");
        assertTrue(all.size() >= 17);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            final String id = v.get("id").getAsString();
            final VideoMessages.Tag fromHex = VideoMessages.readTag(id);
            final VideoMessages.Tag fromLower = VideoMessages.readTag(id.toLowerCase(java.util.Locale.ROOT));
            final VideoMessages.Tag fromBytes = VideoMessages.readTag(MediaAlbum.unhex(id));
            if (v.get("circle").getAsBoolean())
            {
                assertNotNull(v.get("case").getAsString(), fromHex);
                assertNotNull(v.get("case").getAsString(), fromLower);
                assertNotNull(v.get("case").getAsString(), fromBytes);
                assertEquals(v.toString(), v.get("duration_ms").getAsInt(), fromHex.durationMs);
                assertEquals(v.toString(), v.get("side").getAsInt(), fromHex.side);
                assertEquals(v.toString(), v.get("duration_ms").getAsInt(), fromBytes.durationMs);
                assertEquals(v.toString(), v.get("side").getAsInt(), fromBytes.side);
            }
            else
            {
                assertNull(v.get("case").getAsString(), fromHex);
                assertNull(v.get("case").getAsString(), fromLower);
                assertNull(v.get("case").getAsString(), fromBytes);
            }
        }
    }

    @Test
    public void kinds_are_shown()
    {
        final JsonArray all = vectors.getAsJsonArray("kinds");
        assertTrue(all.size() >= 16);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            final VideoMessages.Shown shown = VideoMessages.kindOf(v.get("name").getAsString(),
                                                                   v.get("size").getAsLong(),
                                                                   v.get("id").getAsString());
            assertEquals(v.toString(), v.get("kind").getAsString(), shown.kind.word);
            if (v.get("duration_ms").isJsonNull())
            {
                assertEquals(v.toString(), -1, shown.durationMs);
            }
            else
            {
                assertEquals(v.toString(), v.get("duration_ms").getAsInt(), shown.durationMs);
            }
            assertEquals(v.toString(), "circle".equals(v.get("kind").getAsString()),
                         VideoMessages.isCircle(v.get("name").getAsString(), v.get("size").getAsLong(),
                                                v.get("id").getAsString()));
        }
    }

    @Test
    public void names_are_made()
    {
        final JsonArray all = vectors.getAsJsonArray("names");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            assertEquals(v.toString(), v.get("name").getAsString(),
                         VideoMessages.fileName(MediaAlbum.unhex(v.get("random").getAsString())));
        }
    }

    @Test
    public void recordings_end_as_the_vectors_say()
    {
        final JsonArray all = vectors.getAsJsonArray("recordings");
        assertTrue(all.size() >= 9);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            final long ms = v.get("elapsed_ms").getAsLong();
            assertEquals(v.toString(), v.get("after").getAsString(),
                         VideoMessages.afterRecording(ms, v.get("locked").getAsBoolean()).word);
            assertEquals(v.toString(), v.get("stops").getAsBoolean(), VideoMessages.stopsAt(ms));
        }
    }

    @Test
    public void budgets_are_counted()
    {
        final JsonArray all = vectors.getAsJsonArray("budgets");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            final long ms = v.get("duration_ms").getAsLong();
            final long bytes;
            if (v.get("video_kbps").isJsonNull())
            {
                bytes = VideoMessages.budgetBytes(ms);
            }
            else
            {
                bytes = VideoMessages.budgetBytes(ms, v.get("video_kbps").getAsInt(), v.get("audio_kbps").getAsInt());
            }
            assertEquals(v.toString(), v.get("bytes").getAsLong(), bytes);
        }
        // A minute at the peak stays under the cap: the builder's own check.
        assertTrue(VideoMessages.budgetBytes(VideoMessages.MAX_MS, VideoMessages.VIDEO_MAX_KBPS,
                                             VideoMessages.AUDIO_KBPS) <= VideoMessages.CAP_BYTES);
    }

    @Test
    public void lengths_are_shown()
    {
        final JsonArray all = vectors.getAsJsonArray("lengths");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            assertEquals(v.toString(), v.get("text").getAsString(),
                         VideoMessages.lengthText(v.get("duration_ms").getAsLong()));
        }
    }

    /** KHANDAQ (task 47, section 5): where the cover of a circle is taken, as VideoPreview.coverOf takes it. */
    @Test
    public void covers_are_taken_where_the_vectors_say()
    {
        assertEquals(1000L, VideoMessages.COVER_AT_MS);
        final JsonArray all = vectors.getAsJsonArray("covers");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            assertEquals(v.toString(), v.get("cover_ms").getAsLong(),
                         VideoMessages.coverMs(v.get("duration_ms").getAsLong(), v.get("blank").getAsBoolean()));
        }
    }

    @Test
    public void a_tag_is_never_written_outside_its_bounds()
    {
        final byte[] r = new byte[VideoMessages.RANDOM_BYTES];
        for (final long[] bad : new long[][]{{999, 480}, {60001, 480}, {5000, 0}, {5000, 2161}})
        {
            try
            {
                VideoMessages.writeTag(bad[0], (int) bad[1], r);
                fail("written: " + bad[0] + " " + bad[1]);
            }
            catch (IllegalArgumentException expected)
            {
                // as the reference raises
            }
        }
        try
        {
            VideoMessages.writeTag(5000, 480, new byte[19]);
            fail("19 random bytes taken");
        }
        catch (IllegalArgumentException expected)
        {
            // as the reference raises
        }
    }

    @Test
    public void a_new_tag_and_name_read_back()
    {
        final java.security.SecureRandom random = new java.security.SecureRandom();
        final String tag = VideoMessages.newTagHex(random, 12345, VideoMessages.SIDE_PX);
        final VideoMessages.Tag read = VideoMessages.readTag(tag);
        assertNotNull(read);
        assertEquals(12345, read.durationMs);
        assertEquals(VideoMessages.SIDE_PX, read.side);
        assertNotEquals(tag, VideoMessages.newTagHex(random, 12345, VideoMessages.SIDE_PX));
        assertTrue(VideoMessages.newFileName(random).matches("circle_[0-9a-f]{8}\\.mp4"));
        // An album's tag is never a circle's.
        assertNull(VideoMessages.readTag("4B51410100112233445566770203010000000000000000000000000000000000"));
    }

    /**
     * KHANDAQ (14.12.2026, design/DESIGN.md "Files, voice and calls on the phone"): one rule of a voice note's name, as
     * every client reads it: every name the clients sent a voice note under is one, in any case, the name this app
     * keeps one under when its own is taken already too; "x.file.m4a.jpg" is a photo, ".file.m4a" alone a file. Each
     * reading of the app gives what the vectors say: the rule, a path by its last part, the kind of a file, the history
     * a new member is sent, a push and a quote. Android took any name with ".file.m4a" inside it before.
     */
    @Test
    public void a_voice_note_is_one_by_the_name_it_came_with()
    {
        final JsonArray all = vectors.getAsJsonArray("voiceNames");
        assertTrue(all.size() >= 27);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            final String name = v.get("name").getAsString();
            final boolean voice = v.get("voice").getAsBoolean();
            assertEquals(v.toString(), voice, AutoDownloadPreference.isVoiceNoteName(name));
            assertEquals(v.toString(), voice, HelperFiletransfer.isVoiceMessagePath(name));
            assertEquals(v.toString(), voice, HelperFiletransfer.isVoiceMessagePath("/vfs/files/7F3A91C0/" + name));
            assertEquals(v.toString(), v.get("kind").getAsString(), VideoMessages.kindOfName(name).word);
            assertEquals(v.toString(), voice, NewMemberHistory.isVoiceNote(name));
            if (name.trim().equals(name))
            {
                // A push names a file by its trimmed words (fileKind).
                assertEquals(v.toString(), voice,
                             PushPreviewPayload.KIND_VOICE.equals(PushPreviewPayload.fileKind(name, null)));
            }
            if (!name.matches("(?s).*\\s.*"))
            {
                // A quote is a voice note's name when it is one word (MessageReplyHelper.isVoiceNoteName).
                assertEquals(v.toString(), voice, MessageReplyHelper.isVoiceNoteName(name));
            }
        }
    }

    private static void assertNotEquals(final String a, final String b)
    {
        assertFalse(a.equals(b));
    }

    private static List<String> strings(final JsonArray array)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement e : array)
        {
            out.add(e.getAsString());
        }
        return out;
    }
}
