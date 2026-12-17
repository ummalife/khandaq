package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner task 4): the media album rules against the vectors every client shares (media_album_vectors.py, section
 * 7 of DESIGN-media-albums.md). The vectors are copied into the test resources as the script prints them with --json;
 * the copy is frozen by the script's own digest, so a copy that drifts from the script fails here, and the script
 * re-derives and checks itself with --check.
 */
public class MediaAlbumVectorsTest
{
    /** media_album_vectors.py EXPECTED_DIGEST: the sha256 of the canonical JSON of the vectors. */
    static final String FROZEN_DIGEST = "3f7bbf338699804ae742a9edfe9281e767143439ed1d64ac8f7b49ce13e3eb7c";
    /** media_album_vectors.py EXPECTED_PHONE_DIGEST: the phones' drawn cells, the gap of 3 (section 4.1, 17.12.2026). */
    static final String PHONE_DIGEST = "187c23820694b876a5ea5cbc09fd00f2df6dd3faed68f264642c42719aeccf80";

    private static JsonObject vectors()
    {
        return JsonParser.parseString(resource()).getAsJsonObject();
    }

    private static String resource()
    {
        return resource("media_album_vectors.json");
    }

    private static JsonObject phoneVectors()
    {
        return JsonParser.parseString(resource("media_album_phone_vectors.json")).getAsJsonObject();
    }

    private static String resource(final String name)
    {
        try (InputStream in = MediaAlbumVectorsTest.class.getResourceAsStream("/" + name))
        {
            assertNotNull(name + " in the test resources", in);
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0)
            {
                out.write(buffer, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new AssertionError(e);
        }
    }

    // ---- the copy is the script's ----

    @Test
    public void copy_is_frozen_by_the_scripts_digest() throws Exception
    {
        assertEquals(FROZEN_DIGEST, sha256(canonical(vectors())));
    }

    @Test
    public void script_checks_itself_and_names_the_same_digest() throws Exception
    {
        final File script = script();
        final String source = new String(Files.readAllBytes(script.toPath()), StandardCharsets.UTF_8);
        assertTrue("the script's frozen digest", source.contains("EXPECTED_DIGEST = \"" + FROZEN_DIGEST + "\""));
        final Process process = new ProcessBuilder("python3", "-I", script.getAbsolutePath(), "--check")
                .redirectErrorStream(true).start();
        final String output;
        try (InputStream in = process.getInputStream())
        {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0)
            {
                out.write(buffer, 0, n);
            }
            output = new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
        assertTrue("--check ends", process.waitFor(60, TimeUnit.SECONDS));
        assertEquals(output, 0, process.exitValue());
        assertTrue(output, output.contains("221/221 checks match"));
        assertTrue(output, !output.contains("MISMATCH"));
    }

    @Test
    public void canonical_json_escapes_as_python_does()
    {
        final JsonElement value = JsonParser.parseString("{\"b\":[1,null,true],\"a\":\"\\u00e9\\ud83d\\udcf7\\n\\\"\"}");
        assertEquals("{\"a\":\"\\u00e9\\ud83d\\udcf7\\n\\\"\",\"b\":[1,null,true]}", canonical(value));
    }

    // ---- tags ----

    @Test
    public void tags_read_as_the_vectors_say()
    {
        int checked = 0;
        for (final JsonElement e : vectors().getAsJsonArray("tags"))
        {
            final JsonObject v = e.getAsJsonObject();
            final String name = v.get("name").getAsString();
            final MediaAlbum.Where where = "file".equals(v.get("where").getAsString())
                                           ? MediaAlbum.Where.FILE : MediaAlbum.Where.TEXT;
            final MediaAlbum.Tag tag = MediaAlbum.readTag(v.get("hex").getAsString(), where);
            if (v.get("read").isJsonNull())
            {
                assertNull(name, tag);
            }
            else
            {
                final JsonObject read = v.getAsJsonObject("read");
                assertNotNull(name, tag);
                assertEquals(name, read.get("album").getAsString(), tag.albumId);
                assertEquals(name, read.get("index").isJsonNull() ? -1 : read.get("index").getAsInt(), tag.index);
                assertEquals(name, read.get("count").getAsInt(), tag.count);
                assertEquals(name, read.get("videos").getAsInt(), tag.videos);
                assertEquals(name, read.get("caption").getAsBoolean(), tag.hasCaption);
            }
            checked++;
        }
        assertEquals(18, checked);
    }

    @Test
    public void made_tags_read_back()
    {
        final byte[] random = new byte[16];
        for (int i = 0; i < 16; i++)
        {
            random[i] = (byte) (0xA0 + i);
        }
        // The vector item-first: album 0102030405060708, index 0 of 3, one video, a caption.
        assertEquals("4B514101010203040506070800030101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF",
                     MediaAlbum.makeTag("0102030405060708", 0, 3, 1, true, random));
        final String caption = MediaAlbum.makeTag("0102030405060708", -1, 3, 1, true, random);
        assertEquals(-1, MediaAlbum.readTag(caption, MediaAlbum.Where.TEXT).index);
        assertNull(MediaAlbum.readTag(caption, MediaAlbum.Where.FILE));
    }

    // ---- the grid ----

    @Test
    public void grid_cells_and_canvas_as_the_vectors_say()
    {
        final JsonObject grids = vectors().getAsJsonObject("grids");
        // KHANDAQ (task 14, 03.12.2026): 2 to 20, the rows of three and four from 11.
        for (int n = MediaAlbum.MIN_COUNT; n <= MediaAlbum.MAX_COUNT; n++)
        {
            final JsonObject g = grids.getAsJsonObject(Integer.toString(n));
            assertArrayEquals("n=" + n, ints(g.getAsJsonArray("cells")), MediaAlbum.gridCells(n));
            final JsonArray canvas = g.getAsJsonArray("canvas");
            assertEquals(600, canvas.get(0).getAsInt());
            assertEquals("n=" + n, canvas.get(1).getAsInt(), MediaAlbum.canvasHeight(n));
        }
        assertEquals(19, grids.size());
        assertEquals(20, MediaAlbum.MAX_COUNT);
        assertEquals(0, MediaAlbum.gridCells(21).length);
    }

    @Test
    public void drawn_cells_as_the_vectors_say()
    {
        int checked = 0;
        for (final JsonElement e : vectors().getAsJsonArray("drawn"))
        {
            final JsonObject v = e.getAsJsonObject();
            final MediaAlbum.Drawn drawn = MediaAlbum.drawnCells(v.get("n").getAsInt(), v.get("width").getAsInt(),
                                                                 v.get("mirrored").getAsBoolean());
            assertEquals(v.toString(), v.get("height").getAsInt(), drawn.height);
            assertArrayEquals(v.toString(), ints(v.getAsJsonArray("cells")), drawn.cells);
            checked++;
        }
        assertEquals(45, checked);
    }

    // ---- the phones' gap (section 4.1, redesign v2, 17.12.2026) ----

    @Test
    public void the_phones_copy_is_frozen_by_its_own_digest() throws Exception
    {
        assertEquals(PHONE_DIGEST, sha256(canonical(phoneVectors())));
        final String source = new String(Files.readAllBytes(script().toPath()), StandardCharsets.UTF_8);
        assertTrue(source.contains("EXPECTED_PHONE_DIGEST = \"" + PHONE_DIGEST + "\""));
    }

    /**
     * The phones draw the cells 3 apart: a side that touches another cell gives up 1 on the cell's leading and top
     * sides and 2 on its trailing and bottom sides, the right side leading in Arabic; the desktop's vectors above stay
     * at 2.
     */
    @Test
    public void the_phones_drawn_cells_as_their_vectors_say()
    {
        final JsonObject phone = phoneVectors();
        final int lead = phone.getAsJsonObject("gap").get("lead").getAsInt();
        final int trail = phone.getAsJsonObject("gap").get("trail").getAsInt();
        assertEquals(1, lead);
        assertEquals(2, trail);
        int checked = 0;
        for (final JsonElement e : phone.getAsJsonArray("drawn"))
        {
            final JsonObject v = e.getAsJsonObject();
            final MediaAlbum.Drawn drawn = MediaAlbum.drawnCells(v.get("n").getAsInt(), v.get("width").getAsInt(),
                                                                 v.get("mirrored").getAsBoolean(), lead, trail);
            assertEquals(v.toString(), v.get("height").getAsInt(), drawn.height);
            assertArrayEquals(v.toString(), ints(v.getAsJsonArray("cells")), drawn.cells);
            checked++;
        }
        assertEquals(44, checked);
        for (final JsonElement e : phone.getAsJsonArray("shaped"))
        {
            final JsonObject v = e.getAsJsonObject();
            final JsonArray given = v.getAsJsonArray("shapes");
            final int[] shapes = new int[given.size()];
            for (int i = 0; i < shapes.length; i++)
            {
                shapes[i] = given.get(i).getAsInt();
            }
            final MediaAlbum.Drawn drawn = MediaAlbum.drawnShapedCells(shapes, v.get("width").getAsInt(),
                                                                       v.get("mirrored").getAsBoolean(), lead, trail);
            assertEquals(v.toString(), v.get("height").getAsInt(), drawn.height);
            assertArrayEquals(v.toString(), ints(v.getAsJsonArray("drawn")), drawn.cells);
            checked++;
        }
        assertEquals(46, checked);
    }

    /** The phone's media gap in whole pixels: 1 of its 3 parts, rounded, leads; the rest trails. */
    @Test
    public void the_phones_gap_in_pixels() throws Exception
    {
        assertArrayEquals(new int[]{1, 2}, MediaAlbum.phoneGap(3));
        assertArrayEquals(new int[]{2, 4}, MediaAlbum.phoneGap(6));
        assertArrayEquals(new int[]{3, 5}, MediaAlbum.phoneGap(8));
        assertArrayEquals(new int[]{3, 6}, MediaAlbum.phoneGap(9));
        final String ui = new String(Files.readAllBytes(
                new File("src/main/java/com/zoffcc/applications/trifa/MediaAlbumUi.java").toPath()), StandardCharsets.UTF_8);
        assertTrue(ui.contains("MediaAlbum.phoneGap(getResources().getDimensionPixelSize(R.dimen.kq_spacing_media_gap));"));
        assertTrue(ui.contains("MediaAlbum.drawnFor(count, shapes, width, mirrored, gap[0], gap[1]);"));
    }

    // ---- the shapes (section 4.3, task 14 part 2) ----

    /**
     * KHANDAQ (task 14, part 2, 03.12.2026): the shape of a picture, held from 1:2 to 2:1, and the grid of items by
     * their shapes: the rows of section 4.1, each as high as its shapes make it fill the width, the cell alone in its
     * row never taller than wide; drawn as the grid of section 4.1 is.
     */
    @Test
    public void shapes_lay_the_grid_out_as_the_vectors_say()
    {
        int checked = 0;
        for (final JsonElement e : vectors().getAsJsonArray("shapes"))
        {
            final JsonObject v = e.getAsJsonObject();
            assertEquals(v.toString(), v.get("q").getAsInt(),
                         MediaAlbum.shapeOf(v.get("width").getAsInt(), v.get("height").getAsInt()));
            checked++;
        }
        assertEquals(7, checked);
        assertEquals(0, MediaAlbum.shapeOf(0, 100));
        assertEquals(0, MediaAlbum.shapeOf(100, 0));

        checked = 0;
        int drawnChecked = 0;
        for (final JsonElement e : vectors().getAsJsonArray("shaped"))
        {
            final JsonObject v = e.getAsJsonObject();
            final JsonArray qs = v.getAsJsonArray("shapes");
            final int[] shapes = new int[qs.size()];
            for (int i = 0; i < shapes.length; i++)
            {
                shapes[i] = qs.get(i).getAsInt();
            }
            final MediaAlbum.Shaped shaped = MediaAlbum.shapedCells(shapes);
            assertArrayEquals(v.toString(), ints(v.getAsJsonArray("cells")), shaped.cells);
            assertEquals(v.toString(), v.getAsJsonArray("canvas").get(1).getAsInt(), shaped.height);
            if (v.has("width"))
            {
                final MediaAlbum.Drawn drawn = MediaAlbum.drawnShapedCells(shapes, v.get("width").getAsInt(),
                                                                           v.get("mirrored").getAsBoolean());
                assertArrayEquals(v.toString(), ints(v.getAsJsonArray("drawn")), drawn.cells);
                assertEquals(v.toString(), v.get("height").getAsInt(), drawn.height);
                drawnChecked++;
            }
            checked++;
        }
        assertEquals(9, checked);
        assertEquals(1, drawnChecked);

        // The rows of section 4.1 for every count the tag reads, and squares lay out as its grid does, but for 3.
        assertArrayEquals(new int[]{2}, MediaAlbum.rowsOf(2));
        assertArrayEquals(new int[]{1, 2}, MediaAlbum.rowsOf(3));
        assertArrayEquals(new int[]{2, 2, 3, 3}, MediaAlbum.rowsOf(10));
        assertArrayEquals(new int[]{3, 4, 4, 4}, MediaAlbum.rowsOf(15));
        assertArrayEquals(new int[]{4, 4, 4, 4, 4}, MediaAlbum.rowsOf(20));
        assertEquals(0, MediaAlbum.rowsOf(1).length);
        assertEquals(0, MediaAlbum.rowsOf(21).length);
        for (int n = MediaAlbum.MIN_COUNT; n <= MediaAlbum.MAX_COUNT; n++)
        {
            final int[] squares = new int[n];
            java.util.Arrays.fill(squares, 1000);
            final MediaAlbum.Shaped shaped = MediaAlbum.shapedCells(squares);
            assertEquals(n, shaped.cells.length);
            if (n != 3)
            {
                assertArrayEquals("n=" + n, MediaAlbum.gridCells(n), shaped.cells);
                assertEquals("n=" + n, MediaAlbum.canvasHeight(n), shaped.height);
            }
        }
        // A shape not held to 1:2 to 2:1, or a count outside 2..20, lays nothing out.
        assertEquals(0, MediaAlbum.shapedCells(new int[]{1000, 0}).cells.length);
        assertEquals(0, MediaAlbum.shapedCells(new int[]{2001, 1000}).cells.length);
        assertEquals(0, MediaAlbum.shapedCells(new int[]{1000}).cells.length);
        assertEquals(0, MediaAlbum.shapedCells(new int[21]).cells.length);
        assertEquals(0, MediaAlbum.shapedCells(null).cells.length);
    }

    // ---- names and words ----

    @Test
    public void names_as_the_vectors_say()
    {
        int checked = 0;
        for (final JsonElement e : vectors().getAsJsonArray("names"))
        {
            final JsonObject v = e.getAsJsonObject();
            assertEquals(strings(v.getAsJsonArray("sent")), MediaAlbum.distinctNames(strings(v.getAsJsonArray("names"))));
            checked++;
        }
        assertEquals(7, checked);
    }

    @Test
    public void notification_bodies_as_the_vectors_say()
    {
        int checked = 0;
        for (final JsonElement e : vectors().getAsJsonArray("bodies"))
        {
            final JsonObject v = e.getAsJsonObject();
            assertEquals(v.get("body").getAsString(),
                         MediaAlbum.alertText(v.get("count").getAsInt(), v.get("videos").getAsInt(), null,
                                              MediaAlbum.ENGLISH));
            checked++;
        }
        assertEquals(4, checked);
    }

    // ---- assembly ----

    @Test
    public void assembly_as_the_vectors_say()
    {
        int checked = 0;
        for (final JsonElement e : vectors().getAsJsonArray("assembly"))
        {
            final JsonObject v = e.getAsJsonObject();
            final String name = v.get("name").getAsString();
            final List<MediaAlbum.Row> rows = new ArrayList<>();
            for (final JsonElement r : v.getAsJsonArray("rows"))
            {
                final JsonObject row = r.getAsJsonObject();
                rows.add(new MediaAlbum.Row(row.get("n").getAsLong(), "file".equals(row.get("kind").getAsString()),
                                            row.get("author").getAsString(),
                                            row.get("id").isJsonNull() ? null : row.get("id").getAsString(),
                                            row.get("t").getAsLong(),
                                            row.has("plain") && !row.get("plain").isJsonNull()
                                            && row.get("plain").getAsBoolean(),
                                            (!row.has("moved") || row.get("moved").isJsonNull()) ? -1L
                                                                                      : row.get("moved").getAsLong()));
            }
            final MediaAlbum.Assembly got = MediaAlbum.assemble("person".equals(v.get("chat").getAsString()),
                                                                v.get("now").getAsLong(), rows);
            final JsonObject result = v.getAsJsonObject("result");
            final JsonArray grids = result.getAsJsonArray("grids");
            assertEquals(name, grids.size(), got.grids.size());
            for (int i = 0; i < grids.size(); i++)
            {
                final JsonObject want = grids.get(i).getAsJsonObject();
                final MediaAlbum.Grid grid = got.grids.get(i);
                assertEquals(name, want.get("anchor").getAsLong(), grid.anchor);
                assertEquals(name, want.get("album").getAsString(), grid.shape.albumId);
                assertEquals(name, want.get("author").getAsString(), grid.author);
                final List<Long> cells = new ArrayList<>();
                for (final JsonElement c : want.getAsJsonArray("cells"))
                {
                    cells.add(c.isJsonNull() ? -1L : c.getAsLong());
                }
                assertEquals(name, cells, grid.cells);
                assertEquals(name, want.get("caption").isJsonNull() ? -1L : want.get("caption").getAsLong(),
                             grid.caption);
            }
            final List<Long> hidden = new ArrayList<>();
            for (final JsonElement h : result.getAsJsonArray("hidden"))
            {
                hidden.add(h.getAsLong());
            }
            assertEquals(name, hidden, got.hidden);
            checked++;
        }
        assertEquals(19, checked);
    }

    // ---- helpers ----

    /** media_album_vectors.py at the root of the checkout, found from the module's directory. */
    static File script()
    {
        File dir = new File("").getAbsoluteFile();
        while (dir != null)
        {
            final File candidate = new File(dir, "media_album_vectors.py");
            if (candidate.isFile())
            {
                return candidate;
            }
            dir = dir.getParentFile();
        }
        throw new AssertionError("media_album_vectors.py not found above " + new File("").getAbsolutePath());
    }

    private static int[][] ints(final JsonArray cells)
    {
        final int[][] out = new int[cells.size()][];
        for (int i = 0; i < cells.size(); i++)
        {
            final JsonArray cell = cells.get(i).getAsJsonArray();
            out[i] = new int[cell.size()];
            for (int j = 0; j < cell.size(); j++)
            {
                out[i][j] = cell.get(j).getAsInt();
            }
        }
        return out;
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

    static String sha256(final String text) throws Exception
    {
        final byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII));
        final StringBuilder out = new StringBuilder();
        for (final byte b : digest)
        {
            out.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
        }
        return out.toString();
    }

    /** json.dumps(value, sort_keys=True, separators=(",", ":"), ensure_ascii=True), as Python writes it. */
    static String canonical(final JsonElement value)
    {
        final StringBuilder out = new StringBuilder();
        write(out, value);
        return out.toString();
    }

    private static void write(final StringBuilder out, final JsonElement value)
    {
        if (value == null || value.isJsonNull())
        {
            out.append("null");
        }
        else if (value.isJsonObject())
        {
            final Map<String, JsonElement> sorted = new TreeMap<>();
            for (final Map.Entry<String, JsonElement> entry : value.getAsJsonObject().entrySet())
            {
                sorted.put(entry.getKey(), entry.getValue());
            }
            out.append('{');
            boolean first = true;
            for (final Map.Entry<String, JsonElement> entry : sorted.entrySet())
            {
                if (!first)
                {
                    out.append(',');
                }
                first = false;
                quote(out, entry.getKey());
                out.append(':');
                write(out, entry.getValue());
            }
            out.append('}');
        }
        else if (value.isJsonArray())
        {
            out.append('[');
            boolean first = true;
            for (final JsonElement element : value.getAsJsonArray())
            {
                if (!first)
                {
                    out.append(',');
                }
                first = false;
                write(out, element);
            }
            out.append(']');
        }
        else if (value.getAsJsonPrimitive().isString())
        {
            quote(out, value.getAsString());
        }
        else if (value.getAsJsonPrimitive().isBoolean())
        {
            out.append(value.getAsBoolean() ? "true" : "false");
        }
        else
        {
            // The vectors hold integers only; their lexical form is Python's.
            out.append(value.getAsJsonPrimitive().getAsString());
        }
    }

    private static void quote(final StringBuilder out, final String s)
    {
        out.append('"');
        for (int i = 0; i < s.length(); i++)
        {
            final char c = s.charAt(i);
            switch (c)
            {
                case '"':
                    out.append("\\\"");
                    break;
                case '\\':
                    out.append("\\\\");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                case '\b':
                    out.append("\\b");
                    break;
                case '\f':
                    out.append("\\f");
                    break;
                default:
                    if ((c < 0x20) || (c > 0x7E))
                    {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    }
                    else
                    {
                        out.append(c);
                    }
                    break;
            }
        }
        out.append('"');
    }
}
