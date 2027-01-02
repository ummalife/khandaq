package com.zoffcc.applications.trifa;

import android.app.Application;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, level F, 02.01.2027): the photos of the chat wallpapers are swept only by a document
 * the opening read whole. A stored document this version does not read, one a newer version wrote perhaps, was taken
 * for none: the opening wrote a document of what the phone showed over it, and the sweep deleted every photo it named.
 * Now it stays as it was until the appearance changes, and no photo goes in that session, nor in one whose opening
 * found no document of a profile from before. A new profile and a document read whole sweep as before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AppearanceNotReadTest
{
    /** The folders of the app are those of the test (DeleteGuard): the sweep deletes in them as on a phone. */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private static final String PHOTO = "0123456789abcdef";
    private static final String OTHER = "fedcba9876543210";
    /** What the folder holds before an opening, sorted: two photos, a partial write and a file of no photo. */
    private static final List<String> NAMES = Arrays.asList(PHOTO + ".jpg", PHOTO + ".jpg.part", OTHER + ".jpg",
                                                            "notes.txt");

    private KqPhotoFolder folder;

    @Before
    public void setUp()
    {
        ProfileAppearance.close();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        folder = KqPhotoFolder.of(ApplicationProvider.getApplicationContext());
        clear(folder.dir);
    }

    @After
    public void tearDown()
    {
        ProfileAppearance.close();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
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

    /** The folder as NAMES says, each file with bytes of its own. */
    private void fill() throws IOException
    {
        clear(folder.dir);
        assertTrue(folder.dir.mkdirs());
        for (final String name : NAMES)
        {
            Files.write(new File(folder.dir, name).toPath(), name.getBytes(StandardCharsets.UTF_8));
        }
        assertEquals(NAMES, folder.names());
    }

    /** The profile opens over {@code row}, its photos in the folder of the test. */
    private String open(final ProfileAppearanceTest.Row row, final String legacyChoice, final String legacyFontStep,
                        final boolean newProfile)
    {
        ProfileAppearance.usePhotos(folder);
        return ProfileAppearance.open(row, legacyChoice, legacyFontStep, newProfile);
    }

    @Test
    public void a_stored_document_this_version_does_not_read_is_not_written_over_and_no_photo_goes() throws Exception
    {
        for (final String unread : new String[]{"not json", "[\"dark\"]", "{\"mode\":\"dark\"}",
                                                "{\"format\":\"khandaq-appearance-2\",\"mode\":\"dark\"}"})
        {
            fill();
            final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(unread);
            // A profile from before whose phone showed light at 32 sp: a document it reads would take both.
            assertEquals(unread, ProfileAppearance.LIGHT, open(row, ProfileAppearance.LIGHT, "5", false));
            assertEquals("in force meanwhile: what the phone showed", 1.9f, ProfileAppearance.messageSize(), 0f);
            assertEquals("the stored document stays as it was", unread, row.json);
            assertEquals(0, row.writes);
            assertEquals("no photo goes", NAMES, folder.names());
            ProfileAppearance.close();
        }
    }

    @Test
    public void the_first_change_writes_the_document_of_now_and_the_photos_wait_for_the_next_opening()
            throws Exception
    {
        fill();
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row("not json");
        open(row, ProfileAppearance.LIGHT, null, false);
        ProfileAppearance.chooseDensity(AppearanceDocument.DENSITY_COMPACT);
        assertEquals("a change writes the document of now in its place", 1, row.writes);
        final AppearanceDocument now = AppearanceDocument.read(row.json);
        assertNotNull(row.json, now);
        assertEquals(AppearanceDocument.DENSITY_COMPACT, now.density());
        assertEquals(AppearanceDocument.MODE_LIGHT, now.mode());
        assertEquals("no photo goes in this session, after a write neither", NAMES, folder.names());
        ProfileAppearance.close();

        // The next opening reads it whole, and its sweep deletes what it does not name, as for any profile.
        assertEquals(ProfileAppearance.LIGHT, open(row, ProfileAppearance.DARK, null, false));
        assertEquals(Collections.emptyList(), folder.names());
        assertEquals(1, row.writes);
    }

    @Test
    public void a_choice_that_changes_nothing_writes_nothing_over_it() throws Exception
    {
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row("[\"dark\"]");
        open(row, ProfileAppearance.LIGHT, null, false);
        ProfileAppearance.choose(ProfileAppearance.LIGHT);
        assertEquals("the mode in force chosen again", "[\"dark\"]", row.json);
        assertEquals(0, row.writes);
        ProfileAppearance.choose(ProfileAppearance.DARK);
        assertEquals(1, row.writes);
        final AppearanceDocument dark = AppearanceDocument.read(row.json);
        assertNotNull(row.json, dark);
        assertEquals(AppearanceDocument.MODE_DARK, dark.mode());
        // The document of now is stored: from here a choice writes as in any profile, one that changes nothing too.
        ProfileAppearance.choose(ProfileAppearance.DARK);
        assertEquals(2, row.writes);
        ProfileAppearance.close();

        // The same once another setting wrote the document of now.
        final ProfileAppearanceTest.Row other = new ProfileAppearanceTest.Row("not json");
        open(other, ProfileAppearance.LIGHT, null, false);
        ProfileAppearance.chooseDensity(AppearanceDocument.DENSITY_COMPACT);
        assertEquals(1, other.writes);
        ProfileAppearance.choose(ProfileAppearance.LIGHT);
        assertEquals(2, other.writes);
    }

    @Test
    public void a_profile_with_no_document_is_written_as_before_and_no_photo_goes_in_that_session() throws Exception
    {
        fill();
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(null);
        assertEquals(ProfileAppearance.DARK, open(row, ProfileAppearance.DARK, null, false));
        assertEquals("written at once, as before", 1, row.writes);
        assertEquals("no photo goes in that session", NAMES, folder.names());
        ProfileAppearance.chooseDensity(AppearanceDocument.DENSITY_COMPACT);
        assertEquals(2, row.writes);
        assertEquals("after a write neither", NAMES, folder.names());
        ProfileAppearance.close();

        open(row, ProfileAppearance.LIGHT, null, false);
        assertEquals("the next opening reads it whole and sweeps", Collections.emptyList(), folder.names());
    }

    @Test
    public void a_new_profile_and_a_document_read_whole_sweep_as_before() throws Exception
    {
        fill();
        open(new ProfileAppearanceTest.Row(null), ProfileAppearance.DARK, null, true);
        assertEquals("a new profile has no photos of before", Collections.emptyList(), folder.names());
        ProfileAppearance.close();

        fill();
        final ProfileAppearanceTest.Row whole = new ProfileAppearanceTest.Row(
                "{\"format\":\"khandaq-appearance\",\"background\":{\"kind\":\"photo\",\"photo\":\"" + PHOTO + "\"}}");
        open(whole, ProfileAppearance.LIGHT, null, false);
        assertEquals("what its document does not name goes", Collections.singletonList(PHOTO + ".jpg"),
                     folder.names());
        assertTrue(ProfileAppearance.applyBackground(KqBackground.Background.none()));
        assertEquals("and after a write", Collections.emptyList(), folder.names());
    }
}
