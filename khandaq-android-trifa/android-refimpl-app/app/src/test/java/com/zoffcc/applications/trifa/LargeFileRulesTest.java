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
import java.util.Arrays;
import java.util.Locale;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 14, part 2): the numbers of docs/LARGE-FILES.md, read from the vectors the clients share
 * (tools/large-files/large_file_vectors.json), never from a copy.
 */
public class LargeFileRulesTest
{
    private static final String VECTORS = "../../../tools/large-files/large_file_vectors.json";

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
    public void the_constants()
    {
        final JsonObject c = vectors.getAsJsonObject("constants");
        assertEquals(c.get("capBytes").getAsLong(), LargeFileRules.CAP_BYTES);
        assertEquals(c.get("v1GroupCapBytes").getAsLong(), LargeFileRules.V1_GROUP_CAP_BYTES);
        assertEquals(c.get("chunkPayload").getAsInt(), LargeFileRules.CHUNK_PAYLOAD);
        assertEquals(c.get("noticeHoldMs").getAsLong(), LargeFileRules.NOTICE_HOLD_MS);
        assertEquals(c.get("nackRequests").getAsInt(), LargeFileRules.NACK_REQUESTS);
        assertEquals(c.get("nackWindowMs").getAsLong(), LargeFileRules.NACK_WINDOW_MS);
        assertEquals(c.get("nackIndices").getAsInt(), LargeFileRules.NACK_INDICES);
        assertEquals(c.get("rateAlpha").getAsDouble(), LargeFileRules.RATE_ALPHA, 0.0);
        assertEquals(c.get("etaAfterSeconds").getAsLong(), LargeFileRules.ETA_AFTER_SECONDS);
        assertEquals(c.get("spaceMarginMinBytes").getAsLong(), LargeFileRules.SPACE_MARGIN_MIN_BYTES);
        assertEquals(c.get("longSendAskSeconds").getAsLong(), LargeFileRules.LONG_SEND_ASK_SECONDS);
        assertEquals(c.get("paceBytesPerSecond").getAsLong(), NgcUploadPace.BYTES_PER_SECOND);
        assertEquals(c.get("relayPaceBytesPerSecond").getAsLong(), NgcUploadPace.RELAYED_BYTES_PER_SECOND);
        assertEquals(c.get("stopPacketId").getAsInt(), LargeFileRules.PKT_STOP);
        assertEquals(c.get("stopLength").getAsInt(), LargeFileRules.STOP_LENGTH);
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): the STOP of a group file, in the version of its file,
     * byte for byte; and what is not one: another length, magic, version or id.
     */
    @Test
    public void a_stop_byte_for_byte_and_what_is_not_one()
    {
        for (final JsonElement e : vectors.getAsJsonArray("stopPacket"))
        {
            final JsonObject o = e.getAsJsonObject();
            final byte[] stop = LargeFileRules.stopPacket((byte) o.get("version").getAsInt(),
                                                          hex(o.get("msgIdHex").getAsString()));
            assertEquals(o.get("expectHex").getAsString(), hex(stop));
        }
        int cases = 0;
        for (final JsonElement e : vectors.getAsJsonArray("stopParse"))
        {
            final JsonObject o = e.getAsJsonObject();
            final byte[] data = hex(o.get("hex").getAsString());
            final byte[] id = LargeFileRules.stopFileId(data, data.length);
            final String what = o.get("what").getAsString();
            if (o.get("expect").isJsonNull())
            {
                assertNull(what, id);
            }
            else
            {
                assertNotNull(what, id);
                assertEquals(what, o.get("expect").getAsString(), hex(id));
            }
            // The length the callback gives counts, not the array's: a longer array with the length of a STOP is one.
            final byte[] longer = Arrays.copyOf(data, data.length + 3);
            assertEquals(what, id == null ? null : hex(id),
                         LargeFileRules.stopFileId(longer, data.length) == null ? null
                         : hex(LargeFileRules.stopFileId(longer, data.length)));
            cases++;
        }
        assertEquals(7, cases);
        assertNull(LargeFileRules.stopFileId(null, LargeFileRules.STOP_LENGTH));
        // A length past the array is no STOP.
        assertNull(LargeFileRules.stopFileId(new byte[LargeFileRules.STOP_LENGTH - 1], LargeFileRules.STOP_LENGTH));
    }

    @Test
    public void a_long_send_to_a_group_asks_with_its_time()
    {
        // KHANDAQ (task 24, D2): by the time it takes, the vectors longSendAsk.
        for (final JsonElement e : vectors.getAsJsonArray("longSendAsk"))
        {
            final JsonObject one = e.getAsJsonObject();
            final JsonObject expect = one.getAsJsonObject("expect");
            final long size = one.get("size").getAsLong();
            final int members = one.get("members").getAsInt();
            final boolean relayed = one.get("relayed").getAsBoolean();
            final long seconds = LargeFileRules.longSendSeconds(size, members, relayed);
            assertEquals(one.toString(), expect.get("ask").getAsBoolean(), LargeFileRules.longSendAsks(seconds));
            assertEquals(one.toString(), expect.get("ask").getAsBoolean(),
                         GroupLongSend.plan(new long[]{size}, LargeFileRules.CAP_BYTES, LargeFileRules.CAP_BYTES)
                                      .asks(members, relayed));
            assertEquals(one.toString(), expect.get("seconds").getAsLong(), seconds);
            assertEquals(one.toString(), expect.getAsJsonArray("words").toString(),
                         words(LargeFileRules.etaWords(seconds)));
        }
    }

    @Test
    public void the_limit_as_the_words_say_it()
    {
        for (final JsonElement e : vectors.getAsJsonArray("shownBytes"))
        {
            final JsonObject one = e.getAsJsonObject();
            assertEquals(one.toString(), one.get("expect").getAsLong(),
                         OutgoingFileLimit.shownBytes(one.get("cap").getAsLong()));
        }
    }

    @Test
    public void the_verdicts()
    {
        for (final JsonElement e : vectors.getAsJsonArray("verdicts"))
        {
            final JsonObject one = e.getAsJsonObject();
            final long size = one.get("size").getAsLong();
            final JsonObject expect = one.getAsJsonObject("expect");
            assertEquals(one.toString(), expect.get("person").getAsString(),
                         word(LargeFileRules.personVerdict(size)));
            assertEquals(one.toString(), expect.get("group").getAsString(), word(LargeFileRules.groupVerdict(size)));
        }
    }

    @Test
    public void the_chunks_and_the_free_space()
    {
        for (final JsonElement e : vectors.getAsJsonArray("chunks"))
        {
            final JsonObject one = e.getAsJsonObject();
            assertEquals(one.toString(), one.get("expect").getAsLong(),
                         LargeFileRules.chunks(one.get("size").getAsLong()));
        }
        for (final JsonElement e : vectors.getAsJsonArray("freeSpace"))
        {
            final JsonObject one = e.getAsJsonObject();
            assertEquals(one.toString(), one.get("expect").getAsLong(),
                         LargeFileRules.freeSpaceNeeded(one.get("size").getAsLong()));
        }
    }

    @Test
    public void the_percent_the_speed_and_the_time_left()
    {
        for (final JsonElement e : vectors.getAsJsonArray("percent"))
        {
            final JsonObject one = e.getAsJsonObject();
            assertEquals(one.toString(), one.get("expect").getAsInt(),
                         LargeFileRules.percent(one.get("done").getAsLong(), one.get("size").getAsLong()));
        }
        for (final JsonElement e : vectors.getAsJsonArray("rates"))
        {
            final JsonObject one = e.getAsJsonObject();
            final JsonArray samples = one.getAsJsonArray("samples");
            final JsonArray expect = one.getAsJsonArray("expect");
            final LargeFileRules.RateMeter meter = new LargeFileRules.RateMeter();
            assertEquals(0.0, meter.rate(), 0.0);
            for (int i = 0; i < samples.size(); i++)
            {
                assertEquals(one.toString(), expect.get(i).getAsDouble(), meter.sample(samples.get(i).getAsLong()),
                             0.001);
            }
        }
        for (final JsonElement e : vectors.getAsJsonArray("eta"))
        {
            final JsonObject one = e.getAsJsonObject();
            final long got = LargeFileRules.etaSeconds(one.get("size").getAsLong(), one.get("done").getAsLong(),
                                                       one.get("rate").getAsDouble(),
                                                       one.get("elapsedSeconds").getAsLong());
            if (one.get("expect").isJsonNull())
            {
                assertEquals(one.toString(), -1L, got);
            }
            else
            {
                assertEquals(one.toString(), one.get("expect").getAsLong(), got);
            }
        }
        for (final JsonElement e : vectors.getAsJsonArray("etaWords"))
        {
            final JsonObject one = e.getAsJsonObject();
            assertEquals(one.toString(), one.getAsJsonArray("expect").toString(),
                         words(LargeFileRules.etaWords(one.get("seconds").getAsLong())));
        }
    }

    @Test
    public void the_notice_for_old_members_waits_for_its_begin()
    {
        for (final JsonElement e : vectors.getAsJsonArray("notice"))
        {
            final JsonObject one = e.getAsJsonObject();
            final long begin = one.get("beginAtMs").isJsonNull() ? -1L : one.get("beginAtMs").getAsLong();
            final long at = LargeFileRules.noticeShownAtMs(one.get("textAtMs").getAsLong(), begin);
            final JsonObject expect = one.getAsJsonObject("expect");
            if (expect.get("shown").getAsBoolean())
            {
                assertEquals(one.toString(), expect.get("atMs").getAsLong(), at);
            }
            else
            {
                assertEquals(one.toString(), -1L, at);
            }
        }
    }

    @Test
    public void the_requests_for_missing_chunks()
    {
        for (final JsonElement e : vectors.getAsJsonArray("nack"))
        {
            final JsonObject one = e.getAsJsonObject();
            final LargeFileRules.NackWindow window = new LargeFileRules.NackWindow();
            final JsonArray expect = one.getAsJsonArray("expect");
            int answer = 0;
            for (final JsonElement ev : one.getAsJsonArray("events"))
            {
                final JsonArray event = ev.getAsJsonArray();
                final long at = event.get(0).getAsLong();
                if ("progress".equals(event.get(1).getAsString()))
                {
                    window.progress(at);
                    continue;
                }
                assertEquals(one.toString() + " #" + answer, expect.get(answer).getAsBoolean(), window.request(at));
                answer++;
            }
            assertEquals(expect.size(), answer);
        }
    }

    @Test
    public void the_begin_of_a_v2_offer_byte_for_byte()
    {
        final JsonObject v = vectors.getAsJsonObject("beginV2");
        final byte[] msgId = hex(v.get("msgIdHex").getAsString());
        final byte[] sha = hex(v.get("sha256Hex").getAsString());
        final byte[] noticeHash = LargeFileRules.noticeHash(v.get("noticeText").getAsString());
        assertEquals(v.get("expectNoticeHashHex").getAsString(), hex(noticeHash));

        final byte[] begin = LargeFileRules.beginV2(msgId, v.get("name").getAsString(), v.get("size").getAsLong(),
                                                    sha, noticeHash, 0);
        assertEquals(v.get("expectLength").getAsInt(), begin.length);
        assertEquals(v.get("expectHex").getAsString(), hex(begin));

        final LargeFileRules.BeginV2 back = LargeFileRules.parseBeginV2(begin);
        assertNotNull(back);
        assertArrayEquals(msgId, back.msgId);
        assertEquals(v.get("name").getAsString(), back.name);
        assertEquals(v.get("size").getAsLong(), back.sizeBytes);
        assertEquals(LargeFileRules.chunks(back.sizeBytes), back.chunks);
        assertArrayEquals(sha, back.fileSha256);
        assertArrayEquals(noticeHash, back.noticeHash);
        assertEquals(0, back.flags);
    }

    @Test
    public void a_begin_the_rules_refuse_is_not_taken()
    {
        final JsonObject v = vectors.getAsJsonObject("beginV2");
        final byte[] good = hex(v.get("expectHex").getAsString());
        assertNotNull(LargeFileRules.parseBeginV2(good));
        assertNull(LargeFileRules.parseBeginV2(null));
        assertNull(LargeFileRules.parseBeginV2(Arrays.copyOf(good, good.length - 1)));

        // A v1 packet, another packet of version 2, another magic.
        assertNull(LargeFileRules.parseBeginV2(with(good, 6, 0x01)));
        assertNull(LargeFileRules.parseBeginV2(with(good, 7, 0x21)));
        assertNull(LargeFileRules.parseBeginV2(with(good, 0, 0x67)));

        // Bits of the flags it does not know are ignored.
        final LargeFileRules.BeginV2 flagged = LargeFileRules.parseBeginV2(with(good, 43, 0x01));
        assertNotNull(flagged);
        assertEquals(1, flagged.flags);

        final int sizeAt = 8 + 32 + 4 + LargeFileRules.NAME_FIELD;
        final byte[] noticeHash = LargeFileRules.noticeHash(v.get("noticeText").getAsString());
        final byte[] msgId = hex(v.get("msgIdHex").getAsString());
        final byte[] sha = hex(v.get("sha256Hex").getAsString());
        // Over the cap, and of no bytes.
        assertNull(LargeFileRules.parseBeginV2(
                LargeFileRules.beginV2(msgId, "a", LargeFileRules.CAP_BYTES + 1L, sha, noticeHash, 0)));
        assertNull(LargeFileRules.parseBeginV2(LargeFileRules.beginV2(msgId, "a", 0L, sha, noticeHash, 0)));
        assertNotNull(LargeFileRules.parseBeginV2(
                LargeFileRules.beginV2(msgId, "a", LargeFileRules.CAP_BYTES, sha, noticeHash, 0)));
        // A chunk payload or a count of chunks that does not match the size.
        assertNull(LargeFileRules.parseBeginV2(with(good, sizeAt + 8 + 3, 0x57)));
        assertNull(LargeFileRules.parseBeginV2(with(good, sizeAt + 12 + 3, good[sizeAt + 12 + 3] + 1)));
    }

    @Test
    public void a_long_name_is_cut_at_its_field()
    {
        final StringBuilder name = new StringBuilder();
        for (int i = 0; i < 300; i++)
        {
            name.append('a');
        }
        final byte[] begin = LargeFileRules.beginV2(new byte[32], name.toString(), 1L, new byte[32], new byte[8], 0);
        assertEquals(LargeFileRules.BEGIN_V2_LENGTH, begin.length);
        final LargeFileRules.BeginV2 back = LargeFileRules.parseBeginV2(begin);
        assertNotNull(back);
        assertEquals(LargeFileRules.NAME_FIELD, back.name.length());
    }

    private static String word(final LargeFileRules.Verdict verdict)
    {
        switch (verdict)
        {
            case EMPTY:
                return "empty";
            case TOO_LARGE:
                return "tooLarge";
            case SEND:
                return "send";
            case V1:
                return "v1";
            default:
                return "v2";
        }
    }

    /** The words as the vectors write them: ["minutes",2], ["hoursMinutes",1,30], ... */
    private static String words(final LargeFileRules.EtaWords w)
    {
        switch (w.kind)
        {
            case LESS_THAN_MINUTE:
                return "[\"lessThanMinute\"]";
            case MINUTES:
                return "[\"minutes\"," + w.minutes + "]";
            case HOURS_MINUTES:
                return "[\"hoursMinutes\"," + w.hours + "," + w.minutes + "]";
            default:
                return "[\"moreThanDay\"]";
        }
    }

    private static byte[] with(final byte[] bytes, final int at, final int value)
    {
        final byte[] out = bytes.clone();
        out[at] = (byte) value;
        return out;
    }

    private static byte[] hex(final String text)
    {
        final byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    private static String hex(final byte[] bytes)
    {
        final StringBuilder out = new StringBuilder(bytes.length * 2);
        for (final byte b : bytes)
        {
            out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return out.toString();
    }
}
