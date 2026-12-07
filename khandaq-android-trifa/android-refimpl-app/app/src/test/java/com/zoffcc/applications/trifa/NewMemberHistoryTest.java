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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #137): the history for new members against the shared vectors of
 * docs/DESIGN-history-new-members.md, read from the repository (tools/history/new_member_history_vectors.json),
 * never from a copy. Every case of every part: the packets byte by byte, what a receiver reads or drops, the setting,
 * the order of the candidates, a serve, the verdict, a row against a session and the next request.
 */
public class NewMemberHistoryTest
{
    private static final String VECTORS = "../../../tools/history/new_member_history_vectors.json";
    private static final String[] VERDICTS = {"serving", "hidden", "unknown", "busy", "nothing"};
    private static final String[] FORMS = {"text", "whole", "voice", "preview"};

    private static JsonObject doc;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        doc = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                .getAsJsonObject();
    }

    @Test
    public void the_constants_are_the_contracts()
    {
        final JsonObject c = doc.getAsJsonObject("constants");
        assertEquals(c.get("windowSeconds").getAsLong(), NewMemberHistory.WINDOW_SECONDS);
        assertEquals(c.get("mostRows").getAsInt(), NewMemberHistory.MOST_ROWS);
        assertEquals(c.get("serveBytes").getAsLong(), NewMemberHistory.SERVE_BYTES);
        assertEquals(c.get("wholeFileMax").getAsInt(), NewMemberHistory.WHOLE_FILE_MAX);
        assertEquals(c.get("previewMax").getAsInt(), NewMemberHistory.PREVIEW_MAX);
        assertEquals(c.get("previewSideMax").getAsInt(), NewMemberHistory.PREVIEW_SIDE_MAX);
        assertEquals(c.get("voiceMax").getAsInt(), NewMemberHistory.VOICE_MAX);
        assertEquals(c.get("chunkPayload").getAsInt(), NewMemberHistory.CHUNK_PAYLOAD);
        assertEquals(c.get("clockSlackSeconds").getAsLong(), NewMemberHistory.CLOCK_SLACK_SECONDS);
        assertEquals(c.get("answerWaitSeconds").getAsLong() * 1000L, NewMemberHistory.ANSWER_WAIT_MS);
        assertEquals(c.get("stallSeconds").getAsLong() * 1000L, NewMemberHistory.STALL_MS);
        assertEquals(c.get("servesPerAttempt").getAsInt(), NewMemberHistory.SERVES_PER_ATTEMPT);
        assertEquals(c.get("probesPerAttempt").getAsInt(), NewMemberHistory.PROBES_PER_ATTEMPT);
        assertEquals(c.get("attemptHours").getAsLong() * 3_600_000L, NewMemberHistory.ATTEMPT_MS);
        assertEquals(c.get("servesPerHour").getAsInt(), NewMemberHistory.SERVES_PER_HOUR);
        assertEquals(c.get("servesPerDay").getAsInt(), NewMemberHistory.SERVES_PER_DAY);
        assertEquals(c.get("batteryMinPercent").getAsInt(), NewMemberHistory.BATTERY_MIN_PERCENT);
        assertEquals(c.get("voiceSuffix").getAsString(), NewMemberHistory.VOICE_SUFFIX);
        assertEquals(c.get("communityChatId").getAsString(), KhandaqCommunity.CHAT_ID);
        final JsonArray photos = c.getAsJsonArray("photoExtensions");
        assertEquals(photos.size(), NewMemberHistory.PHOTO_EXTENSIONS.length);
        for (int i = 0; i < photos.size(); i++)
        {
            assertEquals(photos.get(i).getAsString(), NewMemberHistory.PHOTO_EXTENSIONS[i]);
        }
        final JsonObject sizes = c.getAsJsonObject("packetSizes");
        assertEquals(sizes.get("request").getAsInt(), NewMemberHistory.REQUEST_SIZE);
        assertEquals(sizes.get("answer").getAsInt(), NewMemberHistory.ANSWER_SIZE);
        assertEquals(sizes.get("preview").getAsInt(), NewMemberHistory.PREVIEW_HEADER);
        assertEquals(sizes.get("voice").getAsInt(), NewMemberHistory.VOICE_SIZE);
        assertEquals(sizes.get("part").getAsInt(), NewMemberHistory.PART_HEADER);
        assertEquals(sizes.get("end").getAsInt(), NewMemberHistory.END_SIZE);
        assertEquals(sizes.get("setting").getAsInt(), NewMemberHistory.SETTING_SIZE);
    }

    @Test
    public void every_packet_is_built_byte_by_byte_and_read_back()
    {
        final JsonArray cases = doc.getAsJsonArray("packets");
        assertTrue(cases.size() > 0);
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final String kind = c.get("kind").getAsString();
            final byte[] built = build(kind, c.getAsJsonObject("fields"));
            assertEquals(id, c.get("hex").getAsString(), NewMemberHistory.upperHex(built, 0, built.length));
            readsAs(id, kind, built, c.get("read"));
        }
    }

    @Test
    public void a_receiver_drops_what_the_contract_drops()
    {
        final JsonArray cases = doc.getAsJsonArray("drops");
        assertTrue(cases.size() > 0);
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final byte[] head = bytes(c.get("hex").getAsString());
            final int zeros = c.has("zeroBytesAfter") ? c.get("zeroBytesAfter").getAsInt() : 0;
            final byte[] data = new byte[head.length + zeros];
            System.arraycopy(head, 0, data, 0, head.length);
            readsAs(c.get("id").getAsString(), c.get("kind").getAsString(), data, c.get("read"));
        }
    }

    @Test
    public void the_setting_is_taken_from_the_founder_alone_and_community_is_visible()
    {
        for (final JsonElement element : doc.getAsJsonArray("setting"))
        {
            final JsonObject c = element.getAsJsonObject();
            final byte[] data = bytes(c.get("hex").getAsString());
            final int held = setting(c.get("held").getAsString());
            final int after = NewMemberHistory.settingAfter(c.get("chatId").getAsString(),
                                                            "founder".equals(c.get("role").getAsString()), data,
                                                            data.length, held);
            assertEquals(c.get("id").getAsString(), setting(c.get("expect").getAsString()), after);
        }
    }

    @Test
    public void the_candidates_are_asked_lowest_key_first()
    {
        for (final JsonElement element : doc.getAsJsonArray("candidates"))
        {
            final JsonObject c = element.getAsJsonObject();
            final List<NewMemberHistory.Peer> peers = new ArrayList<>();
            for (final JsonElement p : c.getAsJsonArray("peers"))
            {
                final JsonObject peer = p.getAsJsonObject();
                peers.add(new NewMemberHistory.Peer(peer.get("key").getAsString(),
                                                    "observer".equals(peer.get("role").getAsString()),
                                                    peer.get("online").getAsBoolean(), peer.get("own").getAsBoolean()));
            }
            assertEquals(c.get("id").getAsString(), strings(c.getAsJsonArray("expect")),
                         NewMemberHistory.candidates(peers, strings(c.getAsJsonArray("asked"))));
        }
    }

    @Test
    public void a_serve_sends_the_newest_rows_of_the_window_in_8_mib_oldest_first()
    {
        for (final JsonElement element : doc.getAsJsonArray("select"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final List<NewMemberHistory.Row> rows = new ArrayList<>();
            for (final JsonElement r : c.getAsJsonArray("rows"))
            {
                final JsonObject row = r.getAsJsonObject();
                rows.add(new NewMemberHistory.Row(row.get("ts").getAsLong(),
                                                  "text".equals(row.get("kind").getAsString()),
                                                  row.get("bytes").getAsLong(), row.get("filename").getAsString(),
                                                  row.get("preview").isJsonNull() ? -1L
                                                                                  : row.get("preview").getAsLong(),
                                                  row.get("firstHand").getAsBoolean(),
                                                  row.get("private").getAsBoolean(),
                                                  row.get("deleted").getAsBoolean(),
                                                  row.get("pending").getAsBoolean(),
                                                  !"-1".equals(row.get("author").getAsString()),
                                                  row.get("id").getAsString()));
            }
            final JsonObject request = c.getAsJsonObject("request");
            final NewMemberHistory.Selection got =
                    NewMemberHistory.select(rows, request.get("since").getAsLong(), request.get("until").getAsLong(),
                                            request.get("most").getAsInt(), c.get("now").getAsLong());
            final JsonObject expect = c.getAsJsonObject("expect");
            assertEquals(id, expect.get("rows").getAsInt(), got.send.size());
            assertEquals(id, expect.get("bytes").getAsLong(), got.bytes);
            final JsonArray send = expect.getAsJsonArray("send");
            for (int i = 0; i < send.size(); i++)
            {
                final JsonObject pick = send.get(i).getAsJsonObject();
                final String where = id + " #" + i;
                assertEquals(where, pick.get("id").getAsString(), got.send.get(i).row.tag);
                assertEquals(where, pick.get("form").getAsString(), FORMS[got.send.get(i).form]);
                assertEquals(where, pick.get("bytes").getAsLong(), got.send.get(i).bytes);
            }
        }
    }

    @Test
    public void the_verdict_of_a_member_asked()
    {
        for (final JsonElement element : doc.getAsJsonArray("verdict"))
        {
            final JsonObject c = element.getAsJsonObject();
            final JsonObject s = c.getAsJsonObject("state");
            final NewMemberHistory.ServerState state =
                    new NewMemberHistory.ServerState(setting(s.get("setting").getAsString()),
                                                     s.get("servingNow").getAsBoolean(), s.get("lastHour").getAsInt(),
                                                     s.get("lastDay").getAsInt(),
                                                     s.get("servedAskerToday").getAsBoolean(),
                                                     s.get("phone").getAsBoolean(), s.get("charging").getAsBoolean(),
                                                     s.get("battery").getAsInt(), s.get("saver").getAsBoolean(),
                                                     s.get("rowsInWindow").getAsInt());
            assertEquals(c.get("id").getAsString(), c.get("expect").getAsString(),
                         VERDICTS[NewMemberHistory.verdict(state)]);
        }
    }

    /**
     * Not a case of the vectors (scripts/check-names-android.py; as the desktop's test and iOS's OCTNMHPutFixedText
     * cut): 25 bytes of 13 Cyrillic letters end inside the 13th; the field holds 12 of them and a zero, and the new
     * member reads 12 letters, not 12 and U+FFFD.
     */
    @Test
    public void a_name_is_cut_before_a_character_never_inside_one()
    {
        final int size = NewMemberHistory.NAME_BYTES;
        final String thirteen = "\u0418".repeat(13);
        final String twelve = "\u0418".repeat(12);
        assertArrayEquals(Arrays.copyOf(twelve.getBytes(StandardCharsets.UTF_8), size),
                          NewMemberHistory.fixed(thirteen, size));
        // A pair of UTF-16 units (4 bytes) after 23 bytes is left out whole.
        final String emoji = "a".repeat(23) + "\uD83D\uDE00";
        assertArrayEquals(Arrays.copyOf("a".repeat(23).getBytes(StandardCharsets.UTF_8), size),
                          NewMemberHistory.fixed(emoji, size));
        // A name that ends at the 25th byte is kept whole.
        final String exact = "A" + twelve;
        assertArrayEquals(exact.getBytes(StandardCharsets.UTF_8), NewMemberHistory.fixed(exact, size));

        final byte[] msgId = new byte[32];
        Arrays.fill(msgId, (byte) 0xA1);
        final NewMemberHistory.Voice head =
                new NewMemberHistory.Voice(7, msgId, "44".repeat(32), 1764799200L, thirteen,
                                           "1764800000123" + NewMemberHistory.VOICE_SUFFIX, 10,
                                           NewMemberHistory.chunksOf(10), new byte[32]);
        final byte[] data = NewMemberHistory.voice(head);
        final NewMemberHistory.Voice read = NewMemberHistory.readVoice(data, data.length);
        assertNotNull(read);
        assertEquals(twelve, read.name);
    }

    @Test
    public void a_row_against_an_open_session()
    {
        final String[] names = {"today", "session", "drop"};
        for (final JsonElement element : doc.getAsJsonArray("accept"))
        {
            final JsonObject c = element.getAsJsonObject();
            final int got = NewMemberHistory.accept(c.get("sessionOpen").getAsBoolean(),
                                                    c.get("fromServer").getAsBoolean(), c.get("since").getAsLong(),
                                                    c.get("now").getAsLong(), c.get("ts").getAsLong());
            assertEquals(c.get("id").getAsString(), c.get("expect").getAsString(), names[got]);
        }
    }

    @Test
    public void what_the_new_member_asks_after_a_serve()
    {
        for (final JsonElement element : doc.getAsJsonArray("next"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject r = c.getAsJsonObject("request");
            final NewMemberHistory.Request request =
                    new NewMemberHistory.Request(7, r.get("since").getAsLong(), r.get("until").getAsLong(),
                                                 r.get("most").getAsInt(), 0);
            final String status = c.get("status").getAsString();
            final NewMemberHistory.Request next =
                    NewMemberHistory.next(request,
                                          "complete".equals(status) ? NewMemberHistory.STATUS_COMPLETE
                                                                    : "stopped".equals(status)
                                                                      ? NewMemberHistory.STATUS_STOPPED
                                                                      : NewMemberHistory.STATUS_CUT,
                                          c.get("got").getAsInt(), c.get("newest").getAsLong(),
                                          c.get("answerRows").getAsInt(), c.get("coverFrom").getAsLong(),
                                          c.get("servesDone").getAsInt(), c.get("probesDone").getAsInt());
            if (c.get("expect").isJsonNull())
            {
                assertNull(id, next);
                continue;
            }
            final JsonObject expect = c.getAsJsonObject("expect");
            assertNotNull(id, next);
            assertEquals(id, expect.get("since").getAsLong(), next.since);
            assertEquals(id, expect.get("until").getAsLong(), next.until);
            assertEquals(id, expect.get("most").getAsInt(), next.most);
        }
    }

    // ---- helpers ----

    private static byte[] build(final String kind, final JsonObject f)
    {
        switch (kind)
        {
            case "request":
                return NewMemberHistory.request((int) f.get("session").getAsLong(), f.get("since").getAsLong(),
                                                f.get("until").getAsLong(), f.get("most").getAsInt(),
                                                f.get("flags").getAsInt());
            case "answer":
                return NewMemberHistory.answer((int) f.get("session").getAsLong(),
                                               verdict(f.get("verdict").getAsString()), f.get("coverFrom").getAsLong(),
                                               f.get("rows").getAsInt(), f.get("bytes").getAsLong());
            case "preview":
                return NewMemberHistory.preview(
                        new NewMemberHistory.Preview((int) f.get("session").getAsLong(),
                                                     bytes(f.get("msgId").getAsString()),
                                                     f.get("author").getAsString(), f.get("ts").getAsLong(),
                                                     f.get("name").getAsString(), f.get("filename").getAsString(),
                                                     f.get("size").getAsLong(), f.get("width").getAsInt(),
                                                     f.get("height").getAsInt(), bytes(f.get("jpeg").getAsString())));
            case "voice":
                return NewMemberHistory.voice(
                        new NewMemberHistory.Voice((int) f.get("session").getAsLong(),
                                                   bytes(f.get("msgId").getAsString()),
                                                   f.get("author").getAsString(), f.get("ts").getAsLong(),
                                                   f.get("name").getAsString(), f.get("filename").getAsString(),
                                                   f.get("size").getAsInt(), f.get("chunks").getAsInt(),
                                                   bytes(f.get("sha256").getAsString())));
            case "part":
                final byte[] payload = bytes(f.get("payload").getAsString());
                return NewMemberHistory.part((int) f.get("session").getAsLong(), bytes(f.get("msgId").getAsString()),
                                             f.get("index").getAsInt(), payload, 0, payload.length);
            case "end":
                return NewMemberHistory.end((int) f.get("session").getAsLong(),
                                            "complete".equals(f.get("status").getAsString())
                                            ? NewMemberHistory.STATUS_COMPLETE : NewMemberHistory.STATUS_STOPPED,
                                            f.get("rows").getAsInt(), f.get("newest").getAsLong());
            case "setting":
                return NewMemberHistory.setting("visible".equals(f.get("value").getAsString()));
            default:
                throw new AssertionError(kind);
        }
    }

    /** What the reader of that kind makes of the bytes, against the expected fields (JSON null: dropped). */
    private static void readsAs(final String id, final String kind, final byte[] data, final JsonElement expected)
    {
        final boolean drop = expected == null || expected.isJsonNull();
        final JsonObject e = drop ? null : expected.getAsJsonObject();
        switch (kind)
        {
            case "request":
            {
                final NewMemberHistory.Request r = NewMemberHistory.readRequest(data, data.length);
                if (drop)
                {
                    assertNull(id, r);
                    return;
                }
                assertNotNull(id, r);
                assertEquals(id, e.get("session").getAsLong(), r.session & 0xffffffffL);
                assertEquals(id, e.get("since").getAsLong(), r.since);
                assertEquals(id, e.get("until").getAsLong(), r.until);
                assertEquals(id, e.get("most").getAsInt(), r.most);
                assertEquals(id, e.get("flags").getAsInt(), r.flags);
                return;
            }
            case "answer":
            {
                final NewMemberHistory.Answer a = NewMemberHistory.readAnswer(data, data.length);
                if (drop)
                {
                    assertNull(id, a);
                    return;
                }
                assertNotNull(id, a);
                assertEquals(id, e.get("session").getAsLong(), a.session & 0xffffffffL);
                assertEquals(id, e.get("verdict").getAsString(), VERDICTS[a.verdict]);
                assertEquals(id, e.get("coverFrom").getAsLong(), a.coverFrom);
                assertEquals(id, e.get("rows").getAsInt(), a.rows);
                assertEquals(id, e.get("bytes").getAsLong(), a.bytes);
                return;
            }
            case "preview":
            {
                final NewMemberHistory.Preview p = NewMemberHistory.readPreview(data, data.length);
                if (drop)
                {
                    assertNull(id, p);
                    return;
                }
                assertNotNull(id, p);
                fileRow(id, e, p);
                assertEquals(id, e.get("size").getAsLong(), p.size);
                assertEquals(id, e.get("width").getAsInt(), p.width);
                assertEquals(id, e.get("height").getAsInt(), p.height);
                assertEquals(id, e.get("jpegBytes").getAsInt(), p.jpeg.length);
                return;
            }
            case "voice":
            {
                final NewMemberHistory.Voice v = NewMemberHistory.readVoice(data, data.length);
                if (drop)
                {
                    assertNull(id, v);
                    return;
                }
                assertNotNull(id, v);
                fileRow(id, e, v);
                assertEquals(id, e.get("size").getAsInt(), v.size);
                assertEquals(id, e.get("chunks").getAsInt(), v.chunks);
                assertArrayEquals(id, bytes(e.get("sha256").getAsString()), v.sha256);
                return;
            }
            case "part":
            {
                final NewMemberHistory.Part p = NewMemberHistory.readPart(data, data.length);
                if (drop)
                {
                    assertNull(id, p);
                    return;
                }
                assertNotNull(id, p);
                assertEquals(id, e.get("session").getAsLong(), p.session & 0xffffffffL);
                assertArrayEquals(id, bytes(e.get("msgId").getAsString()), p.msgId);
                assertEquals(id, e.get("index").getAsInt(), p.index);
                assertEquals(id, e.get("payloadBytes").getAsInt(), p.payload.length);
                return;
            }
            case "end":
            {
                final NewMemberHistory.End end = NewMemberHistory.readEnd(data, data.length);
                if (drop)
                {
                    assertNull(id, end);
                    return;
                }
                assertNotNull(id, end);
                assertEquals(id, e.get("session").getAsLong(), end.session & 0xffffffffL);
                assertEquals(id, e.get("status").getAsString(),
                             end.status == NewMemberHistory.STATUS_COMPLETE ? "complete" : "stopped");
                assertEquals(id, e.get("rows").getAsInt(), end.rows);
                assertEquals(id, e.get("newest").getAsLong(), end.newest);
                return;
            }
            case "setting":
            {
                final int value = NewMemberHistory.readSetting(data, data.length);
                if (drop)
                {
                    assertEquals(id, NewMemberHistory.SETTING_UNKNOWN, value);
                    return;
                }
                assertEquals(id, setting(e.get("value").getAsString()), value);
                return;
            }
            default:
                throw new AssertionError(kind);
        }
    }

    private static void fileRow(final String id, final JsonObject e, final NewMemberHistory.FileRow row)
    {
        assertEquals(id, e.get("session").getAsLong(), row.session & 0xffffffffL);
        assertArrayEquals(id, bytes(e.get("msgId").getAsString()), row.msgId);
        assertEquals(id, e.get("author").getAsString(), row.author);
        assertEquals(id, e.get("ts").getAsLong(), row.ts);
        assertEquals(id, e.get("name").getAsString(), row.name);
        assertEquals(id, e.get("filename").getAsString(), row.filename);
    }

    private static int verdict(final String name)
    {
        for (int i = 0; i < VERDICTS.length; i++)
        {
            if (VERDICTS[i].equals(name))
            {
                return i;
            }
        }
        throw new AssertionError(name);
    }

    private static int setting(final String name)
    {
        switch (name)
        {
            case "visible":
                return NewMemberHistory.SETTING_VISIBLE;
            case "hidden":
                return NewMemberHistory.SETTING_HIDDEN;
            default:
                return NewMemberHistory.SETTING_UNKNOWN;
        }
    }

    private static List<String> strings(final JsonArray array)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement element : array)
        {
            out.add(element.getAsString().toUpperCase(Locale.ROOT));
        }
        return out;
    }

    private static byte[] bytes(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
