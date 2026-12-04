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
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #106, task 14): asking a person for a file again (docs/LARGE-FILES.md section 10) against the
 * vectors the clients share: the packet, its parse, what the sender answers and how often; then the asks of the asker.
 */
public class FileReofferTest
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

    private static byte[] bytes(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    private static String hex(final byte[] data)
    {
        final StringBuilder out = new StringBuilder();
        for (final byte b : data)
        {
            out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return out.toString();
    }

    @Test
    public void the_constants()
    {
        final JsonObject c = vectors.getAsJsonObject("constants");
        assertEquals(c.get("reofferPacketId").getAsInt(), FileReoffer.PKT_REOFFER);
        assertEquals(c.get("reofferFileGapMs").getAsLong(), FileReoffer.FILE_GAP_MS);
        assertEquals(c.get("reofferWindowMs").getAsLong(), FileReoffer.WINDOW_MS);
        assertEquals(c.get("reofferWindowMax").getAsInt(), FileReoffer.WINDOW_MAX);
        assertEquals(c.get("reofferWaitMs").getAsLong(), FileReoffer.WAIT_MS);
    }

    @Test
    public void the_packet_and_its_parse()
    {
        final JsonObject packet = vectors.getAsJsonObject("reofferPacket");
        final byte[] fileId = bytes(packet.get("fileIdHex").getAsString());
        assertEquals(packet.get("expectHex").getAsString(), hex(FileReoffer.packet(fileId)));
        assertNull(FileReoffer.packet(new byte[31]));
        assertNull(FileReoffer.packet(null));

        final JsonArray parses = vectors.getAsJsonArray("reofferParse");
        assertFalse(parses.isEmpty());
        for (final JsonElement e : parses)
        {
            final JsonObject one = e.getAsJsonObject();
            final byte[] data = bytes(one.get("hex").getAsString());
            final byte[] got = FileReoffer.parse(data, data.length);
            if (one.get("expect").isJsonNull())
            {
                assertNull(one.toString(), got);
            }
            else
            {
                assertArrayEquals(one.toString(), bytes(one.get("expect").getAsString()), got);
            }
        }
    }

    @Test
    public void what_the_sender_answers()
    {
        final JsonArray serves = vectors.getAsJsonArray("reofferServes");
        assertTrue(serves.size() >= 7);
        for (final JsonElement e : serves)
        {
            final JsonObject one = e.getAsJsonObject();
            assertEquals(one.toString(), one.get("expect").getAsBoolean(),
                         FileReoffer.serves(one.get("offeredToThem").getAsBoolean(), one.get("here").getAsBoolean(),
                                            one.get("same").getAsBoolean(), one.get("cancelledHere").getAsBoolean(),
                                            one.get("friend").getAsBoolean(), one.get("deletedHere").getAsBoolean()));
        }
    }

    @Test
    public void how_often_the_sender_answers()
    {
        final JsonArray budgets = vectors.getAsJsonArray("reofferBudget");
        assertFalse(budgets.isEmpty());
        for (final JsonElement e : budgets)
        {
            final JsonObject one = e.getAsJsonObject();
            final FileReoffer.Budget budget = new FileReoffer.Budget();
            final List<Boolean> answers = new ArrayList<>();
            for (final JsonElement event : one.getAsJsonArray("events"))
            {
                final JsonArray at = event.getAsJsonArray();
                answers.add(budget.answer(at.get(1).getAsString(), at.get(0).getAsLong()));
            }
            final List<Boolean> expect = new ArrayList<>();
            for (final JsonElement answer : one.getAsJsonArray("expect"))
            {
                expect.add(answer.getAsBoolean());
            }
            assertEquals(one.toString(), expect, answers);
        }
    }

    /** An ask goes once, while its person is online; one no offer answered in time is said once; a tap asks again. */
    @Test
    public void an_ask_waits_for_its_person()
    {
        final FileReoffer.Asks asks = new FileReoffer.Asks();
        assertTrue(asks.isEmpty());
        asks.ask("video");
        asks.ask("photo");
        // The person is away: nothing went, and nothing is said however long it waits.
        assertEquals(java.util.Arrays.asList("video", "photo"), asks.due());
        assertTrue(asks.unanswered(10 * FileReoffer.WAIT_MS).isEmpty());

        // Both went at 1000; the photo is offered before the wait ends, the video is not.
        asks.went("video", 1000L);
        asks.went("photo", 1000L);
        assertTrue(asks.due().isEmpty());
        assertTrue(asks.take("photo"));
        assertFalse(asks.take("photo"));
        assertTrue(asks.unanswered(1000L + FileReoffer.WAIT_MS - 1).isEmpty());
        assertEquals(Collections.singletonList("video"), asks.unanswered(1000L + FileReoffer.WAIT_MS));
        // Said once; an offer of it later is still taken.
        assertTrue(asks.unanswered(1000L + 2 * FileReoffer.WAIT_MS).isEmpty());
        assertFalse(asks.isEmpty());

        // A tap asks once more, and its wait starts again.
        asks.ask("video");
        assertEquals(Collections.singletonList("video"), asks.due());
        asks.went("video", 100_000L);
        assertTrue(asks.unanswered(100_000L + FileReoffer.WAIT_MS - 1).isEmpty());
        assertEquals(Collections.singletonList("video"), asks.unanswered(100_000L + FileReoffer.WAIT_MS));
        assertTrue(asks.take("video"));
        assertTrue(asks.isEmpty());

        // A bound: past the limit the oldest ask goes.
        for (int i = 0; i <= FileReoffer.Asks.LIMIT; i++)
        {
            asks.ask("file" + i);
        }
        assertEquals(FileReoffer.Asks.LIMIT, asks.due().size());
        assertFalse(asks.take("file0"));
        assertTrue(asks.take("file" + FileReoffer.Asks.LIMIT));
    }
}
