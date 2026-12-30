package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.json.JSONObject;
import org.khandaq.messenger.R;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLog;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 16, stage 5, design/DESIGN.md "Export and import, in detail"): export and import on the phone's own
 * path. The real Apply (ProfileAppearance.applyLook) writes exactly what the vectors "applies" write, and every key
 * of the look reads back through this phone's readers: Android reads every portable key, so nothing of a look is
 * dropped (the coordinator, 09.12.2026, d). A photo that travelled is decoded and written again clean under a new id,
 * its samples taken again, and the sweep removes the one it replaced. Export then import gives the same look, by the
 * file and by the link; Include my photo is there only while the photo's file is. Reading a file or a link and routing
 * it write nothing; a look whose colours warn shows the warnings and Apply waits for an unreadable one, but for
 * screens, which keep the theme's background until fixed (task 56); the preview draws in the look's text on its own
 * thread only, and its colours as they will be in force; the next screen is made again in an applied look once. The
 * words are the contract's in English, Russian, Arabic and Chinese. Nothing logged names a path, a link or a colour.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AppearanceExchangeTest
{
    /** The folders of the app are those of the test (DeleteGuard). */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String OLD_PHOTO = "fedcba9876543210";

    private KqPhotoFolder folder;

    @Before
    public void setUp()
    {
        ProfileAppearance.close();
        ShadowLog.clear();
        folder = KqPhotoFolder.of(ApplicationProvider.getApplicationContext());
        clear(folder.dir);
    }

    @After
    public void tearDown()
    {
        ProfileAppearance.close();
        clear(folder.dir);
    }

    private static void clear(final File file)
    {
        final File[] inside = file.listFiles();
        if (inside != null)
        {
            for (final File each : inside)
            {
                clear(each);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    /** The profile opened on a document of the vectors (they leave out its format, which every stored one has). */
    private ProfileAppearanceTest.Row open(final JsonElement document) throws Exception
    {
        final JSONObject stored = KqExchangeTest.document(document);
        stored.put("format", KqExchange.FORMAT);
        stored.put("version", KqExchange.VERSION);
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(stored.toString());
        ProfileAppearance.usePhotos(folder);
        ProfileAppearance.open(row, null, false);
        return row;
    }

    private static byte[] clean() throws IOException
    {
        return java.util.Base64.getDecoder().decode(
                KqExchangeTest.vectors().getAsJsonObject("jpegs").get("clean").getAsString());
    }

    private static JsonObject fileVector(final String name) throws IOException
    {
        for (final JsonElement item : KqExchangeTest.vectors().getAsJsonArray("files"))
        {
            if (name.equals(item.getAsJsonObject().get("case").getAsString()))
            {
                return item.getAsJsonObject();
            }
        }
        throw new AssertionError(name);
    }

    // ---- Apply ----

    @Test
    public void the_real_apply_writes_exactly_what_the_vectors_write_and_this_phone_reads_every_key() throws Exception
    {
        final JsonArray applies = KqExchangeTest.vectors().getAsJsonArray("applies");
        assertEquals(6, applies.size());
        for (final JsonElement item : applies)
        {
            final JsonObject apply = item.getAsJsonObject();
            final String name = apply.get("case").getAsString();
            clear(folder.dir);
            final ProfileAppearanceTest.Row row = open(apply.get("document"));
            final Map<String, Object> look = KqExchangeTest.look(apply.get("look"));
            final String photoId = apply.get("photo_id").isJsonNull() ? null : apply.get("photo_id").getAsString();
            String[] samples = null;
            if (!apply.get("samples").isJsonNull())
            {
                samples = new String[]{apply.getAsJsonArray("samples").get(0).getAsString(),
                                       apply.getAsJsonArray("samples").get(1).getAsString()};
            }
            final String choice = ProfileAppearance.applyLook(look, photoId, samples,
                                                              KqExchange.travelled(look) ? clean() : null);
            assertNotNull(name, choice);
            assertTrue(name, KqExchange.same(KqExchangeTest.plain(apply.get("written")),
                                             KqExchangeTest.plain(JsonParser.parseString(row.json))));
            // Every key of the look is one this phone reads: nothing is dropped by the real Apply.
            assertEquals(name, ProfileAppearance.choiceOf((String) look.get("mode")), ProfileAppearance.choice());
            assertEquals(name, look.get("theme"), ProfileAppearance.theme());
            assertEquals(name, look.get("black"), ProfileAppearance.black());
            final Map<?, ?> type = (Map<?, ?>) look.get("type");
            assertEquals(name, ((Number) type.get("message")).floatValue(), ProfileAppearance.messageSize(), 1e-6f);
            if (type.containsKey("interface"))
            {
                assertEquals(name, ((Number) type.get("interface")).floatValue(), ProfileAppearance.interfaceSize(),
                             1e-6f);
            }
            assertEquals(name, "heavier".equals(type.get("weight")), ProfileAppearance.heavier());
            assertEquals(name, type.get("spacing"), AppearanceDocument.spacingName(ProfileAppearance.spacing()));
            final Map<?, ?> faces = (Map<?, ?>) type.get("families");
            assertEquals(name, faces.get("latin"), ProfileAppearance.latin());
            assertEquals(name, faces.get("arabic"), ProfileAppearance.arabic());
            if (look.containsKey("density"))
            {
                assertEquals(name, look.get("density"), ProfileAppearance.density());
            }
            final Map<?, ?> background = (Map<?, ?>) look.get("background");
            if (!KqExchange.photoLeftBehind(look))
            {
                assertEquals(name, background.get("kind"), ProfileAppearance.background().kind);
            }
            if (look.get("custom") != null)
            {
                final Map<?, ?> custom = (Map<?, ?>) look.get("custom");
                final ProfileAppearance.Opening opening = ProfileAppearance.openColours();
                assertEquals(name, custom.get("base"), opening.base);
                assertEquals(name, ((Map<?, ?>) custom.get("light")).get("accent"), opening.light.get("accent"));
                assertEquals(name, ((Map<?, ?>) custom.get("dark")).get("ground"), opening.dark.get("ground"));
            }
        }
    }

    @Test
    public void a_photo_that_travelled_is_written_clean_under_a_new_id_and_the_one_it_replaced_is_swept()
            throws Exception
    {
        final JsonObject document = new JsonObject();
        final JsonObject photo = new JsonObject();
        photo.addProperty("kind", "photo");
        photo.addProperty("photo", OLD_PHOTO);
        document.add("background", photo);
        final ProfileAppearanceTest.Row row = open(document);
        folder.write(OLD_PHOTO, clean());
        assertTrue(folder.has(OLD_PHOTO));
        for (final String name : new String[]{"a photo with its picture",
                                              "a picture with EXIF: taken, and encoded again on the device, which "
                                              + "leaves no metadata"})
        {
            final KqExchange.Read read = KqExchange.readFile(
                    KqExchangeTest.input(fileVector(name).getAsJsonObject("input")));
            assertTrue(name, read.ok);
            assertNotNull(name, read.picture);
            // The work of the import screen, as KqLookWork does it: decoded at the kept size, sampled, a new id.
            final Bitmap kept = KqPhotoPictures.decode(read.picture, 1000);
            final String[] samples = KqPhoto.sampleWords(KqPhotoPictures.samples(kept));
            final String id = KqPhoto.newId(new java.security.SecureRandom());
            final byte[] jpeg = KqPhotoPictures.encode(kept).data;
            final String before = ProfileAppearance.documentJson().getJSONObject("background").getString("photo");
            assertNotNull(ProfileAppearance.applyLook(read.look, id, samples, jpeg));
            final File written = ProfileAppearance.photoFile(id);
            assertNotNull(name + ": its file is in the folder", written);
            assertTrue(name + ": nothing but its pixels", KqPhoto.jpegIsClean(Files.readAllBytes(written.toPath())));
            assertFalse(name + ": the photo it replaced is swept", folder.has(before));
            final JSONObject background = new JSONObject(row.json).getJSONObject("background");
            assertEquals(id, background.getString("photo"));
            assertEquals(samples[0], background.getJSONArray("samples").getString(0));
            assertEquals(samples[1], background.getJSONArray("samples").getString(1));
        }
        final File[] left = folder.dir.listFiles();
        assertNotNull(left);
        assertEquals("one photo in the folder: the last one applied", 1, left.length);
    }

    @Test
    public void a_photo_that_did_not_travel_keeps_the_wallpaper_of_every_chat_and_its_file() throws Exception
    {
        final JsonObject document = new JsonObject();
        final JsonObject photo = new JsonObject();
        photo.addProperty("kind", "photo");
        photo.addProperty("photo", OLD_PHOTO);
        photo.addProperty("dim", 0.2);
        document.add("background", photo);
        open(document);
        folder.write(OLD_PHOTO, clean());
        final KqExchange.Read read = KqExchange.readFile(KqExchangeTest.input(
                fileVector("a photo without its picture: the device keeps its own wallpaper").getAsJsonObject("input")));
        assertTrue(read.ok);
        assertTrue(KqExchange.photoLeftBehind(read.look));
        assertNotNull(ProfileAppearance.applyLook(read.look, null, null, null));
        assertEquals(KqBackground.PHOTO, ProfileAppearance.background().kind);
        assertEquals(OLD_PHOTO, ProfileAppearance.background().photo);
        assertTrue(folder.has(OLD_PHOTO));
    }

    // ---- export ----

    @Test
    public void export_then_import_gives_the_same_look_by_the_file_and_by_the_link() throws Exception
    {
        for (final JsonElement item : KqExchangeTest.vectors().getAsJsonArray("exports"))
        {
            final JsonObject export = item.getAsJsonObject();
            final String name = export.get("case").getAsString();
            clear(folder.dir);
            open(export.get("document"));
            final Map<String, Object> look = ProfileAppearance.exportLook(false);
            final KqExchange.Read file = KqExchange.readFile(KqExchange.fileBytes(look, null));
            assertTrue(name, file.ok);
            assertTrue(name, KqExchange.same(look, file.look));
            final KqExchange.Read link = KqExchange.readLink(KqExchange.linkOf(look));
            assertTrue(name, link.ok);
            assertTrue(name, KqExchange.same(KqExchangeTest.look(export.get("link_look")), link.look));
        }
    }

    @Test
    public void include_my_photo_is_offered_only_while_the_photo_file_is_here_and_sends_its_stored_bytes()
            throws Exception
    {
        final JsonObject document = new JsonObject();
        document.addProperty("theme", "rose");
        open(document);
        assertNull("no photo wallpaper: no switch", ProfileAppearance.exportPhoto());

        final JsonObject photo = new JsonObject();
        photo.addProperty("kind", "photo");
        photo.addProperty("photo", OLD_PHOTO);
        photo.addProperty("blur", 7);
        document.add("background", photo);
        open(document);
        assertNull("the file is not here: no switch", ProfileAppearance.exportPhoto());
        KqExchange.Read read = KqExchange.readFile(AirAppearanceExchange.fileOfProfile(true));
        assertTrue(read.ok);
        assertNull(read.picture);
        assertTrue("without its file the photo stays behind", KqExchange.photoLeftBehind(read.look));

        final byte[] stored = clean();
        folder.write(OLD_PHOTO, stored);
        final File file = ProfileAppearance.exportPhoto();
        assertNotNull(file);
        // The switch says the size of this file, as the files of the app say a size (AirByteSize).
        assertTrue(BubbleTokens.read(JAVA + "AirAppearanceExchange.java").contains(
                "includePhotoWords(sheet.context, photo.length())"));
        read = KqExchange.readFile(AirAppearanceExchange.fileOfProfile(true));
        assertTrue(read.ok);
        assertArrayEquals("the stored JPEG, byte for byte", stored, read.picture);
        assertEquals(7, ((Number) ((Map<?, ?>) read.look.get("background")).get("blur")).intValue());
        read = KqExchange.readFile(AirAppearanceExchange.fileOfProfile(false));
        assertNull("off: no picture", read.picture);
        // The link never holds a picture, whatever the switch says.
        assertFalse(KqExchange.linkOf(ProfileAppearance.exportLook(true)).contains("dim"));
        assertEquals(KqExchange.linkOf(ProfileAppearance.exportLook(false)),
                     KqExchange.linkOf(ProfileAppearance.exportLook(true)));
    }

    @Test
    public void copy_link_puts_the_link_on_the_clipboard_given_never_the_macs() throws Exception
    {
        final List<String> copied = new ArrayList<>();
        AirAppearanceExchange.clipboard = copied::add;
        try
        {
            final String link = KqExchange.linkOf(ProfileAppearance.exportLook(false));
            AirAppearanceExchange.copy(ApplicationProvider.getApplicationContext(), link, null);
            assertEquals(Arrays.asList(link), copied);
        }
        finally
        {
            AirAppearanceExchange.clipboard = null;
        }
    }

    // ---- reading writes nothing ----

    private static void waitFor(final KqLookWork work) throws InterruptedException
    {
        for (int i = 0; i < 500 && (work.state() == KqLookWork.State.READING
                                     || work.state() == KqLookWork.State.APPLYING); i++)
        {
            Thread.sleep(10);
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Test
    public void reading_a_file_or_a_link_writes_nothing_until_apply_and_leaving_drops_the_work() throws Exception
    {
        final ProfileAppearanceTest.Row row = open(new JsonObject());
        final int writes = row.writes;
        final Context context = ApplicationProvider.getApplicationContext();
        final JsonObject export = KqExchangeTest.vectors().getAsJsonArray("exports").get(1).getAsJsonObject();
        final String link = export.get("link").getAsString();

        // The worker held by the test, so Cancel comes before the Apply it drops.
        final java.util.concurrent.ExecutorService held = java.util.concurrent.Executors.newSingleThreadExecutor();
        final KqLookWork fromLink = new KqLookWork(held);
        final AtomicReference<String> applied = new AtomicReference<>();
        fromLink.listen(new KqLookWork.Listener()
        {
            @Override
            public void changed()
            {
            }

            @Override
            public void applied(final String choice, final boolean failed)
            {
                applied.set(choice + "/" + failed);
            }
        });
        fromLink.readLink(link, 1000);
        waitFor(fromLink);
        assertEquals(KqLookWork.State.READY, fromLink.state());
        assertEquals("read, not written", writes, row.writes);

        // A file through the ContentResolver, its cap counted as it reads; a stream past the cap is too large.
        final Uri uri = Uri.parse("content://org.khandaq.test/look");
        shadowOf(context.getContentResolver()).registerInputStream(uri, new ByteArrayInputStream(
                KqExchange.fileBytes(KqExchangeTest.look(export.get("look")), null)));
        final KqLookWork fromFile = new KqLookWork();
        fromFile.readFile(context.getContentResolver(), uri, 1000);
        waitFor(fromFile);
        assertEquals(KqLookWork.State.READY, fromFile.state());
        assertTrue(KqExchange.same(KqExchangeTest.look(export.get("look")), fromFile.look()));
        final Uri endless = Uri.parse("content://org.khandaq.test/endless");
        shadowOf(context.getContentResolver()).registerInputStream(endless, new InputStream()
        {
            @Override
            public int read()
            {
                return ' ';
            }
        });
        final KqLookWork tooLarge = new KqLookWork();
        tooLarge.readFile(context.getContentResolver(), endless, 1000);
        waitFor(tooLarge);
        assertEquals(KqLookWork.State.REFUSED, tooLarge.state());
        assertEquals(KqExchange.TOO_LARGE, tooLarge.code());
        assertEquals(writes, row.writes);

        // Leaving while Apply works writes nothing; Apply after it writes the look.
        final java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
        held.execute(() -> {
            try
            {
                gate.await();
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        });
        fromLink.apply(fromLink.look());
        fromLink.cancelApply();
        gate.countDown();
        waitFor(fromLink);
        assertEquals("null/false", applied.get());
        assertEquals(writes, row.writes);
        fromLink.apply(fromLink.look());
        waitFor(fromLink);
        assertEquals(KqLookWork.State.APPLIED, fromLink.state());
        assertEquals(writes + 1, row.writes);
        assertEquals("sand", ProfileAppearance.theme());
    }

    // ---- the preview ----

    @Test
    public void a_look_whose_colours_warn_shows_them_and_apply_waits_for_an_unreadable_one() throws Exception
    {
        open(new JsonObject());
        final KqExchange.Read read = KqExchange.readFile(
                ("{\"format\":\"khandaq-appearance\",\"version\":1,\"theme\":\"custom\","
                 + "\"custom\":{\"base\":\"air\",\"light\":{\"bubble-own\":\"#777777\"}}}")
                        .getBytes(StandardCharsets.UTF_8));
        assertTrue(read.ok);
        final AppearanceDocument preview = AirAppearanceImportActivity.previewDocument(
                ProfileAppearance.documentJson(), read.look, null, null);
        final AirColours colours = AirAppearanceImportActivity.coloursOf(preview, false);
        assertNotNull(colours);
        assertTrue("Apply waits", colours.applyWaits());
        assertEquals(KqDerive.UNREADABLE, colours.lines().get(0).first().code);
        final AirColours.Job job = colours.job();
        assertNotNull(job);
        job.run();
        assertTrue(colours.take(job));
        colours.fix(colours.lines().get(0));
        assertFalse(colours.applyWaits());
        final Map<String, Object> fixed = KqExchange.withCustom(read.look, colours.base, colours.light(),
                                                                colours.dark());
        assertNotNull(ProfileAppearance.applyLook(fixed, null, null, null));
        assertEquals("#ababab", ProfileAppearance.openColours().light.get(KqDerive.SEED_OWN));
        // An authored theme has no warnings.
        final Map<String, Object> authored = new LinkedHashMap<>(read.look);
        authored.put("theme", "ink");
        assertNull(AirAppearanceImportActivity.coloursOf(AirAppearanceImportActivity.previewDocument(
                ProfileAppearance.documentJson(), authored, null, null), false));
    }

    /**
     * Task 56 (APP-15): Fix on the screen of an import writes the look again with the person's colours as fixed
     * (KqExchange.withCustom); the look's bars and screens, among the colours that screen warns of (level 5), stay as
     * they held: each side its own, those at the top of custom on both sides. Then Apply writes them, and Your colours
     * opens with them beside the Fix (level 5).
     */
    @Test
    public void a_fix_on_the_screen_of_an_import_keeps_the_looks_bars_and_screens_on_each_side() throws Exception
    {
        final String[][] cases = {
                // custom, the bars and screens of the light side after Fix and Apply, those of the dark side
                {"{\"base\":\"air\",\"light\":{\"bubble-own\":\"#777777\",\"bars\":\"#ffffff\","
                 + "\"screens\":\"#fffcf7\"},\"dark\":{\"bars\":\"#262626\"}}",
                 "{bars=#ffffff, screens=#fffcf7}", "{bars=#262626}"},
                {"{\"base\":\"air\",\"bubble-own\":\"#777777\",\"bars\":\"#ffffff\",\"screens\":\"#fffcf7\"}",
                 "{bars=#ffffff, screens=#fffcf7}", "{bars=#ffffff, screens=#fffcf7}"},
        };
        for (final String[] item : cases)
        {
            open(new JsonObject());
            final KqExchange.Read read = KqExchange.readFile(
                    ("{\"format\":\"khandaq-appearance\",\"version\":1,\"theme\":\"custom\",\"custom\":" + item[0]
                     + "}").getBytes(StandardCharsets.UTF_8));
            assertTrue(item[0], read.ok);
            final AirColours colours = AirAppearanceImportActivity.coloursOf(
                    AirAppearanceImportActivity.previewDocument(ProfileAppearance.documentJson(), read.look, null,
                                                                null), false);
            assertNotNull(item[0], colours);
            assertTrue(item[0] + ": Apply waits", colours.applyWaits());
            final AirColours.Job job = colours.job();
            assertNotNull(item[0], job);
            job.run();
            assertTrue(item[0], colours.take(job));
            colours.fix(colours.lines().get(0));
            final Map<String, Object> fixed = KqExchange.withCustom(read.look, colours.base, colours.light(),
                                                                    colours.dark());
            assertNotNull(item[0], ProfileAppearance.applyLook(fixed, null, null, null));
            final AppearanceDocument applied = AppearanceDocument.read(ProfileAppearance.documentJson().toString());
            assertNotNull(item[0], applied);
            assertEquals(item[0] + ": the light side", item[1], String.valueOf(applied.appSeeds(false)));
            assertEquals(item[0] + ": the dark side", item[2], String.valueOf(applied.appSeeds(true)));
            // The Fix itself is written as before, and Your colours opens with it beside the bars and screens.
            final Map<String, String> light = new LinkedHashMap<>(colours.light());
            light.putAll(applied.appSeeds(false));
            final Map<String, String> dark = new LinkedHashMap<>(colours.dark());
            dark.putAll(applied.appSeeds(true));
            assertEquals(item[0], light, ProfileAppearance.openColours().light);
            assertEquals(item[0], dark, ProfileAppearance.openColours().dark);
        }
    }

    /** Air light (vectors app.custom): bars that warn without holding Apply and screens that hold it. */
    private static final String HELD_SCREENS = "{\"base\":\"air\",\"light\":{\"bubble-other\":\"#dfe8f5\","
                                               + "\"bars\":\"#808080\",\"screens\":\"#1c252f\"}}";
    /** Air light (vectors app.custom): screens near the background of a message on its way, which hold nothing. */
    private static final String DRAWN_SCREENS = "{\"base\":\"air\",\"light\":{\"screens\":\"#fff4e0\"}}";

    /** A look of the theme custom whose custom is {@code custom}, read from a file. */
    private static Map<String, Object> lookOf(final String custom) throws Exception
    {
        final KqExchange.Read read = KqExchange.readFile(
                ("{\"format\":\"khandaq-appearance\",\"version\":1,\"theme\":\"custom\",\"custom\":" + custom
                 + "}").getBytes(StandardCharsets.UTF_8));
        assertTrue(custom, read.ok);
        return read.look;
    }

    /** The preview of a look over the profile open, as the screen of an import makes it. */
    private static AppearanceDocument previewOf(final Map<String, Object> look)
    {
        return AirAppearanceImportActivity.previewDocument(ProfileAppearance.documentJson(), look, null, null);
    }

    /** Each line of the warnings of an import: seed, code, whether it holds Apply, holds screens back, its line. */
    private static List<String> said(final AirColours colours)
    {
        final List<String> out = new ArrayList<>();
        for (final AirColours.Line line : colours.lines())
        {
            final KqDerive.Warning first = line.first();
            out.add(first.seed + " " + first.code + " " + first.blocks + " " + line.holdsScreensBack() + " "
                    + AirAppearanceImportActivity.lineNote(line));
        }
        return out;
    }

    /**
     * Task 56 (APP-15, level 5, design/DESIGN.md "Export and import, in detail"): the screen of an import warns of
     * every seed of a look's colours, those of its bars and screens after the conversation's, and its Apply waits for
     * a warning that holds it but for one of the screens, which that side does not draw until a Fix (In force); under
     * each such warning, the line that they keep the theme's background until it is fixed.
     */
    @Test
    public void the_screen_of_an_import_warns_of_every_seed_and_its_apply_passes_the_screens_that_hold_it()
            throws Exception
    {
        open(new JsonObject());
        final String until = String.valueOf(R.string.air_appearance_screens_until_fixed);
        final AirColours held = AirAppearanceImportActivity.coloursOf(previewOf(lookOf(HELD_SCREENS)), false);
        assertNotNull(held);
        assertEquals(Arrays.asList("bars hard-to-read false false 0", "screens unreadable true true " + until,
                                   "screens marks true true " + until), said(held));
        assertTrue("Your colours would wait", held.applyWaits());
        assertFalse("an import does not", held.importWaits());
        assertEquals("Android 11 and later draw them", 0,
                     AirAppearanceImportActivity.screensNote(previewOf(lookOf(HELD_SCREENS))));
        // Screens that warn without holding Apply have no line under them.
        final AirColours near = AirAppearanceImportActivity.coloursOf(previewOf(lookOf(DRAWN_SCREENS)), false);
        assertNotNull(near);
        assertEquals(Arrays.asList("screens meaning false false 0"), said(near));
        assertFalse(near.importWaits());
        // A warning of the conversation that holds Apply holds it, beside screens that hold it on the other side
        // (air dark, white screens), until its Fix.
        final AirColours both = AirAppearanceImportActivity.coloursOf(previewOf(lookOf(
                "{\"base\":\"air\",\"light\":{\"bubble-own\":\"#777777\"},\"dark\":{\"screens\":\"#ffffff\"}}")),
                                                                      false);
        assertNotNull(both);
        assertEquals(Arrays.asList("bubble-own unreadable true false 0", "screens unreadable true true " + until,
                                   "screens marks true true " + until), said(both));
        assertTrue(both.importWaits());
        final AirColours.Job job = both.job();
        assertNotNull(job);
        job.run();
        assertTrue(both.take(job));
        both.fix(both.lines().get(0));
        assertFalse("the screens alone are left", both.importWaits());
        assertTrue(both.applyWaits());
    }

    /**
     * Task 56 (level 5): the preview of an import draws a look's colours as the device will once the look is applied,
     * the palette and the bars Apply puts in force (ProfileAppearance.customInForce, barsInForce): screens that hold
     * Apply on a side left out there, other screens drawn, the bars as they are; nothing for an authored theme.
     */
    @Test
    public void the_preview_of_an_import_draws_the_colours_as_they_will_be_in_force() throws Exception
    {
        open(new JsonObject());
        final Map<String, Object> look = lookOf(HELD_SCREENS);
        final KqDerive.Palette held = ProfileAppearance.drawnOf(previewOf(look), AppearanceDocument.VARIANT_LIGHT);
        assertNotNull(held);
        assertEquals("the theme's screens", "#ffffff", KqDerive.hex(held.get("surface")));
        assertEquals("#edf3f1", KqDerive.hex(held.get("bg")));
        assertEquals("the look's bars", "#808080", KqDerive.hex(held.get(AirBars.BAR)));
        assertEquals("the side without colours is the base's", KqDerive.themePalette("air", "dark").hexes(),
                     ProfileAppearance.drawnOf(previewOf(look), AppearanceDocument.VARIANT_DARK).hexes());
        final KqDerive.Palette drawn = ProfileAppearance.drawnOf(previewOf(lookOf(DRAWN_SCREENS)),
                                                                 AppearanceDocument.VARIANT_LIGHT);
        assertNotNull(drawn);
        assertEquals("the look's screens", "#fff4e0", KqDerive.hex(drawn.get("surface")));
        assertEquals("#f1e6d3", KqDerive.hex(drawn.get("bg")));
        assertNull("no bars", drawn.bars);
        final Map<String, String> previewed = held.hexes();
        assertNotNull(ProfileAppearance.applyLook(look, null, null, null));
        assertEquals("what Apply puts in force", previewed,
                     new KqDerive.Palette(ProfileAppearance.customInForce(false), ProfileAppearance.barsInForce(false),
                                          new ArrayList<>()).hexes());
        final Map<String, Object> authored = new LinkedHashMap<>(look);
        authored.put("theme", "ink");
        assertNull(ProfileAppearance.drawnOf(previewOf(authored), AppearanceDocument.VARIANT_LIGHT));
    }

    /**
     * Task 56 (level 5): on Android 8 to 10, which draw no screens of a person, the preview of an import draws the
     * theme's screens and says so once, under the preview, when the look holds screens on either side, and no line
     * stands under a warning of them; its Apply still passes them.
     */
    @Test
    @Config(sdk = 29)
    public void on_android_10_the_preview_of_an_import_draws_the_themes_screens_and_says_so_once() throws Exception
    {
        open(new JsonObject());
        final KqDerive.Palette drawn = ProfileAppearance.drawnOf(previewOf(lookOf(DRAWN_SCREENS)),
                                                                 AppearanceDocument.VARIANT_LIGHT);
        assertNotNull(drawn);
        assertEquals("the theme's screens", "#ffffff", KqDerive.hex(drawn.get("surface")));
        final int notDrawn = R.string.air_colours_screens_not_drawn;
        assertEquals(notDrawn, AirAppearanceImportActivity.screensNote(previewOf(lookOf(DRAWN_SCREENS))));
        assertEquals("screens of the dark side", notDrawn, AirAppearanceImportActivity.screensNote(previewOf(lookOf(
                "{\"base\":\"air\",\"dark\":{\"screens\":\"#ffffff\"}}"))));
        assertEquals("bars only", 0, AirAppearanceImportActivity.screensNote(previewOf(lookOf(
                "{\"base\":\"air\",\"light\":{\"bars\":\"#808080\"}}"))));
        final Map<String, Object> authored = new LinkedHashMap<>(lookOf(DRAWN_SCREENS));
        authored.put("theme", "ink");
        assertEquals("an authored theme", 0, AirAppearanceImportActivity.screensNote(previewOf(authored)));
        final AirColours held = AirAppearanceImportActivity.coloursOf(previewOf(lookOf(HELD_SCREENS)), false);
        assertNotNull(held);
        assertEquals(Arrays.asList("bars hard-to-read false false 0", "screens unreadable true true 0",
                                   "screens marks true true 0"), said(held));
        assertFalse(held.importWaits());
    }

    /**
     * Task 56 (level 5), where the JVM loads no layout of the app: the card of the preview of an import, the header of
     * Your colours over the conversation and one element; the rows on the screens; the line under the preview and the
     * line under a warning, read with it as one; Apply and its bar waiting as an import waits.
     */
    @Test
    public void the_card_and_the_lines_of_the_preview_of_an_import_are_wired()
    {
        final String screen = BubbleTokens.read(JAVA + "AirAppearanceImportActivity.java");
        assertTrue("the header over the conversation", screen.contains(
                "card.addView(AirColoursActivity.previewHeader(themed), AirScreenKit.matchWidth());"));
        assertTrue(screen.contains("card.addView(ground, AirScreenKit.matchWidth());"));
        assertTrue("one element", screen.contains(
                "AirColoursActivity.oneElement(card, getString(R.string.air_settings_text_preview));"));
        assertTrue("the rows on the screens",
                   screen.contains("fill.setColor(AirUi.color(themed, R.color.kq_surface));"));
        assertFalse(screen.contains("R.color.kq_bg"));
        assertTrue("the line under the preview", screen.contains(
                "note != 0 ? AirScreenKit.body(this, getString(note)) : null, warnings);"));
        assertTrue("the line under a warning, read with it", screen.contains(
                "after.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);\n            "
                + "words.setContentDescription(words.getText() + SpokenJoin.of(this).sentences + after.getText());"));
        assertEquals("Apply and its bar", 2, screen.split("colours\\.importWaits\\(\\)", -1).length - 1);
        assertFalse(screen.contains("applyWaits()"));
        assertTrue("one header for both previews", BubbleTokens.read(JAVA + "AirColoursActivity.java")
                .contains("    static View previewHeader(@NonNull final Context themed)\n"));
    }

    @Test
    public void the_preview_draws_in_the_looks_text_on_its_own_thread_only() throws Exception
    {
        open(new JsonObject());
        final AppearanceDocument look = AirAppearanceImportActivity.previewDocument(
                ProfileAppearance.documentJson(),
                KqExchange.readFile(("{\"format\":\"khandaq-appearance\",\"version\":1,\"type\":{\"message\":1.5,"
                                     + "\"weight\":\"heavier\",\"spacing\":\"relaxed\",\"families\":"
                                     + "{\"latin\":\"system\",\"arabic\":\"naskh\"}}}")
                                            .getBytes(StandardCharsets.UTF_8)).look, null, null);
        final float[] other = new float[1];
        ProfileAppearance.drawIn(look, () -> {
            assertEquals(1.5f, ProfileAppearance.messageSize(), 1e-6f);
            assertTrue(ProfileAppearance.heavier());
            assertEquals(KqTypeScale.Spacing.RELAXED, ProfileAppearance.spacing());
            assertEquals("system", ProfileAppearance.latin());
            assertEquals("naskh", ProfileAppearance.arabic());
            final Thread thread = new Thread(() -> other[0] = ProfileAppearance.messageSize());
            thread.start();
            try
            {
                thread.join();
            }
            catch (InterruptedException e)
            {
                throw new AssertionError(e);
            }
        });
        assertEquals("another thread reads the profile's", 1f, other[0], 1e-6f);
        assertEquals("after it, the profile's", 1f, ProfileAppearance.messageSize(), 1e-6f);
        assertFalse(ProfileAppearance.heavier());
    }

    @Test
    public void the_next_screen_is_made_again_in_an_applied_look_once() throws Exception
    {
        open(new JsonObject());
        assertNull(ProfileAppearance.takeRemake());
        final Map<String, Object> look = KqExchange.readFile(
                "{\"format\":\"khandaq-appearance\",\"version\":1,\"mode\":\"dark\"}".getBytes(StandardCharsets.UTF_8))
                                                   .look;
        assertEquals(ProfileAppearance.DARK, ProfileAppearance.applyLook(look, null, null, null));
        assertEquals(ProfileAppearance.DARK, ProfileAppearance.takeRemake());
        assertNull("once", ProfileAppearance.takeRemake());
        ProfileAppearance.applyLook(look, null, null, null);
        ProfileAppearance.close();
        assertNull("a profile that closes takes it with it", ProfileAppearance.takeRemake());
        assertNull("no profile: nothing applied", ProfileAppearance.applyLook(look, null, null, null));
        final String activity = BubbleTokens.read(JAVA + "KqActivity.java");
        assertTrue(activity.contains("takesRemake() && Callstate.state == 0 ? ProfileAppearance.takeRemake() : null"));
        assertTrue(activity.contains("ThemeTransitionHelper.remakeInChoice(this, imported);"));
        final String screen = BubbleTokens.read(JAVA + "AirAppearanceImportActivity.java");
        assertTrue("the import screen leaves it to the one under it",
                   screen.contains("protected boolean takesRemake()\n    {\n"));
    }

    // ---- the words ----

    private static Map<String, String> strings(final String folderName) throws Exception
    {
        final File file = new File(RES + folderName + "/strings_appearance_exchange.xml");
        final File found = file.isFile() ? file : new File("app/" + file.getPath());
        final org.w3c.dom.NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(found)
                                                                 .getElementsByTagName("string");
        final Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < nodes.getLength(); i++)
        {
            final org.w3c.dom.Element element = (org.w3c.dom.Element) nodes.item(i);
            out.put(element.getAttribute("name"), element.getTextContent().replace("\\'", "'"));
        }
        return out;
    }

    @Test
    public void the_words_are_those_of_the_contract_in_english_russian_arabic_and_chinese() throws Exception
    {
        final String design = BubbleTokens.read("../../../design/DESIGN.md");
        final String section = design.substring(design.indexOf("### Export and import, in detail"),
                                                design.indexOf("### One token system"));
        final Map<String, String> en = strings("values");
        final Map<String, String> ru = strings("values-ru");
        final Map<String, String> ar = strings("values-ar");
        final Map<String, String> zh = strings("values-zh-rCN");
        assertEquals(18, en.size());
        final Map<String, String> keyOf = new LinkedHashMap<>();
        for (final Map.Entry<String, String> entry : en.entrySet())
        {
            keyOf.put(entry.getValue().replace("%1$s", "%1"), entry.getKey());
        }
        // Rows of the two tables: | where or code | English | Russian | Arabic | Chinese |
        final Matcher row = Pattern.compile("(?m)^\\| [^|]*\\| ([^|]+) \\| ([^|]+) \\| ([^|]+) \\| ([^|]+) \\|$")
                                   .matcher(section);
        int matched = 0;
        while (row.find())
        {
            final String english = row.group(1).trim();
            final String key = keyOf.get(english);
            if (key == null)
            {
                continue;
            }
            matched++;
            assertEquals(english, row.group(2).trim(), ru.get(key).replace("%1$s", "%1"));
            assertEquals(english, row.group(3).trim(), ar.get(key).replace("%1$s", "%1"));
            assertEquals(english, row.group(4).trim(), zh.get(key).replace("%1$s", "%1"));
        }
        // The contract's words on Android: all but Copy link (link_copy, the profile's), Paste a link and Import (the
        // desktop's), the line under a warning of the screens in the table of task 56 among them; and the two words of
        // a written file the coordinator gave (09.12.2026), not in its tables.
        assertEquals(16, matched);
        assertEquals("Appearance exported", en.get("air_appearance_exported"));
        assertEquals("The appearance did not go into the file you chose. Try again.",
                     en.get("air_appearance_export_failed"));
        final String links = BubbleTokens.read(RES + "values/strings_links.xml");
        assertTrue(links.contains("<string name=\"link_copy\">Copy link</string>"));
        assertTrue(links.contains("<string name=\"link_copied\">Link copied</string>"));
    }

    // ---- the wiring ----

    @Test
    public void the_rows_the_sheets_the_code_and_the_router_are_wired_as_the_contract_says()
    {
        final String settings = BubbleTokens.read(JAVA + "SettingsTabFragment.java");
        final int rows = settings.indexOf("AirScreenKit.plateOf(context, exportAppearanceRow(context),");
        final int restore = settings.indexOf("AirScreenKit.plateOf(context, restoreRow(context))");
        assertTrue("Export and Import above Restore default appearance", rows > 0 && rows < restore);
        assertTrue(settings.contains("new ActivityResultContracts.CreateDocument(KqExchange.MIME)"));
        assertTrue(settings.contains("appearanceOpenLauncher.launch(new String[]{\"*/*\"})"));
        assertTrue("the link of ours a scanned code holds goes through the router",
                   settings.contains("LinkRouter.open(a, outcome.text);"));
        final String sheets = BubbleTokens.read(JAVA + "AirAppearanceExchange.java");
        assertTrue(sheets.contains("final boolean[] include = {false};"));
        assertTrue(sheets.contains("if (KqExchange.qrOffered(link))"));
        assertTrue(sheets.contains("R.string.air_appearance_too_large_for_code"));
        final String code = BubbleTokens.read(JAVA + "AirQrFullScreen.java");
        assertTrue(code.contains("return show(activity, link, R.string.air_appearance_export, "
                                 + "R.string.air_appearance_export, null, 0,\n                    ErrorCorrectionLevel.M);"));
        final String router = BubbleTokens.read(JAVA + "LinkRouter.java");
        assertEquals("both ways in send a look's link to the preview", 2,
                     router.split("KqExchange.isLookLink\\(", -1).length - 1);
        final String card = BubbleTokens.read(JAVA + "LinkCardActivity.java");
        assertTrue("a refused look speaks its own words on the error screen",
                   card.contains("renderError(drawn, forced, true);"));
        assertTrue("a look's damaged link has no Enter an ID yourself",
                   card.contains("if (KhandaqLink.MESSAGE_DAMAGED.equals(message) && !look)"));
        final String screen = BubbleTokens.read(JAVA + "AirAppearanceImportActivity.java");
        assertTrue("the rows of the preview tell the time at the conversation's clock",
                   screen.contains("AirTranscript.timeText(themed, AirTextPreview.message(lines[i], line, words), line.ours)"));
        assertTrue("in the interface's language", screen.contains("final String words = AirTextPreview.words(themed, line);"));
        final String manifest = BubbleTokens.read("src/main/AndroidManifest.xml");
        assertTrue(manifest.contains("android:name=\"com.zoffcc.applications.trifa.AirAppearanceImportActivity\""));
        assertNotEquals("application/json", KqExchange.MIME);
    }

    // ---- privacy ----

    @Test
    public void nothing_logged_names_a_path_a_link_or_a_colour() throws Exception
    {
        open(new JsonObject());
        final Context context = ApplicationProvider.getApplicationContext();
        final String link = KqExchangeTest.vectors().getAsJsonArray("exports").get(2).getAsJsonObject().get("link")
                                          .getAsString();
        final String damaged = KqExchangeTest.vectors().getAsJsonArray("links").get(9).getAsJsonObject()
                                             .get("input").getAsString();
        final LinkRouterTest.FakeEnv env = new LinkRouterTest.FakeEnv();
        env.ready = true;
        final LinkRouter.Env previous = LinkRouter.swapEnv(env);
        try
        {
            LinkRouter.open(context, link);
            LinkRouter.open(context, damaged);
        }
        finally
        {
            LinkRouter.swapEnv(previous);
        }
        assertEquals(Arrays.asList(link, "damaged " + damaged), env.looks);
        final Uri uri = Uri.parse("content://org.khandaq.test/secret-name.khandaq-appearance");
        shadowOf(context.getContentResolver()).registerInputStream(uri, new ByteArrayInputStream(
                "{\"format\":\"khandaq-appearance\",\"version\":1,\"theme\":\"neon\"}".getBytes(StandardCharsets.UTF_8)));
        final KqLookWork work = new KqLookWork();
        work.readFile(context.getContentResolver(), uri, 1000);
        waitFor(work);
        assertEquals(KqExchange.NEWER, work.code());
        final List<String> said = new ArrayList<>();
        for (final ShadowLog.LogItem item : ShadowLog.getLogs())
        {
            said.add(item.msg);
        }
        assertTrue("the steps were said: " + said, said.toString().contains("import: refused newer"));
        assertTrue(said.toString().contains("refused look:damaged"));
        for (final String line : said)
        {
            for (final String secret : new String[]{"khandaq.org/a", "#1.", "secret-name", uri.toString(),
                                                    "#2a6fdb", "neon", folder.dir.getPath()})
            {
                assertFalse("a log line names " + secret + ": " + line, line != null && line.contains(secret));
            }
        }
    }
}
