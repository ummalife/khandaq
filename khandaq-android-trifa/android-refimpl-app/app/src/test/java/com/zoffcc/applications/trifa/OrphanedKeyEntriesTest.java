package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the copies of the database key that open nothing now, as after the
 * preferences came back onto another phone or while the Keystore does not give its key, stay while the profile's
 * database is there (DbSecretKeyStorage.recoverInconsistentUnlockStateIfNeeded): they are the only way into it, and a
 * later start that reads them opens it. Without a database they go as before, and the first launch comes back. The
 * Android Keystore is not in Robolectric, so a copy in it is a text that no key opens here.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class OrphanedKeyEntriesTest
{
    /** The copies of the key: the Keystore's, the device's, the last that worked. */
    private static final String[] COPIES = {"DB_secrect_key_enc", "DB_secrect_key_iv", "DB_secrect_key_devbk_enc",
                                            "DB_secrect_key_devbk_iv", "DB_last_working_key_enc",
                                            "DB_last_working_key_iv"};
    private static final String MIGRATED = "DB_secrect_key_keystore_migrated";
    private static final String DONE = "PW_SET_SCREEN_DONE";

    private Application app;
    private SharedPreferences prefs;
    private File database;
    private String userHashBefore;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
        database = new File(app.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME);
        // noinspection ResultOfMethodCallIgnored
        database.delete();
        // The key of a password typed in this run comes first among the candidates: none here.
        userHashBefore = TRIFAGlobals.PREF__DB_secrect_key__user_hash;
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = "";
    }

    @After
    public void tearDown()
    {
        // noinspection ResultOfMethodCallIgnored
        database.delete();
        prefs.edit().clear().commit();
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = userHashBefore;
    }

    /** A profile without a password of its own, its first launch done, whose copies of the key open nothing here. */
    private void copiesThatOpenNothing()
    {
        final SharedPreferences.Editor edit = prefs.edit().putBoolean(DONE, true).putBoolean(MIGRATED, true);
        for (int i = 0; i < COPIES.length; i++)
        {
            edit.putString(COPIES[i], text(i % 2 == 0 ? 48 : 12, i));
        }
        edit.commit();
    }

    /** Bytes no key decrypts, as the preferences keep them (Base64). */
    private static String text(final int length, final int seed)
    {
        final byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++)
        {
            bytes[i] = (byte) (i * 37 + seed * 11 + 5);
        }
        return Base64.encodeToString(bytes, Base64.NO_WRAP);
    }

    @Test
    public void orphaned_key_entries_stay_while_a_database_is_there() throws IOException
    {
        copiesThatOpenNothing();
        Files.write(database.toPath(), new byte[4096]);
        assertEquals("no copy opens the database now", "", DbSecretKeyStorage.resolveDbSecretKey(app));

        final boolean changed = DbSecretKeyStorage.recoverInconsistentUnlockStateIfNeeded(app);

        for (final String copy : COPIES)
        {
            assertTrue(copy + " is kept", prefs.contains(copy));
        }
        assertTrue(prefs.getBoolean(MIGRATED, false));
        assertTrue("no first launch over the profile", prefs.getBoolean(DONE, false));
        assertFalse("nothing changed", changed);
        assertTrue(database.isFile());
    }

    @Test
    public void with_no_database_the_orphans_go_as_before()
    {
        copiesThatOpenNothing();

        assertTrue(DbSecretKeyStorage.recoverInconsistentUnlockStateIfNeeded(app));

        for (final String copy : COPIES)
        {
            assertFalse(copy + " goes", prefs.contains(copy));
        }
        assertFalse(prefs.contains(MIGRATED));
        assertFalse("the first launch comes back", prefs.getBoolean(DONE, true));
    }
}
