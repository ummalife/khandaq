package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): a read of the profile's appearance that does not go through is not a
 * profile with no document. Taken for one, the opening wrote a document of defaults over the profile's and the sweep
 * deleted every photo the profile's named (ProfileAppearance.open). It writes nothing and deletes nothing now: the
 * profile opens as in the system for that start (ProfileStore), and the next start that reads the document opens it
 * with its photos. On a database made by every step of the app's schema, its statements as sorm builds them.
 *
 * <p>The SQLite of Android (NATIVE), as OpenCutShortTest.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class AppearanceReadFailsTest
{
    /** The folders of the app are those of the test (DeleteGuard): the sweep deletes in them as on a phone. */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private static final String PHOTO = "0123456789abcdef";
    /** The profile's document: dark, and a photo of its own for the chats. */
    private static final String DOCUMENT = "{\"format\":\"khandaq-appearance\",\"mode\":\"dark\","
                                           + "\"background\":{\"kind\":\"photo\",\"photo\":\"" + PHOTO + "\"}}";

    private SQLiteDatabase db;
    private OrmaDatabase ormaBefore;
    private Connection sqldbBefore;
    private KqPhotoFolder folder;
    /** Whether a read of TRIFADatabaseGlobalsNew fails now. */
    private volatile boolean readsFail = false;

    @Before
    public void setUp() throws IOException
    {
        ProfileAppearance.close();
        db = SQLiteDatabase.openOrCreateDatabase(new File(own.getRoot(), "main.db"), null);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        final ContentValues row = new ContentValues();
        row.put("key", ProfileAppearance.PROFILE_KEY);
        row.put("value", DOCUMENT);
        db.insertOrThrow("TRIFADatabaseGlobalsNew", null, row);
        ormaBefore = TrifaToxService.orma;
        // sorm builds the statements; they run on the test's database.
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        sqldbBefore = OrmaDatabase.sqldb;
        OrmaDatabase.sqldb = SqliteJdbcForTest.forSteps(db, sql -> {
        }, sql -> {
            if (readsFail && sql.contains("TRIFADatabaseGlobalsNew"))
            {
                throw new IllegalStateException("disk I/O error");
            }
        });
        folder = KqPhotoFolder.of(ApplicationProvider.getApplicationContext());
        clear(folder.dir);
        folder.write(PHOTO, new byte[]{1, 2, 3});
    }

    @After
    public void tearDown()
    {
        ProfileAppearance.close();
        OrmaDatabase.sqldb = sqldbBefore;
        TrifaToxService.orma = ormaBefore;
        db.close();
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
        // noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    /** The row of the document as the database keeps it, read past the store. */
    private String stored()
    {
        try (Cursor c = db.rawQuery("SELECT value FROM TRIFADatabaseGlobalsNew WHERE key = ?",
                                    new String[]{ProfileAppearance.PROFILE_KEY}))
        {
            return c.moveToNext() ? c.getString(0) : null;
        }
    }

    @Test
    public void a_failed_read_of_a_global_option_is_not_taken_for_absent()
    {
        final ProfileAppearance.Store store = ProfileAppearance.profileDatabase();
        assertEquals("a read that goes through", DOCUMENT, store.read());
        readsFail = true;
        try
        {
            final String read = store.read();
            fail("a read that failed came back as " + read);
        }
        catch (RuntimeException expected)
        {
            // not read: nothing is known of the row
        }
        readsFail = false;
        db.execSQL("DELETE FROM TRIFADatabaseGlobalsNew");
        assertNull("a profile with no row of it", store.read());
    }

    @Test
    public void a_store_that_fails_to_read_keeps_the_document_and_the_photos()
    {
        readsFail = true;
        ProfileAppearance.usePhotos(folder);
        try
        {
            ProfileAppearance.open(ProfileAppearance.profileDatabase(), ProfileAppearance.LIGHT, null, false);
        }
        catch (RuntimeException expected)
        {
            // ProfileStore opens the profile as in the system for this start
        }
        readsFail = false;
        assertEquals("the document stays", DOCUMENT, stored());
        assertTrue("its photo stays", folder.has(PHOTO));
        assertFalse("no document of defaults in force", ProfileAppearance.isOpen());

        // The next start reads it: the profile's look and its photo, as they were.
        ProfileAppearance.close();
        ProfileAppearance.usePhotos(folder);
        assertEquals(ProfileAppearance.DARK,
                     ProfileAppearance.open(ProfileAppearance.profileDatabase(), ProfileAppearance.LIGHT, null,
                                            false));
        assertEquals(DOCUMENT, stored());
        assertTrue(folder.has(PHOTO));
    }
}
