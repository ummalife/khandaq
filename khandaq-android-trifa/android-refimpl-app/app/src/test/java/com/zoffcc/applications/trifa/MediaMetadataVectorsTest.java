package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (MED-25, docs/MEDIA-METADATA.md): the cleaner against every vector of tools/media-metadata, the vectors every
 * client runs: the kinds by their first bytes, the orientation of a TIFF, each case of JPEG, PNG, GIF, WebP and the ISO
 * base media files (MP4, QuickTime, HEIF) cleaned byte for byte or said to be unreadable, what is clean, and the rules
 * the cleaner writes (the TIFF of an orientation, the empty Exif item). Each case runs twice: on its bytes, and on a
 * file cleaned where it lies, as the copy for sending is. Version 2 (MED-26): the groups heif and otherVideos.
 */
public class MediaMetadataVectorsTest
{
    private static final String VECTORS = "../../../tools/media-metadata/media_metadata_vectors.json";
    private static JsonObject vectors;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @BeforeClass
    public static void load() throws Exception
    {
        vectors = JsonParser.parseString(new String(Files.readAllBytes(new File(VECTORS).toPath()),
                                                    StandardCharsets.UTF_8)).getAsJsonObject();
    }

    static byte[] hex(final String text)
    {
        final byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    @Test
    public void the_vectors_are_those_of_the_contract()
    {
        assertEquals("docs/MEDIA-METADATA.md", vectors.get("contract").getAsString());
    }

    @Test
    public void a_kind_is_told_by_its_first_bytes()
    {
        int seen = 0;
        for (final JsonElement element : vectors.getAsJsonArray("kinds"))
        {
            final JsonObject one = element.getAsJsonObject();
            final MediaMetadata.Kind kind = MediaMetadata.kindOf(hex(one.get("headHex").getAsString()));
            assertEquals(one.get("what").getAsString(), one.get("expectKind").getAsString(),
                         kind.name().toLowerCase(Locale.ROOT));
            seen++;
        }
        assertEquals(11, seen);
    }

    @Test
    public void the_orientation_of_a_tiff()
    {
        int seen = 0;
        for (final JsonElement element : vectors.getAsJsonArray("orientation"))
        {
            final JsonObject one = element.getAsJsonObject();
            assertEquals(one.get("what").getAsString(), one.get("expect").getAsInt(),
                         MediaMetadata.tiffOrientation(hex(one.get("tiffHex").getAsString())));
            seen++;
        }
        assertEquals(9, seen);
    }

    @Test
    public void the_rules_the_cleaner_writes()
    {
        final JsonObject rules = vectors.getAsJsonObject("rules");
        int seen = 0;
        for (final Map.Entry<String, JsonElement> entry : rules.getAsJsonObject("orientationTiffHex").entrySet())
        {
            assertArrayEquals(entry.getKey(), hex(entry.getValue().getAsString()),
                              MediaMetadata.orientationTiff(Integer.parseInt(entry.getKey())));
            seen++;
        }
        assertEquals(7, seen);
        assertArrayEquals(hex(rules.get("emptyExifItemHex").getAsString()), MediaMetadata.EMPTY_EXIF_ITEM);
        assertEquals(MediaMetadata.VP8X_EXIF_AND_XMP, rules.get("webpClearedFlags").getAsInt());
        int kept = 0;
        for (final JsonElement name : rules.getAsJsonArray("pngKept"))
        {
            assertTrue(name.getAsString(), MediaMetadata.PNG_KEPT.contains(name.getAsString()));
            kept++;
        }
        assertEquals(MediaMetadata.PNG_KEPT.size(), kept);
        // The ISO base media files of section 3.5, and version 2 for a HEIF or an AVIF picture (section 3.5.1).
        assertEquals(strings(rules, "bmffBlankedInMovie"), MediaMetadata.BLANKED);
        assertEquals(strings(rules, "bmffBlankedAtTop"), MediaMetadata.BLANKED_TOP);
        assertEquals(strings(rules, "bmffZeroedTimes"), MediaMetadata.TIMED);
        assertEquals(strings(rules, "bmffKeptHandlers"), MediaMetadata.KEPT_HANDLERS);
        assertEquals(rules.get("heifHandler").getAsString(), MediaMetadata.HEIF_HANDLER);
        assertEquals(strings(rules, "heifEmptiedItems"), MediaMetadata.HEIF_BLANKED_ITEMS);
        assertEquals(rules.get("heifInputs").getAsString(), MediaMetadata.HEIF_INPUTS);
        assertEquals(rules.get("heifAuxiliary").getAsString(), MediaMetadata.HEIF_AUXILIARY);
        assertEquals(strings(rules, "heifKeptAuxiliaryTypes"), MediaMetadata.HEIF_ALPHA);
        assertEquals(strings(rules, "heifDescriptions"), MediaMetadata.HEIF_DESCRIPTIONS);
        assertEquals(rules.get("heifHiddenFlag").getAsInt(), MediaMetadata.HEIF_HIDDEN);
        assertEquals(rules.get("heifDroppedReference").getAsString(), MediaMetadata.DROPPED_REFERENCE);
    }

    private static List<String> strings(final JsonObject rules, final String name)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement one : rules.getAsJsonArray(name))
        {
            out.add(one.getAsString());
        }
        return out;
    }

    private static List<Long> items(final JsonObject one, final String name)
    {
        final List<Long> out = new ArrayList<>();
        for (final JsonElement item : one.getAsJsonArray(name))
        {
            out.add(item.getAsLong());
        }
        return out;
    }

    private int runCases(final String section) throws Exception
    {
        int seen = 0;
        for (final JsonElement element : vectors.getAsJsonArray(section))
        {
            final JsonObject one = element.getAsJsonObject();
            final String what = section + ": " + one.get("what").getAsString();
            final byte[] in = hex(one.get("inHex").getAsString());
            assertEquals(what, one.get("kind").getAsString(),
                         MediaMetadata.kindOf(in).name().toLowerCase(Locale.ROOT));
            final File file = folder.newFile();
            Files.write(file.toPath(), in);
            final File scratch = new File(folder.getRoot(), ".scratch" + seen);
            if (one.get("expectUnreadable").getAsBoolean())
            {
                try
                {
                    MediaMetadata.strip(in);
                    fail(what + ": cleaned");
                }
                catch (MediaMetadata.Unreadable expected)
                {
                    // As the reference says.
                }
                try
                {
                    MediaMetadata.cleanFile(file, scratch);
                    fail(what + ": file cleaned");
                }
                catch (MediaMetadata.Unreadable expected)
                {
                    // The file stays as it was, and nothing is left beside it.
                    assertArrayEquals(what, in, Files.readAllBytes(file.toPath()));
                    assertFalse(what, scratch.exists());
                }
            }
            else
            {
                final byte[] expect = hex(one.get("expectHex").getAsString());
                final byte[] made = MediaMetadata.strip(in);
                assertArrayEquals(what, expect, made);
                assertArrayEquals(what + ": not a fixed point", made, MediaMetadata.strip(made));
                assertTrue(what, MediaMetadata.isClean(made));
                final MediaMetadata.Cleaned cleaned = MediaMetadata.cleanFile(file, scratch);
                assertArrayEquals(what + " (file)", expect, Files.readAllBytes(file.toPath()));
                assertEquals(what, java.util.Arrays.equals(in, expect) ? MediaMetadata.Cleaned.AS_IT_WAS
                                                                       : MediaMetadata.Cleaned.CHANGED, cleaned);
                assertFalse(what, scratch.exists());
                if (one.has("expectOrientation"))
                {
                    assertEquals(what, one.get("expectOrientation").getAsInt(), orientationOf(made));
                }
            }
            seen++;
        }
        return seen;
    }

    @Test
    public void jpeg_cases() throws Exception
    {
        assertEquals(23, runCases("jpeg"));
    }

    @Test
    public void png_cases() throws Exception
    {
        assertEquals(5, runCases("png"));
    }

    @Test
    public void gif_cases() throws Exception
    {
        assertEquals(3, runCases("gif"));
    }

    @Test
    public void webp_cases() throws Exception
    {
        assertEquals(4, runCases("webp"));
    }

    @Test
    public void bmff_cases() throws Exception
    {
        assertEquals(11, runCases("bmff"));
    }

    /**
     * Version 2 for a HEIF or an AVIF picture (section 3.5.1): every case cleaned byte for byte or said to be unreadable,
     * on its bytes and on a file in place; the items kept and dropped as the cleaner reads them; after cleaning, the
     * items hidden and the references.
     */
    @Test
    public void heif_cases() throws Exception
    {
        assertEquals(22, runCases("heif"));
        int seen = 0;
        for (final JsonElement element : vectors.getAsJsonArray("heif"))
        {
            final JsonObject one = element.getAsJsonObject();
            if (!one.has("expectKept"))
            {
                continue;
            }
            final String what = one.get("what").getAsString();
            final MediaMetadata.HeifParts parts = MediaMetadata.heifParts(hex(one.get("inHex").getAsString()));
            assertEquals(what, items(one, "expectKept"), new ArrayList<>(parts.kept));
            assertEquals(what, items(one, "expectDropped"), new ArrayList<>(parts.dropped));
            final byte[] made = hex(one.get("expectHex").getAsString());
            final MediaMetadata.HeifParts after = MediaMetadata.heifParts(made);
            if (one.has("expectHidden"))
            {
                assertEquals(what, items(one, "expectHidden"), after.hidden(made));
            }
            if (one.has("expectReferences"))
            {
                final List<String> references = new ArrayList<>();
                for (final JsonElement reference : one.getAsJsonArray("expectReferences"))
                {
                    references.add(reference.getAsString());
                }
                assertEquals(what, references, after.references());
            }
            seen++;
        }
        assertEquals(14, seen);
    }

    /**
     * Section 6 of version 2: a WebM, Matroska or AVI video is of kind other, is not cleaned and has no media name: it is
     * offered as a file (OutgoingMediaTest).
     */
    @Test
    public void a_webm_matroska_or_avi_video_is_no_media() throws Exception
    {
        int seen = 0;
        for (final JsonElement element : vectors.getAsJsonArray("otherVideos"))
        {
            final JsonObject one = element.getAsJsonObject();
            final String what = one.get("what").getAsString();
            final byte[] data = hex(one.get("hex").getAsString());
            assertEquals(what, one.get("expectKind").getAsString(),
                         MediaMetadata.kindOf(data).name().toLowerCase(Locale.ROOT));
            assertTrue(what, one.get("expectStem").isJsonNull() && one.get("expectExtension").isJsonNull());
            assertNull(what, MediaMetadata.mediaName(data));
            assertFalse(what, MediaMetadata.isClean(data));
            final File file = folder.newFile();
            Files.write(file.toPath(), data);
            final File scratch = new File(folder.getRoot(), ".other" + seen);
            try
            {
                MediaMetadata.cleanFile(file, scratch);
                fail(what + ": cleaned");
            }
            catch (MediaMetadata.Unreadable expected)
            {
                assertArrayEquals(what, data, Files.readAllBytes(file.toPath()));
                assertFalse(what, scratch.exists());
            }
            seen++;
        }
        assertEquals(3, seen);
    }

    @Test
    public void clean_means_that_cleaning_changes_nothing()
    {
        int seen = 0;
        for (final JsonElement element : vectors.getAsJsonArray("clean"))
        {
            final JsonObject one = element.getAsJsonObject();
            assertEquals(one.get("what").getAsString(), one.get("expectClean").getAsBoolean(),
                         MediaMetadata.isClean(hex(one.get("hex").getAsString())));
            seen++;
        }
        assertEquals(14, seen);
    }

    @Test
    public void a_media_item_is_named_by_its_bytes() throws Exception
    {
        int seen = 0;
        for (final JsonElement element : vectors.getAsJsonArray("names"))
        {
            final JsonObject one = element.getAsJsonObject();
            final String what = one.get("what").getAsString();
            final String[] name = MediaMetadata.mediaName(hex(one.get("hex").getAsString()));
            if (one.get("expectStem").isJsonNull())
            {
                assertTrue(what, name == null);
                assertTrue(what, one.get("expectExtension").isJsonNull());
            }
            else
            {
                assertTrue(what, name != null);
                assertEquals(what, one.get("expectStem").getAsString(), name[0]);
                assertEquals(what, one.get("expectExtension").getAsString(), name[1]);
            }
            seen++;
        }
        assertEquals(17, seen);
    }

    /** The orientation a cleaned JPEG or PNG says: its one Exif or eXIf, else 1. */
    static int orientationOf(final byte[] data)
    {
        final MediaMetadata.Kind kind = MediaMetadata.kindOf(data);
        if (kind == MediaMetadata.Kind.JPEG)
        {
            int i = 2;
            while (i + 4 <= data.length && (data[i] & 0xFF) == 0xFF && (data[i + 1] & 0xFF) != 0xDA)
            {
                final int length = ((data[i + 2] & 0xFF) << 8) | (data[i + 3] & 0xFF);
                if ((data[i + 1] & 0xFF) == 0xE1 && length >= 8 && data[i + 4] == 'E' && data[i + 5] == 'x')
                {
                    return MediaMetadata.tiffOrientation(java.util.Arrays.copyOfRange(data, i + 10, i + 2 + length));
                }
                i += 2 + length;
            }
            return 1;
        }
        if (kind == MediaMetadata.Kind.PNG)
        {
            int i = 8;
            while (i + 12 <= data.length)
            {
                final int length = ((data[i] & 0xFF) << 24) | ((data[i + 1] & 0xFF) << 16) | ((data[i + 2] & 0xFF) << 8)
                                   | (data[i + 3] & 0xFF);
                if (data[i + 4] == 'e' && data[i + 5] == 'X' && data[i + 6] == 'I' && data[i + 7] == 'f')
                {
                    return MediaMetadata.tiffOrientation(java.util.Arrays.copyOfRange(data, i + 8, i + 8 + length));
                }
                i += 12 + length;
            }
        }
        return 1;
    }
}
