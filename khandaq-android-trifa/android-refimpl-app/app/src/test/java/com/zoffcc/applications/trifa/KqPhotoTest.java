package com.zoffcc.applications.trifa;

import android.app.Application;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 16, stage 3, part 3, design/DESIGN.md "Your photo"): KqPhoto and the photo functions of KqBackground,
 * the port of tools/appearance/derive.py, against the vectors "backgrounds.photo" of theme_vectors.json whole: the
 * sizes, the attempts of the JPEG ladder (with an encoder that only returns sizes, so the ladder is walked without real
 * encodes), the blurs, the samples (within the tolerance), the samples an entry keeps, what a conversation draws when a
 * photo's file is or is not here, the sweeps, the entry a new photo starts as, and the markers of a file with whether
 * it is clean. Then what a client adds: the three box passes are the Gaussian of the blur and clamp the edges, the
 * markers that are not pixels are taken out of a file, the ladder stops at its floor, a new id is new, and the
 * constants are those of tokens.json. org.json is Android's, so the class runs under Robolectric.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class KqPhotoTest
{
    private static JsonObject vectors() throws IOException
    {
        return KqContrastTest.vectors().getAsJsonObject("backgrounds").getAsJsonObject("photo");
    }

    private static int tolerance() throws IOException
    {
        return KqContrastTest.vectors().get("tolerance").getAsInt();
    }

    private static int[] ints(final JsonArray array)
    {
        final int[] out = new int[array.size()];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = array.get(i).getAsInt();
        }
        return out;
    }

    private static List<String> strings(final JsonArray array)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement item : array)
        {
            out.add(item.getAsString());
        }
        return out;
    }

    // ---- sizes, attempts, blurs ----

    @Test
    public void a_picture_is_kept_upright_at_the_size_of_the_vectors() throws IOException
    {
        int checked = 0;
        for (final JsonElement item : vectors().getAsJsonArray("sizes"))
        {
            final JsonObject v = item.getAsJsonObject();
            final int width = v.get("width").getAsInt();
            final int height = v.get("height").getAsInt();
            final int orientation = v.get("orientation").getAsInt();
            final String what = width + "x" + height + " orientation " + orientation;
            assertArrayEquals("upright " + what, ints(v.getAsJsonArray("upright")),
                              KqPhoto.orientedSize(width, height, orientation));
            assertArrayEquals("kept " + what, ints(v.getAsJsonArray("kept")),
                              KqPhoto.photoSize(width, height, orientation, v.get("screen").getAsInt()));
            checked++;
        }
        assertEquals(11, checked);
    }

    @Test
    public void the_ladder_tries_the_attempts_of_the_vectors_in_order() throws IOException
    {
        int checked = 0;
        for (final JsonElement item : vectors().getAsJsonArray("attempts"))
        {
            final JsonObject v = item.getAsJsonObject();
            final List<KqPhoto.Attempt> expected = new ArrayList<>();
            for (final JsonElement a : v.getAsJsonArray("attempts"))
            {
                final JsonObject attempt = a.getAsJsonObject();
                expected.add(new KqPhoto.Attempt(attempt.get("quality").getAsInt(), attempt.get("width").getAsInt(),
                                                 attempt.get("height").getAsInt()));
            }
            final int width = v.get("width").getAsInt();
            final int height = v.get("height").getAsInt();
            assertEquals(width + "x" + height, expected, KqPhoto.jpegAttempts(width, height));

            // An encoder that returns sizes only: every attempt too large, so the ladder walks them all in order and
            // writes the last whatever its size.
            final List<KqPhoto.Attempt> tried = new ArrayList<>();
            final KqPhoto.Encoded last = KqPhoto.ladder(width, height, attempt -> {
                tried.add(attempt);
                return new byte[KqBackgroundTokens.PHOTO_MOST_BYTES + 1];
            });
            assertEquals(expected, tried);
            assertEquals(expected.get(expected.size() - 1), last.attempt);
            assertEquals(expected.size(), last.tried);
            checked++;
        }
        assertEquals(4, checked);
    }

    @Test
    public void the_ladder_writes_the_first_attempt_within_the_most_bytes_and_stops_at_its_floor() throws IOException
    {
        // At most 1.5 MB: the third attempt (quality 75) is the first that fits.
        final List<KqPhoto.Attempt> tried = new ArrayList<>();
        final KqPhoto.Encoded fits = KqPhoto.ladder(2532, 1899, attempt -> {
            tried.add(attempt);
            return new byte[attempt.quality > 75 ? KqBackgroundTokens.PHOTO_MOST_BYTES + 1
                                                 : KqBackgroundTokens.PHOTO_MOST_BYTES];
        });
        assertEquals(3, tried.size());
        assertEquals(new KqPhoto.Attempt(75, 2532, 1899), fits.attempt);
        assertEquals(KqBackgroundTokens.PHOTO_MOST_BYTES, fits.data.length);

        // The floor: no attempt's longer side is under 640, and the next shrink would be.
        for (final int[] size : new int[][]{{2560, 2560}, {2532, 13}, {700, 500}, {1, 1}})
        {
            final List<KqPhoto.Attempt> attempts = KqPhoto.jpegAttempts(size[0], size[1]);
            final KqPhoto.Attempt last = attempts.get(attempts.size() - 1);
            for (final KqPhoto.Attempt attempt : attempts.subList(6, attempts.size()))
            {
                assertTrue("at least 640 on the longer side: " + attempt,
                           Math.max(attempt.width, attempt.height) >= KqBackgroundTokens.PHOTO_LEAST_SIDE);
            }
            final int nextLonger = Math.max(KqPhoto.halfUp(last.width * KqBackgroundTokens.PHOTO_SHRINK),
                                            KqPhoto.halfUp(last.height * KqBackgroundTokens.PHOTO_SHRINK));
            assertTrue("the next one would be under the floor: " + last,
                       nextLonger < KqBackgroundTokens.PHOTO_LEAST_SIDE || attempts.size() == 6);
        }
    }

    @Test
    public void the_blur_is_the_standard_deviation_of_the_vectors() throws IOException
    {
        int checked = 0;
        for (final JsonElement item : vectors().getAsJsonArray("blurs"))
        {
            final JsonObject v = item.getAsJsonObject();
            assertEquals("blur " + v.get("blur") + " of " + v.get("longest"), v.get("sigma").getAsDouble(),
                         KqPhoto.blurSigma(v.get("blur").getAsInt(), v.get("longest").getAsInt()), 1e-9);
            checked++;
        }
        assertEquals(5, checked);
    }

    @Test
    public void a_picture_is_refused_by_its_size_only_where_the_decoder_reads_it_whole_as_the_vectors()
            throws IOException
    {
        int checked = 0;
        for (final JsonElement item : vectors().getAsJsonArray("sources"))
        {
            final JsonObject v = item.getAsJsonObject();
            assertEquals(v.toString(), v.get("refused").getAsBoolean(),
                         KqPhoto.photoTooLarge(v.get("width").getAsLong(), v.get("height").getAsLong(),
                                               v.get("decodes_smaller").getAsBoolean()));
            checked++;
        }
        assertEquals(6, checked);
        // Android's decoders read every format at a smaller size: no picture is refused for its size.
        assertTrue(KqPhotoPictures.DECODES_SMALLER);
        assertFalse(KqPhoto.photoTooLarge(30000, 30000, KqPhotoPictures.DECODES_SMALLER));
    }

    // ---- the blur itself ----

    /** The variance of a line blurred from one bright pixel in the middle (in pixels squared). */
    private static double spread(final double sigma)
    {
        final int length = 1001;
        final int[] picture = new int[length];
        Arrays.fill(picture, 0xff000000);
        picture[length / 2] = 0xffffffff;
        final double[] weights = new double[length];
        final int[] radii = KqPhoto.boxRadii(sigma);
        final int[] scratch = new int[length];
        // A pass of the three boxes on a line of floats: the exact weights of the passes.
        double[] w = new double[length];
        w[length / 2] = 1;
        for (final int radius : radii)
        {
            final double[] next = new double[length];
            for (int i = 0; i < length; i++)
            {
                double sum = 0;
                for (int j = i - radius; j <= i + radius; j++)
                {
                    sum += w[Math.max(0, Math.min(length - 1, j))];
                }
                next[i] = sum / (2 * radius + 1);
            }
            w = next;
        }
        System.arraycopy(w, 0, weights, 0, length);
        KqPhoto.blurLine(picture, 0, 1, length, radii, scratch);
        double mean = 0;
        double total = 0;
        for (int i = 0; i < length; i++)
        {
            total += weights[i];
            mean += i * weights[i];
        }
        mean /= total;
        double variance = 0;
        for (int i = 0; i < length; i++)
        {
            variance += (i - mean) * (i - mean) * weights[i];
        }
        // The line blurred in ints carries the same weights within the rounding of 8 bits.
        for (int i = 0; i < length; i++)
        {
            assertEquals("pixel " + i + " at sigma " + sigma, weights[i] * 255, picture[i] & 0xff, 3.01);
        }
        return variance / total;
    }

    @Test
    public void three_box_passes_are_the_gaussian_of_the_blur()
    {
        for (final double sigma : new double[]{2.532, 9.6, 25.32, 61.44})
        {
            final double spread = spread(sigma);
            assertEquals("variance at sigma " + sigma, sigma * sigma, spread, Math.max(1.5, 0.08 * sigma * sigma));
        }
        assertTrue("a blur under a pixel's step changes nothing", KqPhoto.still(KqPhoto.boxRadii(0.007)));
        assertTrue(KqPhoto.still(KqPhoto.boxRadii(0)));
    }

    @Test
    public void the_edges_of_the_blur_are_clamped_never_faded_to_black()
    {
        // A white picture stays white to its border at every blur: the border pixels stand for those beyond them.
        final int width = 60;
        final int height = 40;
        final int[] white = new int[width * height];
        Arrays.fill(white, 0xffffffff);
        KqPhoto.blur(white, width, height, KqPhoto.blurSigma(24, 2560));
        for (final int pixel : white)
        {
            assertEquals(0xffffffff, pixel);
        }
        // A picture dark on its left half and light on its right: the left edge stays as dark as it was.
        final int[] halves = new int[width * height];
        for (int y = 0; y < height; y++)
        {
            for (int x = 0; x < width; x++)
            {
                halves[y * width + x] = x < width / 2 ? 0xff202020 : 0xffe0e0e0;
            }
        }
        KqPhoto.blur(halves, width, height, 6);
        assertEquals("the left edge", 0xff202020, halves[20 * width]);
        assertEquals("the right edge", 0xffe0e0e0, halves[20 * width + width - 1]);
        assertTrue("the middle between", (halves[20 * width + width / 2] & 0xff) > 0x40
                                         && (halves[20 * width + width / 2] & 0xff) < 0xc0);
    }

    // ---- the samples ----

    @Test
    public void the_samples_of_a_photo_are_the_vectors() throws IOException
    {
        final int tolerance = tolerance();
        int checked = 0;
        for (final JsonElement item : vectors().getAsJsonArray("samples"))
        {
            final JsonObject v = item.getAsJsonObject();
            final List<String> pixels = strings(v.getAsJsonArray("pixels"));
            final int[] colours = new int[pixels.size()];
            for (int i = 0; i < colours.length; i++)
            {
                colours[i] = KqDerive.parse(pixels.get(i));
            }
            final int[] made = KqPhoto.photoSamples(colours);
            final List<String> expected = strings(v.getAsJsonArray("samples"));
            KqBackgroundTest.assertNear(pixels.size() + " pixels, darkest", KqDerive.parse(expected.get(0)), made[0],
                                        tolerance);
            KqBackgroundTest.assertNear(pixels.size() + " pixels, lightest", KqDerive.parse(expected.get(1)), made[1],
                                        tolerance);
            checked++;
        }
        assertEquals(7, checked);
    }

    @Test
    public void the_picture_is_scaled_by_area_to_fit_the_side_of_the_samples()
    {
        // 256 by 128 of four columns (black, white, red, blue): 64 by 32, each pixel the mean of the 16 it covers.
        final int width = 256;
        final int height = 128;
        final int[] colours = {0xff000000, 0xffffffff, 0xffff0000, 0xff0000ff};
        final int[] size = new int[2];
        final int[] small = KqPhoto.scaleByArea((y, into) -> {
            for (int x = 0; x < width; x++)
            {
                into[x] = colours[x / 64];
            }
        }, width, height, size);
        assertArrayEquals(new int[]{64, 32}, size);
        assertEquals(0xff000000, small[0]);
        assertEquals(0xffffffff, small[16]);
        assertEquals(0xffff0000, small[32]);
        assertEquals(0xff0000ff, small[63]);
        // A small picture is never enlarged; a stripe of one pixel in three becomes a third of the colour.
        assertArrayEquals(new int[]{10, 5}, KqPhoto.fitSide(10, 5, KqBackgroundTokens.PHOTO_SAMPLE_SIDE));
        final int[] third = KqPhoto.scaleByArea((y, into) -> {
            for (int x = 0; x < 192; x++)
            {
                into[x] = x % 3 == 0 ? 0xffffffff : 0xff000000;
            }
        }, 192, 3, size);
        assertArrayEquals(new int[]{64, 1}, size);
        assertEquals(85, third[10] & 0xff);
    }

    @Test
    public void an_entry_keeps_its_samples_as_the_vectors_say() throws Exception
    {
        int checked = 0;
        for (final JsonElement item : vectors().getAsJsonArray("stored"))
        {
            final JsonObject v = item.getAsJsonObject();
            final String[] made = KqBackground.storedSamples(new JSONObject(v.getAsJsonObject("entry").toString()));
            if (v.get("samples").isJsonNull())
            {
                assertNull(v.toString(), made);
            }
            else
            {
                assertEquals(v.toString(), strings(v.getAsJsonArray("samples")), Arrays.asList(made));
            }
            checked++;
        }
        assertEquals(6, checked);
    }

    // ---- what is drawn, what is swept, what a new photo starts as ----

    @Test
    public void a_photo_without_its_file_draws_as_none_in_its_scope_as_the_vectors() throws Exception
    {
        int checked = 0;
        for (final JsonElement item : vectors().getAsJsonArray("drawn"))
        {
            final JsonObject v = item.getAsJsonObject();
            final JSONObject document = new JSONObject(v.getAsJsonObject("document").toString());
            final KqBackground.Resolved drawn = KqBackground.drawn(document, v.get("chat").getAsString(),
                                                                  strings(v.getAsJsonArray("photos")));
            final Map<String, Object> made = new LinkedHashMap<>();
            made.put("scope", drawn.scope);
            made.putAll(KqBackgroundTest.plain(drawn.background));
            assertEquals(v.toString(), KqBackgroundTest.plain(v.get("background")), made);
            checked++;
        }
        assertEquals(5, checked);
    }

    @Test
    public void the_sweep_deletes_the_names_of_the_vectors() throws Exception
    {
        int checked = 0;
        for (final JsonElement item : vectors().getAsJsonArray("sweeps"))
        {
            final JsonObject v = item.getAsJsonObject();
            final JSONObject document = new JSONObject(v.getAsJsonObject("document").toString());
            assertEquals(v.toString(), strings(v.getAsJsonArray("delete")),
                         KqBackground.photosToDelete(document, strings(v.getAsJsonArray("names"))));
            checked++;
        }
        assertEquals(6, checked);
    }

    @Test
    public void a_new_photo_starts_as_the_entries_of_the_vectors() throws Exception
    {
        int checked = 0;
        for (final JsonElement item : vectors().getAsJsonArray("entries"))
        {
            final JsonObject v = item.getAsJsonObject();
            final JsonObject expected = v.getAsJsonObject("entry");
            final KqBackground.Background replaced = v.get("replaced").isJsonNull()
                                                     ? null
                                                     : KqBackground.read(new JSONObject(
                                                             v.getAsJsonObject("replaced").toString()));
            final KqBackground.Background entry = KqBackground.photoEntry(expected.get("photo").getAsString(),
                                                                           replaced);
            final String[] samples = strings(v.getAsJsonArray("samples")).toArray(new String[0]);
            // What Apply writes for it: the entry with its samples.
            final JSONObject written = KqBackground.writeEntry(null, entry, samples);
            assertEquals(v.toString(), KqBackgroundTest.plain(expected),
                         KqBackgroundTest.plain(com.google.gson.JsonParser.parseString(written.toString())));
            checked++;
        }
        assertEquals(4, checked);
    }

    // ---- the JPEG file ----

    @Test
    public void the_markers_of_a_file_and_whether_it_is_clean_are_the_vectors() throws Exception
    {
        int checked = 0;
        for (final JsonElement item : vectors().getAsJsonArray("jpegs"))
        {
            final JsonObject v = item.getAsJsonObject();
            final byte[] data = Base64.getDecoder().decode(v.get("base64").getAsString());
            final String what = v.get("case").getAsString();
            assertEquals(what, strings(v.getAsJsonArray("markers")), KqPhoto.jpegMarkers(data));
            assertEquals(what, v.get("clean").getAsBoolean(), KqPhoto.jpegIsClean(data));
            // Taken out, what is left is clean and keeps every marker of the pixels in order.
            final byte[] cleaned = KqPhoto.clean(data);
            assertTrue(what, KqPhoto.jpegIsClean(cleaned));
            final List<String> pixels = new ArrayList<>();
            for (final String name : strings(v.getAsJsonArray("markers")))
            {
                if (!name.equals("COM") && !(name.startsWith("APP") && !name.equals("APP0")))
                {
                    pixels.add(name);
                }
            }
            assertEquals(what, pixels, KqPhoto.jpegMarkers(cleaned));
            if (v.get("clean").getAsBoolean())
            {
                assertArrayEquals("a clean file stays as it is: " + what, data, KqPhoto.clean(data));
            }
            checked++;
        }
        assertEquals(5, checked);
        assertEquals(java.util.Collections.singletonList("NOT-JPEG"), KqPhoto.jpegMarkers(new byte[]{1, 2, 3}));
        try
        {
            KqPhoto.clean(new byte[]{1, 2, 3});
            fail("not a JPEG");
        }
        catch (IOException expected)
        {
            assertFalse(expected.getMessage().isEmpty());
        }
    }

    @Test
    public void nothing_after_the_end_of_the_picture_is_kept() throws IOException
    {
        final byte[] clean = Base64.getDecoder().decode(
                vectors().getAsJsonArray("jpegs").get(0).getAsJsonObject().get("base64").getAsString());
        final byte[] trailer = Arrays.copyOf(clean, clean.length + 6);
        System.arraycopy(new byte[]{'G', 'P', 'S', '4', '2', '!'}, 0, trailer, clean.length, 6);
        assertArrayEquals(clean, KqPhoto.clean(trailer));
    }

    // ---- the id ----

    @Test
    public void a_new_photo_has_a_new_id_of_sixteen_lower_case_hex_digits()
    {
        final SecureRandom random = new SecureRandom();
        final Set<String> ids = new HashSet<>();
        for (int i = 0; i < 500; i++)
        {
            final String id = KqPhoto.newId(random);
            assertTrue(id, KqBackground.isPhotoId(id));
            ids.add(id);
        }
        assertEquals("never one again", 500, ids.size());
    }

    // ---- the constants ----

    @Test
    public void the_constants_of_a_photo_are_those_of_the_tokens() throws IOException
    {
        final JsonObject photo = KqBackgroundTest.json("../../../design/system/tokens.json")
                                                 .getAsJsonObject("backgrounds").getAsJsonObject("photo");
        assertEquals(photo.get("longest-side").getAsInt(), KqBackgroundTokens.PHOTO_LONGEST_SIDE);
        assertEquals(photo.get("quality").getAsInt(), KqBackgroundTokens.PHOTO_QUALITY);
        assertEquals(photo.get("least-quality").getAsInt(), KqBackgroundTokens.PHOTO_LEAST_QUALITY);
        assertEquals(photo.get("quality-step").getAsInt(), KqBackgroundTokens.PHOTO_QUALITY_STEP);
        assertEquals(photo.get("most-bytes").getAsInt(), KqBackgroundTokens.PHOTO_MOST_BYTES);
        assertEquals(1.5 * 1024 * 1024, KqBackgroundTokens.PHOTO_MOST_BYTES, 0);
        assertEquals(photo.get("shrink").getAsDouble(), KqBackgroundTokens.PHOTO_SHRINK, 0);
        assertEquals(photo.get("least-side").getAsInt(), KqBackgroundTokens.PHOTO_LEAST_SIDE);
        assertEquals(photo.get("most-source-pixels").getAsLong(), KqBackgroundTokens.PHOTO_MOST_SOURCE_PIXELS);
        assertEquals(photo.getAsJsonArray("samples").get(0).getAsDouble(), KqBackgroundTokens.PHOTO_SAMPLES[0], 0);
        assertEquals(photo.getAsJsonArray("samples").get(1).getAsDouble(), KqBackgroundTokens.PHOTO_SAMPLES[1], 0);
        assertEquals(photo.get("sample-side").getAsInt(), KqBackgroundTokens.PHOTO_SAMPLE_SIDE);
        assertEquals(photo.get("blur-per-mille").getAsDouble(), KqBackgroundTokens.PHOTO_BLUR_PER_MILLE, 0);
        assertEquals(strings(photo.getAsJsonArray("markers")), Arrays.asList(KqBackgroundTokens.PHOTO_MARKERS));
    }
}
