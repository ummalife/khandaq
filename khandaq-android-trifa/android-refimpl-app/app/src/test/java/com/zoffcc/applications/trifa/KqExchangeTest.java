package com.zoffcc.applications.trifa;

import android.app.Application;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 16, stage 5, design/DESIGN.md "Export and import, in detail"): KqExchange, the port of
 * tools/appearance/exchange.py, against every vector of exchange_vectors.json, read from the repository: the numbers
 * of a compact look, the exports (the look, the link character for character, whether it is shown as a code, the look
 * the link gives back, and this client's own file reading back to the same look), every file and its refusal or look
 * and picture, every link, what Apply writes, the edge of the code, the sizes of the JPEGs, and the limits of
 * tokens.json. Then what a client adds: the stream is read in bounded chunks with the cap counted as it comes, the
 * name of a file holds nothing of the person, and a look link is told from a person's. org.json is Android's, so the
 * class runs under Robolectric.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class KqExchangeTest
{
    private static final String VECTORS = "../../../tools/appearance/exchange_vectors.json";
    private static final String TOKENS = "../../../design/system/tokens.json";

    static JsonObject vectors() throws IOException
    {
        return read(VECTORS);
    }

    private static JsonObject read(final String path) throws IOException
    {
        final File file = new File(path);
        assertTrue("read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    /**
     * A JSON value of the vectors as exchange.py holds it: maps in their order, a number with a point or an exponent a
     * Double and one without a Long, null for null.
     */
    static Object plain(final JsonElement element)
    {
        if (element == null || element.isJsonNull())
        {
            return null;
        }
        if (element.isJsonObject())
        {
            final Map<String, Object> out = new LinkedHashMap<>();
            for (final Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet())
            {
                out.put(entry.getKey(), plain(entry.getValue()));
            }
            return out;
        }
        if (element.isJsonArray())
        {
            final List<Object> out = new ArrayList<>();
            for (final JsonElement item : element.getAsJsonArray())
            {
                out.add(plain(item));
            }
            return out;
        }
        final JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (primitive.isBoolean())
        {
            return primitive.getAsBoolean();
        }
        if (primitive.isNumber())
        {
            final String literal = primitive.getAsNumber().toString();
            return literal.contains(".") || literal.contains("e") || literal.contains("E")
                   ? (Object) Double.parseDouble(literal) : (Object) Long.parseLong(literal);
        }
        return primitive.getAsString();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> look(final JsonElement element)
    {
        return (Map<String, Object>) plain(element);
    }

    static JSONObject document(final JsonElement element) throws Exception
    {
        return new JSONObject(element.toString());
    }

    private static void assertSame(final String what, final Object expected, final Object actual)
    {
        assertTrue(what + ": expected " + expected + " got " + actual, KqExchange.same(expected, actual));
    }

    private static byte[] clean() throws IOException
    {
        return Base64.getDecoder().decode(vectors().getAsJsonObject("jpegs").get("clean").getAsString());
    }

    /** The bytes of a file vector (build_exchange_vectors._input_bytes). */
    static byte[] input(final JsonObject spec) throws IOException
    {
        byte[] data = spec.has("utf8") ? spec.get("utf8").getAsString().getBytes(StandardCharsets.UTF_8)
                                       : Base64.getDecoder().decode(spec.get("base64").getAsString());
        if (spec.has("picture_bytes"))
        {
            final JsonObject obj = JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject();
            final byte[] picture = Arrays.copyOf(clean(), spec.get("picture_bytes").getAsInt());
            obj.addProperty("picture", Base64.getEncoder().encodeToString(picture));
            data = obj.toString().getBytes(StandardCharsets.UTF_8);
        }
        if (spec.has("pad_spaces"))
        {
            final int pad = spec.get("pad_spaces").getAsInt();
            final byte[] padded = Arrays.copyOf(data, data.length + pad);
            Arrays.fill(padded, data.length, padded.length, (byte) ' ');
            data = padded;
        }
        return data;
    }

    // ---- the vectors ----

    @Test
    public void the_limits_are_those_of_the_tokens() throws IOException
    {
        final JsonObject limits = vectors().getAsJsonObject("limits");
        assertEquals(limits.get("file-max-bytes").getAsInt(), KqExchange.FILE_MAX_BYTES);
        assertEquals(limits.get("depth-max").getAsInt(), KqExchange.DEPTH_MAX);
        assertEquals(limits.get("link-payload-max-bytes").getAsInt(), KqExchange.LINK_PAYLOAD_MAX_BYTES);
        assertEquals(limits.get("link-qr-max-chars").getAsInt(), KqExchange.LINK_QR_MAX_CHARS);
        final JsonObject tokens = read(TOKENS);
        assertEquals(limits, tokens.getAsJsonObject("exchange"));
        final JsonObject scale = tokens.getAsJsonObject("type-scale");
        final JsonObject message = scale.getAsJsonObject("message");
        final JsonObject size = scale.getAsJsonObject("interface");
        assertEquals(message.get("min").getAsDouble(), KqExchange.MESSAGE_MIN, 0);
        assertEquals(message.get("max").getAsDouble(), KqExchange.MESSAGE_MAX, 0);
        assertEquals(message.get("step").getAsDouble(), KqExchange.MESSAGE_STEP, 0);
        assertEquals(size.get("min").getAsDouble(), KqExchange.INTERFACE_MIN, 0);
        assertEquals(size.get("max").getAsDouble(), KqExchange.INTERFACE_MAX, 0);
        assertEquals(size.get("step").getAsDouble(), KqExchange.INTERFACE_STEP, 0);
    }

    @Test
    public void numbers_are_written_as_the_vectors_write_them() throws IOException
    {
        final JsonArray numbers = vectors().getAsJsonArray("numbers");
        assertEquals(12, numbers.size());
        for (final JsonElement item : numbers)
        {
            final JsonObject number = item.getAsJsonObject();
            assertEquals(number.toString(), number.get("text").getAsString(),
                         KqExchange.numberText(number.get("value").getAsDouble()));
        }
    }

    @Test
    public void every_export_gives_the_look_the_link_and_the_code_of_the_vectors() throws Exception
    {
        final JsonArray exports = vectors().getAsJsonArray("exports");
        assertEquals(9, exports.size());
        for (final JsonElement item : exports)
        {
            export(item.getAsJsonObject());
        }
    }

    /**
     * An export vector: the look of its document, the link character for character, whether it is shown as a code,
     * the look the link gives back, and this client's own file of that look reading back to it; the look.
     */
    private static Map<String, Object> export(final JsonObject export) throws Exception
    {
        final byte[] picture = clean();
        final String name = export.get("case").getAsString();
        final boolean include = export.get("include_photo").getAsBoolean();
        final Map<String, Object> look = KqExchange.lookOf(document(export.get("document")), include);
        assertSame(name + " look", look(export.get("look")), look);
        final String link = KqExchange.linkOf(look);
        assertEquals(name + " link", export.get("link").getAsString(), link);
        assertEquals(name + " qr", export.get("qr").getAsBoolean(), KqExchange.qrOffered(link));
        final KqExchange.Read fromLink = KqExchange.readLink(link);
        assertTrue(name + " link reads", fromLink.ok);
        assertSame(name + " link look", look(export.get("link_look")), fromLink.look);
        // This client's own file of that look reads back to the same look, its picture with it.
        final KqExchange.Read back = KqExchange.readFile(KqExchange.fileBytes(look, include ? picture : null));
        assertTrue(name + " file reads back: " + back.code, back.ok);
        assertSame(name + " file look", look, back.look);
        if (include)
        {
            assertArrayEquals(name + " picture", picture, back.picture);
        }
        else
        {
            assertNull(name + " no picture", back.picture);
        }
        return look;
    }

    @Test
    public void every_file_reads_as_the_vectors_say() throws IOException
    {
        final JsonArray files = vectors().getAsJsonArray("files");
        assertTrue(files.size() >= 63);
        for (final JsonElement item : files)
        {
            file(item.getAsJsonObject());
        }
    }

    /** A file vector: its refusal, or its look and whether its picture is read. */
    private static void file(final JsonObject file) throws IOException
    {
        final String name = file.get("case").getAsString();
        final KqExchange.Read read = KqExchange.readFile(input(file.getAsJsonObject("input")));
        assertEquals(name + " ok (" + read.code + "/" + read.detail + ")", file.get("ok").getAsBoolean(), read.ok);
        if (read.ok)
        {
            assertSame(name + " look", look(file.get("look")), read.look);
            assertEquals(name + " picture", file.get("picture").getAsBoolean(), read.picture != null);
        }
        else
        {
            assertEquals(name + " code", file.get("code").getAsString(), read.code);
        }
    }

    @Test
    public void every_link_reads_as_the_vectors_say() throws IOException
    {
        final JsonArray links = vectors().getAsJsonArray("links");
        assertEquals(17, links.size());
        for (final JsonElement item : links)
        {
            final JsonObject link = item.getAsJsonObject();
            final String name = link.get("case").getAsString();
            final KqExchange.Read read = KqExchange.readLink(link.get("input").getAsString());
            assertEquals(name + " ok (" + read.code + ")", link.get("ok").getAsBoolean(), read.ok);
            if (read.ok)
            {
                assertSame(name + " look", look(link.get("look")), read.look);
                assertNull(name + " a link never holds a picture", read.picture);
            }
            else
            {
                assertEquals(name + " code", link.get("code").getAsString(), read.code);
            }
        }
    }

    @Test
    public void apply_writes_exactly_what_the_vectors_write() throws Exception
    {
        final JsonArray applies = vectors().getAsJsonArray("applies");
        assertEquals(6, applies.size());
        for (final JsonElement item : applies)
        {
            apply(item.getAsJsonObject());
        }
    }

    /** An apply vector: the document Apply writes, exactly. */
    private static void apply(final JsonObject apply) throws Exception
    {
        final String name = apply.get("case").getAsString();
        final String photoId = apply.get("photo_id").isJsonNull() ? null : apply.get("photo_id").getAsString();
        String[] samples = null;
        if (!apply.get("samples").isJsonNull())
        {
            final JsonArray array = apply.getAsJsonArray("samples");
            samples = new String[array.size()];
            for (int i = 0; i < samples.length; i++)
            {
                samples[i] = array.get(i).getAsString();
            }
        }
        final JSONObject written = KqExchange.applyLook(document(apply.get("document")), look(apply.get("look")),
                                                        photoId, samples);
        assertSame(name, plain(apply.get("written")), plain(JsonParser.parseString(written.toString())));
    }

    // ---- the colours of the whole app (task 56, vectors "app") ----

    /**
     * A person's bars and screens travel as the seeds of the conversation do; a file whose custom holds them alone is
     * version 2 (file_version), any other stays at 1, and a link stays at 1 with them.
     */
    @Test
    public void bars_and_screens_travel_and_a_file_of_them_alone_is_version_2() throws Exception
    {
        final JsonArray exports = vectors().getAsJsonObject("app").getAsJsonArray("exports");
        assertEquals(3, exports.size());
        int two = 0;
        for (final JsonElement item : exports)
        {
            final JsonObject export = item.getAsJsonObject();
            final String name = export.get("case").getAsString();
            final Map<String, Object> look = export(export);
            final int version = export.get("file_version").getAsInt();
            assertEquals(name + " file version", version, KqExchange.fileVersion(look));
            final JsonObject file = JsonParser.parseString(
                    new String(KqExchange.fileBytes(look, null), StandardCharsets.US_ASCII)).getAsJsonObject();
            assertEquals(name + " the version written", version, file.get("version").getAsInt());
            assertTrue(name + " a link stays at 1", export.get("link").getAsString().contains("/a#1."));
            two += version == 2 ? 1 : 0;
        }
        assertEquals(1, two);
    }

    /** A file of version 2 is read; bars and screens are read as the seeds are, a damaged one refused. */
    @Test
    public void a_file_of_bars_and_screens_reads_as_the_vectors_say() throws IOException
    {
        final JsonArray files = vectors().getAsJsonObject("app").getAsJsonArray("files");
        assertEquals(6, files.size());
        for (final JsonElement item : files)
        {
            file(item.getAsJsonObject());
        }
        assertEquals(2, KqExchange.APP_ONLY_VERSION);
    }

    /** Apply of a look takes its bars and screens with it, and an authored theme takes the device's away. */
    @Test
    public void apply_writes_bars_and_screens_as_the_vectors_write() throws Exception
    {
        final JsonArray applies = vectors().getAsJsonObject("app").getAsJsonArray("applies");
        assertEquals(2, applies.size());
        for (final JsonElement item : applies)
        {
            apply(item.getAsJsonObject());
        }
    }

    /**
     * Task 56: the look the Fix of an import writes again (withCustom) keeps the look's bars and screens on each side
     * as they held, the other keys of the look as they were; a side chosen with its own bars or screens takes those,
     * and a look whose sides keep nothing but bars and screens still has its custom.
     */
    @Test
    public void with_custom_keeps_the_bars_and_screens_of_each_side_and_takes_those_chosen()
    {
        final String[][] cases = {
                // the look's custom, the base chosen, the side chosen light, dark, the custom written
                {"{\"base\":\"air\",\"light\":{\"accent\":\"#2a6fdb\",\"screens\":\"#fffcf7\"},"
                 + "\"dark\":{\"bars\":\"#262626\"}}",
                 "air", "{\"accent\":\"#1f5fcc\"}", "{}",
                 "{\"base\":\"air\",\"light\":{\"accent\":\"#1f5fcc\",\"screens\":\"#fffcf7\"},"
                 + "\"dark\":{\"bars\":\"#262626\"}}"},
                {"{\"base\":\"air\",\"accent\":\"#2a6fdb\",\"bars\":\"#ffffff\"}",
                 "air", "{\"bars\":\"#808080\"}", "{\"accent\":\"#1f5fcc\"}",
                 "{\"base\":\"air\",\"light\":{\"bars\":\"#808080\"},"
                 + "\"dark\":{\"accent\":\"#1f5fcc\",\"bars\":\"#ffffff\"}}"},
                {"{\"base\":\"sand\",\"light\":{\"bars\":\"#ffffff\"}}", "sand", "{}", "{}",
                 "{\"base\":\"sand\",\"light\":{\"bars\":\"#ffffff\"}}"},
                {"{\"base\":\"sand\",\"light\":{\"accent\":\"#2a6fdb\"}}", "sand", "{}", "{}", "null"},
        };
        for (final String[] item : cases)
        {
            final Map<String, Object> given = new LinkedHashMap<>();
            given.put("mode", "system");
            given.put("theme", "custom");
            given.put("custom", look(JsonParser.parseString(item[0])));
            given.put("density", "compact");
            final Map<String, Object> written = KqExchange.withCustom(given, item[1], strings(item[2]),
                                                                      strings(item[3]));
            assertEquals(item[0], Arrays.asList("mode", "theme", "custom", "density"),
                         new ArrayList<>(written.keySet()));
            assertEquals(item[0], "compact", written.get("density"));
            assertEquals(item[0], "null".equals(item[4]) ? null : look(JsonParser.parseString(item[4])),
                         written.get("custom"));
        }
    }

    private static Map<String, String> strings(final String json)
    {
        final Map<String, String> out = new LinkedHashMap<>();
        for (final Map.Entry<String, JsonElement> entry : JsonParser.parseString(json).getAsJsonObject().entrySet())
        {
            out.put(entry.getKey(), entry.getValue().getAsString());
        }
        return out;
    }

    @Test
    public void a_code_is_offered_up_to_its_edge() throws IOException
    {
        for (final JsonElement item : vectors().getAsJsonArray("qr"))
        {
            final JsonObject qr = item.getAsJsonObject();
            final StringBuilder link = new StringBuilder();
            for (int i = 0; i < qr.get("chars").getAsInt(); i++)
            {
                link.append('x');
            }
            assertEquals(qr.toString(), qr.get("offered").getAsBoolean(), KqExchange.qrOffered(link.toString()));
        }
    }

    @Test
    public void the_size_of_a_jpeg_is_that_of_its_frame_header() throws IOException
    {
        final JsonArray sizes = vectors().getAsJsonArray("jpeg_sizes");
        assertEquals(5, sizes.size());
        for (final JsonElement item : sizes)
        {
            final JsonObject size = item.getAsJsonObject();
            final int[] got = KqExchange.jpegSize(Base64.getDecoder().decode(size.get("base64").getAsString()));
            if (size.get("size").isJsonNull())
            {
                assertNull(size.get("case").getAsString(), got);
            }
            else
            {
                final JsonArray expected = size.getAsJsonArray("size");
                assertArrayEquals(size.get("case").getAsString(),
                                  new int[]{expected.get(0).getAsInt(), expected.get(1).getAsInt()}, got);
            }
        }
    }

    // ---- what a client adds ----

    /** A stream that says nothing of its length and gives one byte more than the cap, in small pieces. */
    private static final class Endless extends InputStream
    {
        long given = 0;

        @Override
        public int read()
        {
            given++;
            return ' ';
        }

        @Override
        public int read(final byte[] into, final int offset, final int length)
        {
            final int count = Math.min(length, 1000);
            Arrays.fill(into, offset, offset + count, (byte) ' ');
            given += count;
            return count;
        }

        @Override
        public int available()
        {
            // Never trusted: a provider may say anything here.
            return 0;
        }
    }

    @Test
    public void a_stream_is_read_in_bounded_chunks_and_stops_past_the_cap() throws Exception
    {
        final Endless endless = new Endless();
        try
        {
            KqExchange.readCapped(endless);
            fail("an endless stream is too large");
        }
        catch (KqExchange.Refused refused)
        {
            assertEquals(KqExchange.TOO_LARGE, refused.code);
        }
        // It stops at the first byte past the cap: nothing more is read, nothing more is held.
        assertEquals(KqExchange.FILE_MAX_BYTES + 1, endless.given);
        final byte[] exact = new byte[KqExchange.FILE_MAX_BYTES];
        Arrays.fill(exact, (byte) ' ');
        assertEquals(KqExchange.FILE_MAX_BYTES, KqExchange.readCapped(new ByteArrayInputStream(exact)).length);
    }

    @Test
    public void the_name_of_a_file_is_the_date_of_the_export_and_nothing_of_the_person()
    {
        assertEquals("appearance-2026-12-09.khandaq-appearance", KqExchange.fileName(LocalDate.of(2026, 12, 9)));
        assertEquals("application/octet-stream", KqExchange.MIME);
    }

    /**
     * The links of the vectors whose envelope and check hold and whose letter is a (as exchange.read_link goes on past
     * links.parse_link's unsupported_kind), measured with the reference: the router sends these to the preview.
     */
    private static final List<String> NOT_LOOK_LINKS = Arrays.asList(
            "a check that does not match", "two fields", "a person's link is not a look (the example of docs/LINKS.md)",
            "another kind", "another site");

    @Test
    public void a_look_link_is_told_from_the_links_of_people_and_groups() throws IOException
    {
        int looks = 0;
        for (final JsonElement item : vectors().getAsJsonArray("links"))
        {
            final JsonObject link = item.getAsJsonObject();
            final String name = link.get("case").getAsString();
            final boolean expected = !NOT_LOOK_LINKS.contains(name);
            assertEquals(name, expected, KqExchange.isLookLink(link.get("input").getAsString()));
            looks += expected ? 1 : 0;
        }
        assertEquals(12, looks);
        assertFalse(KqExchange.isLookLink(null));
        assertFalse(KqExchange.isLookLink(""));
        assertFalse(KqExchange.isLookLink("not a link"));
    }

    @Test
    public void a_refused_link_says_the_words_of_the_links_error_screen()
    {
        assertEquals(KhandaqLink.MESSAGE_DAMAGED, KqExchange.linkMessage(KqExchange.DAMAGED));
        assertEquals(KhandaqLink.MESSAGE_UPDATE, KqExchange.linkMessage(KqExchange.NEWER));
        assertEquals(KhandaqLink.MESSAGE_UPDATE, KqExchange.linkMessage(KhandaqLink.CODE_UNSUPPORTED_VERSION));
        assertEquals(KhandaqLink.MESSAGE_NOT_KHANDAQ, KqExchange.linkMessage(KhandaqLink.CODE_FOREIGN_HOST));
        assertNull(KqExchange.linkMessage(KhandaqLink.CODE_EMPTY));
    }

    @Test
    public void the_reader_takes_what_json_loads_takes_beyond_the_vectors() throws Exception
    {
        // A whole number of more digits than Python reads is refused as json.loads refuses it.
        final StringBuilder digits = new StringBuilder("{\"format\":\"khandaq-appearance\",\"version\":1,\"x\":");
        for (int i = 0; i < 4301; i++)
        {
            digits.append('1');
        }
        digits.append('}');
        assertEquals(KqExchange.DAMAGED,
                     KqExchange.readFile(digits.toString().getBytes(StandardCharsets.UTF_8)).code);
        // A top-level value that is not an object is valid JSON: not an appearance, not damaged.
        assertEquals(KqExchange.NOT_APPEARANCE, KqExchange.readFile("5".getBytes(StandardCharsets.UTF_8)).code);
        assertEquals(KqExchange.NOT_APPEARANCE, KqExchange.readFile("\"x\"".getBytes(StandardCharsets.UTF_8)).code);
        assertEquals(KqExchange.DAMAGED, KqExchange.readFile("5x".getBytes(StandardCharsets.UTF_8)).code);
        // Escapes, -0 and an exponent with a sign, as json.loads reads them.
        final Object parsed = KqExchange.parseJson(
                "{\"a\":\"\\\"\\\\\\/\\b\\f\\n\\r\\t\\u00e9\",\"b\":-0,\"c\":1E+2,\"d\":[]}".getBytes(
                        StandardCharsets.UTF_8));
        assertNotNull(parsed);
        final Map<?, ?> map = (Map<?, ?>) parsed;
        assertEquals("\"\\/\b\f\n\r\t\u00e9", map.get("a"));
        assertEquals(0L, map.get("b"));
        assertEquals(100.0, map.get("c"));
        assertEquals(new ArrayList<>(), map.get("d"));
        for (final String bad : new String[]{"{\"a\":\"\\x\"}", "{\"a\":\"\\u12\"}", "{\"a\":1.}", "{\"a\":-}",
                                             "{\"a\":.5}", "{\"a\":+1}", "{'a':1}", "{\"a\":1 /* c */}",
                                             "[1,]", "{\"a\" 1}", "nul", "{\"a\":tru}", "{\"a\":-Infinity}"})
        {
            try
            {
                KqExchange.parseJson(bad.getBytes(StandardCharsets.UTF_8));
                fail(bad);
            }
            catch (KqExchange.Refused refused)
            {
                assertEquals(bad, KqExchange.DAMAGED, refused.code);
            }
        }
    }

    /** A file of a look of the air theme, with {@code rest} after its theme. */
    private static byte[] edgeFile(final String rest)
    {
        return ("{\"format\":\"khandaq-appearance\",\"version\":1,\"mode\":\"light\",\"theme\":\"air\"" + rest + "}")
                .getBytes(StandardCharsets.UTF_8);
    }

    @Test
    public void a_number_just_past_its_edge_is_damaged_and_never_clamped()
    {
        // As exchange.py's _number reads them: within 1e-9 of an edge a number is read, further out it is damaged
        // however close it is. The vectors hold only numbers far out (3.0, 1.5).
        final String pattern = ",\"background\":{\"kind\":\"pattern\",\"pattern\":\"khatam\",\"intensity\":";
        final String[][] cases = {
                {",\"type\":{\"message\":2.0}", null},
                {",\"type\":{\"message\":2.0000000001}", null},
                {",\"type\":{\"message\":2.0001}", "type.message"},
                {",\"type\":{\"message\":0.8}", null},
                {",\"type\":{\"message\":0.7999}", "type.message"},
                {pattern + "1.0}", null},
                {pattern + "1.0001}", "background.intensity"},
                {pattern + "-0.0001}", "background.intensity"}};
        for (final String[] item : cases)
        {
            final KqExchange.Read read = KqExchange.readFile(edgeFile(item[0]));
            if (item[1] == null)
            {
                assertTrue(item[0], read.ok);
            }
            else
            {
                assertEquals(item[0], KqExchange.DAMAGED, read.code);
                assertEquals(item[0], item[1], read.detail);
            }
        }
    }

    @Test
    public void a_file_is_too_large_one_byte_past_its_cap_and_not_at_it() throws Exception
    {
        // exchange.py: len(data) > file-max-bytes. The vector of a file too large is far past the cap.
        final byte[] look = edgeFile("");
        final byte[] atCap = new byte[KqExchange.FILE_MAX_BYTES];
        Arrays.fill(atCap, (byte) ' ');
        System.arraycopy(look, 0, atCap, 0, look.length);
        assertTrue(KqExchange.readFile(atCap).ok);
        final byte[] pastCap = Arrays.copyOf(atCap, KqExchange.FILE_MAX_BYTES + 1);
        pastCap[KqExchange.FILE_MAX_BYTES] = ' ';
        assertEquals(KqExchange.TOO_LARGE, KqExchange.readFile(pastCap).code);
        // Read from a stream, as Choose a file reads it: the cap itself comes in whole, one byte more stops it.
        assertEquals(KqExchange.FILE_MAX_BYTES, KqExchange.readCapped(new ByteArrayInputStream(atCap)).length);
        try
        {
            KqExchange.readCapped(new ByteArrayInputStream(pastCap));
            fail("one byte past the cap was read");
        }
        catch (KqExchange.Refused refused)
        {
            assertEquals(KqExchange.TOO_LARGE, refused.code);
        }
    }

    /** A link of kind a whose payload is {@code payload}, its check right. */
    private static String edgeLink(final byte[] payload)
    {
        final String before = KqExchange.LINK_VERSION + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(
                payload);
        return "https://" + KhandaqLink.HOST + "/" + KqExchange.LINK_KIND + "#" + before + "."
               + KhandaqLink.linkCheck(KqExchange.LINK_KIND, before);
    }

    @Test
    public void a_link_is_damaged_one_byte_of_payload_past_its_cap_and_not_at_it()
    {
        // exchange.py: a payload of link-payload-max-bytes is read, one byte more is damaged ("payload"). The
        // vector of a payload above its limit is far past it.
        final byte[] look = "{\"mode\":\"dark\"}".getBytes(StandardCharsets.UTF_8);
        final byte[] atCap = new byte[KqExchange.LINK_PAYLOAD_MAX_BYTES];
        Arrays.fill(atCap, (byte) ' ');
        System.arraycopy(look, 0, atCap, 0, look.length);
        assertTrue(KqExchange.readLink(edgeLink(atCap)).ok);
        final byte[] pastCap = Arrays.copyOf(atCap, KqExchange.LINK_PAYLOAD_MAX_BYTES + 1);
        pastCap[KqExchange.LINK_PAYLOAD_MAX_BYTES] = ' ';
        final KqExchange.Read past = KqExchange.readLink(edgeLink(pastCap));
        assertEquals(KqExchange.DAMAGED, past.code);
        assertEquals("payload", past.detail);
    }

    @Test
    public void a_byte_order_mark_is_refused_as_the_reference_refuses_it()
    {
        // exchange.py refuses a text that starts with U+FEFF as damaged, "bom", in a file and in the payload of a
        // link. The strict reader would refuse it too, as malformed: only the detail tells the check ran. No vector
        // holds one.
        final byte[] look = edgeFile("");
        final byte[] marked = new byte[look.length + 3];
        marked[0] = (byte) 0xef;
        marked[1] = (byte) 0xbb;
        marked[2] = (byte) 0xbf;
        System.arraycopy(look, 0, marked, 3, look.length);
        assertTrue(KqExchange.readFile(look).ok);
        final KqExchange.Read file = KqExchange.readFile(marked);
        assertEquals(KqExchange.DAMAGED, file.code);
        assertEquals("bom", file.detail);
        final KqExchange.Read link = KqExchange.readLink(
                edgeLink("ï»¿{\"mode\":\"dark\"}".getBytes(StandardCharsets.ISO_8859_1)));
        assertEquals(KqExchange.DAMAGED, link.code);
        assertEquals("bom", link.detail);
    }
}
