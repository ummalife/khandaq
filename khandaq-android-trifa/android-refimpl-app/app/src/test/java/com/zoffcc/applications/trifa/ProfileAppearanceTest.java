package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.test.core.app.ApplicationProvider;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 2): the theme belongs to the profile (design/DESIGN.md, "One appearance document"). Each
 * profile keeps its own mode in its database; a profile from before takes the mode this phone showed, once, and a new
 * one takes nothing of it; the old shared key is never written; before a profile opens the system decides; what a newer
 * version wrote is kept.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ProfileAppearanceTest
{
    /** A profile's TRIFADatabaseGlobalsNew row, in memory. */
    static final class Row implements ProfileAppearance.Store
    {
        @Nullable
        String json;
        int writes = 0;

        Row(@Nullable final String json)
        {
            this.json = json;
        }

        @Nullable
        @Override
        public String read()
        {
            return json;
        }

        @Override
        public void write(@NonNull final String json)
        {
            this.json = json;
            writes++;
        }
    }

    private SharedPreferences prefs;

    @Before
    public void setUp()
    {
        prefs = PreferenceManager.getDefaultSharedPreferences(ApplicationProvider.getApplicationContext());
        prefs.edit().clear().commit();
        ProfileAppearance.close();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    @After
    public void tearDown()
    {
        ProfileAppearance.close();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    @Test
    public void each_profile_keeps_a_mode_of_its_own() throws Exception
    {
        final Row first = new Row(null);
        final Row second = new Row(null);
        ProfileAppearance.open(first, null, true);
        ProfileAppearance.choose(ProfileAppearance.DARK);
        ProfileAppearance.close();
        ProfileAppearance.open(second, null, true);
        ProfileAppearance.choose(ProfileAppearance.LIGHT);
        ProfileAppearance.close();

        final int inForce = AppCompatDelegate.getDefaultNightMode();
        assertEquals(ProfileAppearance.DARK, ProfileAppearance.open(first, null, false));
        assertEquals("opening reads; the caller applies", inForce, AppCompatDelegate.getDefaultNightMode());
        ProfileAppearance.apply(ProfileAppearance.choice());
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, AppCompatDelegate.getDefaultNightMode());
        ProfileAppearance.close();
        assertEquals(ProfileAppearance.LIGHT, ProfileAppearance.open(second, null, false));
        assertEquals("dark", new JSONObject(first.json).getString("mode"));
        assertEquals("light", new JSONObject(second.json).getString("mode"));
    }

    @Test
    public void a_profile_from_before_takes_what_the_phone_showed_and_a_new_one_nothing() throws Exception
    {
        final Row before = new Row(null);
        assertEquals(ProfileAppearance.DARK, ProfileAppearance.open(before, ProfileAppearance.DARK, false));
        assertEquals("written at once", 1, before.writes);
        assertEquals("dark", new JSONObject(before.json).getString("mode"));
        assertEquals("khandaq-appearance", new JSONObject(before.json).getString("format"));
        ProfileAppearance.close();
        // Every value dark_mode_pref held reads as applyDarkModeFromPref read it.
        assertEquals(ProfileAppearance.LIGHT, ProfileAppearance.open(new Row(null), "2", false));
        assertEquals(ProfileAppearance.LIGHT, ProfileAppearance.open(new Row(null), "5", false));
        assertEquals(ProfileAppearance.SYSTEM, ProfileAppearance.open(new Row(null), "0", false));
        assertEquals(ProfileAppearance.SYSTEM, ProfileAppearance.open(new Row(null), null, false));

        final Row made = new Row(null);
        assertEquals(ProfileAppearance.SYSTEM, ProfileAppearance.open(made, ProfileAppearance.DARK, true));
        assertEquals("system", new JSONObject(made.json).getString("mode"));

        // Once a profile keeps its own, what the phone showed does not count any more.
        ProfileAppearance.close();
        assertEquals(ProfileAppearance.DARK, ProfileAppearance.open(before, ProfileAppearance.LIGHT, false));
        assertEquals(1, before.writes);
    }

    @Test
    public void a_choice_goes_into_the_profile_and_the_old_key_is_never_written()
    {
        prefs.edit().putString(ProfileAppearance.LEGACY_KEY, ProfileAppearance.DARK).commit();
        final Row row = new Row(null);
        ProfileAppearance.open(row, prefs.getString(ProfileAppearance.LEGACY_KEY, null), false);
        ProfileAppearance.choose(ProfileAppearance.LIGHT);
        assertEquals(ProfileAppearance.LIGHT, ProfileAppearance.choice());
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.getDefaultNightMode());
        assertEquals(ProfileAppearance.DARK, prefs.getString(ProfileAppearance.LEGACY_KEY, null));
        assertTrue(row.json, row.json.contains("\"light\""));
    }

    @Test
    public void before_a_profile_opens_the_system_decides()
    {
        assertFalse(ProfileAppearance.isOpen());
        assertEquals(ProfileAppearance.SYSTEM, ProfileAppearance.choice());
        final Row row = new Row(null);
        ProfileAppearance.open(row, ProfileAppearance.DARK, false);
        assertEquals(ProfileAppearance.DARK, ProfileAppearance.choice());
        ProfileAppearance.close();
        assertEquals("nothing reads the closed profile's mode", ProfileAppearance.SYSTEM, ProfileAppearance.choice());
        // A choice with no profile open is kept nowhere.
        final int writes = row.writes;
        ProfileAppearance.choose(ProfileAppearance.LIGHT);
        assertEquals(writes, row.writes);
        // A new profile starts as in the system, before its main screen is made.
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        ProfileAppearance.startNewProfile();
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, AppCompatDelegate.getDefaultNightMode());
    }

    @Test
    public void a_new_profile_lists_its_chats_compact_and_one_from_before_as_it_did() throws Exception
    {
        assertEquals("before a profile opens", AppearanceDocument.DENSITY_REGULAR, ProfileAppearance.density());
        ProfileAppearance.chooseDensity(AppearanceDocument.DENSITY_COMPACT);
        assertEquals("nothing to keep it in", AppearanceDocument.DENSITY_REGULAR, ProfileAppearance.density());

        final Row before = new Row(null);
        ProfileAppearance.open(before, ProfileAppearance.DARK, false);
        assertEquals(AppearanceDocument.DENSITY_REGULAR, ProfileAppearance.density());
        assertFalse(before.json, new JSONObject(before.json).has("density"));
        ProfileAppearance.close();

        final Row made = new Row(null);
        ProfileAppearance.open(made, null, true);
        assertEquals(AppearanceDocument.DENSITY_COMPACT, ProfileAppearance.density());
        assertEquals("compact", new JSONObject(made.json).getString("density"));
        final int generation = ProfileAppearance.generation();
        final int writes = made.writes;
        ProfileAppearance.chooseDensity(AppearanceDocument.DENSITY_COMPACT);
        assertEquals("the same choice writes nothing", writes, made.writes);
        assertEquals(generation, ProfileAppearance.generation());
        ProfileAppearance.chooseDensity(AppearanceDocument.DENSITY_REGULAR);
        assertEquals("regular", new JSONObject(made.json).getString("density"));
        assertTrue("the list draws itself again", ProfileAppearance.generation() > generation);
        ProfileAppearance.close();
        ProfileAppearance.open(made, null, false);
        assertEquals(AppearanceDocument.DENSITY_REGULAR, ProfileAppearance.density());
        ProfileAppearance.close();

        // A density this version does not know reads as Regular and stays until another is chosen.
        final String newer = "{\"format\":\"khandaq-appearance\",\"version\":2,\"density\":\"airy\"}";
        final Row row = new Row(newer);
        ProfileAppearance.open(row, null, false);
        assertEquals(AppearanceDocument.DENSITY_REGULAR, ProfileAppearance.density());
        ProfileAppearance.chooseDensity(AppearanceDocument.DENSITY_REGULAR);
        assertEquals(newer, row.json);
        ProfileAppearance.chooseDensity(AppearanceDocument.DENSITY_COMPACT);
        assertEquals("compact", new JSONObject(row.json).getString("density"));
        assertEquals(2, new JSONObject(row.json).getInt("version"));
    }

    @Test
    public void the_faces_per_script_go_into_the_profile_and_what_a_newer_version_wrote_stays() throws Exception
    {
        assertEquals("before a profile opens", AppearanceDocument.FACE_PLEX, ProfileAppearance.latin());
        assertEquals(AppearanceDocument.FACE_PLEX, ProfileAppearance.arabic());
        final String newer = "{\"format\":\"khandaq-appearance\",\"version\":2,\"type\":{\"message\":1.25,"
                             + "\"families\":{\"latin\":\"plex\",\"arabic\":\"kufi\",\"cjk\":\"system\"}}}";
        final Row row = new Row(newer);
        ProfileAppearance.open(row, null, false);
        assertEquals("a face not known here reads as Plex", AppearanceDocument.FACE_PLEX, ProfileAppearance.arabic());
        final int generation = ProfileAppearance.generation();
        ProfileAppearance.chooseFaces(AppearanceDocument.FACE_PLEX, AppearanceDocument.FACE_PLEX);
        assertEquals("reads as what is kept: nothing written", newer, row.json);
        assertEquals(generation, ProfileAppearance.generation());

        ProfileAppearance.chooseFaces(AppearanceDocument.FACE_SYSTEM, AppearanceDocument.FACE_NASKH);
        assertTrue("message text is drawn again", ProfileAppearance.generation() > generation);
        final JSONObject type = new JSONObject(row.json).getJSONObject("type");
        assertEquals(1.25, type.getDouble("message"), 0d);
        final JSONObject families = type.getJSONObject("families");
        assertEquals("system", families.getString("latin"));
        assertEquals("naskh", families.getString("arabic"));
        assertEquals("system", families.getString("cjk"));
        assertEquals(2, new JSONObject(row.json).getInt("version"));
        ProfileAppearance.close();

        ProfileAppearance.open(row, null, false);
        assertEquals(AppearanceDocument.FACE_SYSTEM, ProfileAppearance.latin());
        assertEquals(AppearanceDocument.FACE_NASKH, ProfileAppearance.arabic());
        ProfileAppearance.close();

        final Row made = new Row(null);
        ProfileAppearance.open(made, null, true);
        assertEquals("a new profile: Plex for both", AppearanceDocument.FACE_PLEX, ProfileAppearance.latin());
        assertEquals(AppearanceDocument.FACE_PLEX, ProfileAppearance.arabic());
        assertFalse(made.json, new JSONObject(made.json).has("type"));
        ProfileAppearance.chooseFaces(AppearanceDocument.FACE_PLEX, AppearanceDocument.FACE_SYSTEM);
        assertEquals("system", new JSONObject(made.json).getJSONObject("type").getJSONObject("families")
                                                        .getString("arabic"));
    }

    @Test
    public void what_a_newer_version_wrote_is_kept() throws Exception
    {
        final String newer = "{\"format\":\"khandaq-appearance\",\"version\":3,\"mode\":\"dusk\",\"theme\":\"sand\","
                             + "\"chats\":{\"A1\":{\"kind\":\"solid\"}}}";
        final Row row = new Row(newer);
        assertEquals("an unknown mode reads as the system's", ProfileAppearance.SYSTEM,
                     ProfileAppearance.open(row, ProfileAppearance.DARK, false));
        assertEquals("read, not written", newer, row.json);
        ProfileAppearance.choose(ProfileAppearance.DARK);
        final JSONObject kept = new JSONObject(row.json);
        assertEquals(3, kept.getInt("version"));
        assertEquals("sand", kept.getString("theme"));
        assertEquals("solid", kept.getJSONObject("chats").getJSONObject("A1").getString("kind"));
        assertEquals("dark", kept.getString("mode"));

        // A choice that reads as what is kept writes nothing new into the document.
        final AppearanceDocument dusk = AppearanceDocument.read(newer);
        assertNotNull(dusk);
        dusk.setMode(AppearanceDocument.MODE_SYSTEM);
        assertEquals("reads as the system's already: kept", "dusk", new JSONObject(dusk.toJson()).getString("mode"));
        final AppearanceDocument same = AppearanceDocument.read("{\"format\":\"khandaq-appearance\",\"mode\":\"dark\"}");
        assertNotNull(same);
        final String before = same.toJson();
        same.setMode(AppearanceDocument.MODE_DARK);
        assertEquals(before, same.toJson());
    }

    @Test
    public void a_text_that_is_not_a_document_is_none()
    {
        assertNull(AppearanceDocument.read(null));
        assertNull(AppearanceDocument.read("[\"dark\"]"));
        assertNull(AppearanceDocument.read("{\"mode\":\"dark\"}"));
        assertNull(AppearanceDocument.read("{\"format\":\"other\",\"mode\":\"dark\"}"));
        assertNull(AppearanceDocument.read("not json"));
        // A profile whose row is broken takes what the phone showed, as one without a row.
        final Row row = new Row("[\"dark\"]");
        assertEquals(ProfileAppearance.LIGHT, ProfileAppearance.open(row, ProfileAppearance.LIGHT, false));
        assertNotNull(AppearanceDocument.read(row.json));
    }
}
