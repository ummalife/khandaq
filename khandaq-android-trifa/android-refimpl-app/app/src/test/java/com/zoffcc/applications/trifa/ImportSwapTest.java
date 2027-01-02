package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.OrmaDatabase;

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
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, W8b): an import of a Tox save over the profile keeps its identity and its history
 * (ImportSwap), on real files in the folders of the test and a real SQLite file with the tables of a new profile
 * (AppSchemaForTest), with the disk failing or the process ending at each step. The import wipes no table and leaves
 * the live save as it was, unless the new one took its place whole. The start takes back or finishes what a process
 * left halfway, gives the place of a new save that does not open back to the save before it, and wipes the tables in
 * one transaction or not at all. The copy before goes once the chats are loaded; one no import holds is parked and
 * never deleted. Delete profile and Erase everything take the files and the state. Then, read from the source, the
 * places that call it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ImportSwapTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String ANCHOR = "kq_own_tox_pubkey";
    private static final String OURS = "A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1";
    /** 2026-01-02 10:33:20 UTC, the time of a parked copy's name. */
    private static final long MOMENT = 1_767_350_000_000L;
    private static final byte[] OLD = bytes("the save of the profile", 400);
    private static final byte[] NEW = bytes("the save chosen to import", 300);
    private static final byte[] SECOND = bytes("a second save chosen", 350);

    /** The folders of the app are those of the test (DeleteGuard). */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private Context context;
    private SharedPreferences prefs;
    private File dir;
    private File live;
    private File staged;
    private File before;
    private SQLiteDatabase db;
    private Connection sqldbBefore;
    private ImportSwap.Disk diskBefore;
    private LongSupplier clockBefore;
    private Consumer<Context> storesBefore;
    /** The statements that wrote, in order. */
    private final List<String> writes = new ArrayList<>();
    /** A write whose statement holds this fails. */
    private volatile String failOn = null;
    /** What the disk was asked, in order, by the names of the files. */
    private final List<String> asked = new ArrayList<>();
    /** What the start took beside the tables, with the rows left then. */
    private final List<String> storesGone = new ArrayList<>();
    /** Before each step of the disk: it may throw. */
    private Fault fault = (step, from, to) -> {
    };
    /** The name of the file whose read back differs. */
    private String differs = null;

    /** The process ends here, in the middle of the work: nothing after it runs, no catch of an exception either. */
    private static final class ProcessEnds extends Error
    {
    }

    private interface Fault
    {
        void before(String step, File from, File to) throws IOException;
    }

    /** The disk of the phone, asked through the test. */
    private final ImportSwap.Disk disk = new ImportSwap.Disk()
    {
        @Override
        public void copy(final File from, final File to) throws IOException
        {
            asked.add("copy " + from.getName() + " " + to.getName());
            fault.before("copy", from, to);
            ImportSwap.PHONE.copy(from, to);
        }

        @Override
        public boolean same(final File a, final File b) throws IOException
        {
            asked.add("same " + a.getName() + " " + b.getName());
            fault.before("same", a, b);
            return !b.getName().equals(differs) && ImportSwap.PHONE.same(a, b);
        }

        @Override
        public void move(final File from, final File to) throws IOException
        {
            asked.add("move " + from.getName() + " " + to.getName());
            fault.before("move", from, to);
            ImportSwap.PHONE.move(from, to);
        }
    };

    @Before
    public void setUp() throws IOException
    {
        context = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().clear().commit();
        dir = context.getFilesDir();
        live = new File(dir, ImportSwap.LIVE);
        staged = new File(dir, ImportSwap.STAGED);
        before = new File(dir, ImportSwap.BEFORE);
        write(live, OLD);
        prefs.edit().putString(ANCHOR, OURS).commit();
        diskBefore = ImportSwap.disk;
        clockBefore = ImportSwap.clock;
        storesBefore = ImportSwap.stores;
        ImportSwap.disk = disk;
        ImportSwap.clock = () -> MOMENT;
        ImportSwap.stores = c -> storesGone.add("gone with " + rows() + " rows left");
        db = SQLiteDatabase.openOrCreateDatabase(new File(own.getRoot(), "main.db"), null);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        for (final String table : ImportSwap.TABLES)
        {
            db.insertOrThrow(table, null, row(table));
        }
        sqldbBefore = OrmaDatabase.sqldb;
        OrmaDatabase.sqldb = SqliteJdbcForTest.forSteps(db, sql -> {
            writes.add(sql);
            if (failOn != null && sql.contains(failOn))
            {
                throw new IllegalStateException("disk I/O error");
            }
        });
    }

    @After
    public void tearDown()
    {
        ImportSwap.disk = diskBefore;
        ImportSwap.clock = clockBefore;
        ImportSwap.stores = storesBefore;
        OrmaDatabase.sqldb = sqldbBefore;
        db.close();
        prefs.edit().clear().commit();
    }

    // ---- the import ----

    @Test
    public void an_import_puts_the_new_save_in_place_keeps_the_one_before_and_wipes_no_table() throws IOException
    {
        assertTrue(ImportSwap.swapIn(context, dir, chosen(NEW)));

        same(NEW, live);
        same(OLD, before);
        assertFalse("nothing beside it", staged.exists());
        assertEquals(ImportSwap.SWAPPED, prefs.getString(ImportSwap.PREF, null));
        assertTrue("the mark of the import", ImportHold.holds(prefs));
        assertEquals("the own key before", OURS, prefs.getString(ImportHold.KEY_BEFORE, null));
        assertTrue("the new identity is let in once",
                   prefs.getBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, false));
        assertEquals("every row stays", ImportSwap.TABLES.length, rows());
        assertEquals("no statement", Collections.emptyList(), writes);
        assertEquals(Collections.emptyList(), storesGone);
        assertEquals(Arrays.asList("copy chosen.tox savedata.tox.import", "same chosen.tox savedata.tox.import",
                                   "copy savedata.tox savedata.tox.pre-import",
                                   "same savedata.tox savedata.tox.pre-import",
                                   "move savedata.tox.import savedata.tox"), asked);
    }

    @Test
    public void a_write_that_fails_leaves_the_live_save_and_writes_no_mark() throws IOException
    {
        fault = (step, from, to) -> {
            if (step.equals("copy") && to.equals(staged))
            {
                write(to, Arrays.copyOf(NEW, 100));
                throw new IOException("no space left on device");
            }
        };
        assertFalse(ImportSwap.swapIn(context, dir, chosen(NEW)));
        assertEquals(Collections.singletonList("copy chosen.tox savedata.tox.import"), asked);
        untouched();
    }

    @Test
    public void a_save_read_back_other_than_the_file_chosen_leaves_the_live_save_and_writes_no_mark()
            throws IOException
    {
        differs = ImportSwap.STAGED;
        assertFalse(ImportSwap.swapIn(context, dir, chosen(NEW)));
        assertEquals(Arrays.asList("copy chosen.tox savedata.tox.import", "same chosen.tox savedata.tox.import"),
                     asked);
        untouched();
    }

    @Test
    public void a_copy_before_that_fails_takes_the_import_back_whole() throws IOException
    {
        differs = ImportSwap.BEFORE;
        assertFalse(ImportSwap.swapIn(context, dir, chosen(NEW)));
        assertTrue(asked.contains("same savedata.tox savedata.tox.pre-import"));
        assertFalse("never the rename", asked.contains("move savedata.tox.import savedata.tox"));
        untouched();
    }

    @Test
    public void a_rename_that_fails_takes_the_import_back_whole() throws IOException
    {
        fault = (step, from, to) -> {
            if (step.equals("move") && to.equals(live))
            {
                throw new IOException("read-only file system");
            }
        };
        assertFalse(ImportSwap.swapIn(context, dir, chosen(NEW)));
        assertTrue(asked.contains("move savedata.tox.import savedata.tox"));
        untouched();
    }

    @Test
    public void a_second_import_before_a_start_keeps_the_first_copy_and_the_first_key() throws IOException
    {
        assertTrue(ImportSwap.swapIn(context, dir, chosen(NEW)));
        asked.clear();
        assertTrue(ImportSwap.swapIn(context, dir, chosen(SECOND)));

        same(SECOND, live);
        same(OLD, before);
        assertFalse(asked.toString(), asked.contains("copy savedata.tox savedata.tox.pre-import"));
        assertEquals(ImportSwap.SWAPPED, prefs.getString(ImportSwap.PREF, null));
        assertEquals(OURS, prefs.getString(ImportHold.KEY_BEFORE, null));
        assertEquals(ImportSwap.TABLES.length, rows());
    }

    @Test
    public void a_second_import_that_fails_leaves_the_first_as_it_was() throws IOException
    {
        assertTrue(ImportSwap.swapIn(context, dir, chosen(NEW)));
        fault = (step, from, to) -> {
            if (step.equals("move") && to.equals(live))
            {
                throw new IOException("read-only file system");
            }
        };
        assertFalse(ImportSwap.swapIn(context, dir, chosen(SECOND)));

        same(NEW, live);
        same(OLD, before);
        assertFalse(staged.exists());
        assertEquals(ImportSwap.SWAPPED, prefs.getString(ImportSwap.PREF, null));
        assertTrue(ImportHold.holds(prefs));
        assertTrue(prefs.getBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, false));
    }

    /**
     * Over an import whose tables a start wiped and whose chats no start loaded yet: taken back, the new import leaves
     * the mark of that one and its copy before as they were.
     */
    @Test
    public void an_import_taken_back_over_one_whose_chats_no_start_loaded_leaves_that_one_as_it_was()
            throws IOException
    {
        write(live, NEW);
        write(before, OLD);
        assertTrue(ImportHold.begin(prefs));
        fault = (step, from, to) -> {
            if (step.equals("move") && to.equals(live))
            {
                throw new IOException("read-only file system");
            }
        };
        assertFalse(ImportSwap.swapIn(context, dir, chosen(SECOND)));

        same(NEW, live);
        same(OLD, before);
        assertFalse(staged.exists());
        assertNull(prefs.getString(ImportSwap.PREF, null));
        assertTrue("the mark of the import before", ImportHold.holds(prefs));
        assertEquals(OURS, prefs.getString(ImportHold.KEY_BEFORE, null));
        assertFalse(prefs.contains(MainActivity.PREF_IDENTITY_REANCHOR_ONCE));
        assertTrue(asked.contains("move savedata.tox.import savedata.tox"));
    }

    // ---- a process that ends halfway ----

    @Test
    public void an_import_the_process_left_before_its_rename_is_taken_back_by_the_next_start() throws IOException
    {
        fault = (step, from, to) -> {
            if (step.equals("move") && to.equals(live))
            {
                throw new ProcessEnds();
            }
        };
        final File src = chosen(NEW);
        ends(() -> ImportSwap.swapIn(context, dir, src));
        assertEquals(ImportSwap.READY, prefs.getString(ImportSwap.PREF, null));
        fault = (step, from, to) -> {
        };

        ImportSwap.settle(context, dir);
        untouched();
    }

    @Test
    public void a_copy_before_the_end_of_the_process_cut_short_is_parked_and_not_deleted() throws IOException
    {
        fault = (step, from, to) -> {
            if (step.equals("copy") && to.equals(before))
            {
                write(to, Arrays.copyOf(OLD, 150));
                throw new ProcessEnds();
            }
        };
        final File src = chosen(NEW);
        ends(() -> ImportSwap.swapIn(context, dir, src));
        fault = (step, from, to) -> {
        };

        ImportSwap.settle(context, dir);
        same(OLD, live);
        assertFalse(staged.exists());
        assertFalse(before.exists());
        same(Arrays.copyOf(OLD, 150), parked(MOMENT));
        assertNoMarks();
    }

    @Test
    public void a_rename_the_state_did_not_follow_is_finished_by_the_next_start() throws IOException
    {
        write(live, NEW);
        write(before, OLD);
        prefs.edit().putString(ImportSwap.PREF, ImportSwap.READY).commit();
        assertTrue(ImportHold.begin(prefs));

        ImportSwap.settle(context, dir);
        assertEquals(ImportSwap.SWAPPED, prefs.getString(ImportSwap.PREF, null));
        same(NEW, live);
        same(OLD, before);
        assertTrue(ImportSwap.atStart(context, dir, false));
        assertEquals(0, rows());
    }

    @Test
    public void a_second_import_the_process_left_before_its_rename_leaves_the_first_in_place() throws IOException
    {
        write(live, NEW);
        write(before, OLD);
        write(staged, SECOND);
        prefs.edit().putString(ImportSwap.PREF, ImportSwap.SWAPPED).commit();
        assertTrue(ImportHold.begin(prefs));

        ImportSwap.settle(context, dir);
        assertFalse("the new save of the second goes", staged.exists());
        same(NEW, live);
        same(OLD, before);
        assertEquals(ImportSwap.SWAPPED, prefs.getString(ImportSwap.PREF, null));
        assertTrue(ImportHold.holds(prefs));
    }

    @Test
    public void a_rename_that_never_reached_the_disk_is_taken_back() throws IOException
    {
        write(before, OLD);
        write(staged, NEW);
        prefs.edit().putString(ImportSwap.PREF, ImportSwap.SWAPPED)
             .putBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, true).commit();
        assertTrue(ImportHold.begin(prefs));

        ImportSwap.settle(context, dir);
        untouched();
    }

    @Test
    public void a_start_that_ended_while_the_save_went_back_finishes_it() throws IOException
    {
        write(live, NEW);
        write(before, OLD);
        prefs.edit().putString(ImportSwap.PREF, ImportSwap.BACK)
             .putBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, true).commit();
        assertTrue(ImportHold.begin(prefs));

        ImportSwap.settle(context, dir);
        same(OLD, live);
        assertFalse(before.exists());
        assertNoMarks();

        // After the rename, before the marks.
        prefs.edit().putString(ImportSwap.PREF, ImportSwap.BACK).commit();
        assertTrue(ImportHold.begin(prefs));
        ImportSwap.settle(context, dir);
        same(OLD, live);
        assertNoMarks();
    }

    @Test
    public void a_new_save_no_import_goes_on_with_is_deleted_by_the_start() throws IOException
    {
        write(staged, NEW);
        ImportSwap.settle(context, dir);
        assertFalse(staged.exists());
        same(OLD, live);
    }

    // ---- the start ----

    @Test
    public void the_start_wipes_every_table_in_one_transaction_then_what_is_beside_them_then_the_state()
            throws IOException
    {
        assertTrue(ImportSwap.swapIn(context, dir, chosen(NEW)));

        assertTrue(ImportSwap.atStart(context, dir, false));
        assertEquals(0, rows());
        final List<String> deletes = new ArrayList<>();
        for (final String table : ImportSwap.TABLES)
        {
            deletes.add("DELETE FROM \"" + table + "\"");
        }
        assertEquals(deletes, writes);
        assertEquals("after the tables, once", Collections.singletonList("gone with 0 rows left"), storesGone);
        assertFalse(prefs.contains(ImportSwap.PREF));
        assertTrue("the mark of the import stays for the rule of the own key", ImportHold.holds(prefs));
        same(OLD, before);
        same(NEW, live);
    }

    @Test
    public void a_wipe_that_fails_deletes_no_row_keeps_the_state_and_ends_the_start() throws IOException
    {
        assertTrue(ImportSwap.swapIn(context, dir, chosen(NEW)));
        failOn = "GroupPeerDB";

        assertFalse(ImportSwap.atStart(context, dir, false));
        assertEquals("no row went", ImportSwap.TABLES.length, rows());
        assertTrue(writes.toString(), writes.size() >= 7);
        assertEquals(Collections.emptyList(), storesGone);
        assertEquals(ImportSwap.SWAPPED, prefs.getString(ImportSwap.PREF, null));

        failOn = null;
        writes.clear();
        assertTrue("the next start does it", ImportSwap.atStart(context, dir, false));
        assertEquals(0, rows());
    }

    @Test
    public void an_identity_refused_wipes_nothing_and_ends_the_start() throws IOException
    {
        assertTrue(ImportSwap.swapIn(context, dir, chosen(NEW)));

        assertFalse(ImportSwap.atStart(context, dir, true));
        assertEquals(ImportSwap.TABLES.length, rows());
        assertEquals(Collections.emptyList(), writes);
        assertEquals(ImportSwap.SWAPPED, prefs.getString(ImportSwap.PREF, null));
    }

    @Test
    public void what_a_process_left_halfway_ends_the_start_and_waits_for_the_next() throws IOException
    {
        for (final String state : new String[]{ImportSwap.READY, ImportSwap.READY_OVER, ImportSwap.BACK})
        {
            prefs.edit().putString(ImportSwap.PREF, state).commit();
            assertFalse(state, ImportSwap.atStart(context, dir, false));
            assertEquals(state, ImportSwap.TABLES.length, rows());
        }
        assertEquals(Collections.emptyList(), writes);
    }

    @Test
    public void a_start_without_an_import_touches_nothing() throws IOException
    {
        assertTrue(ImportSwap.atStart(context, dir, false));
        assertTrue(ImportSwap.atStart(context, dir, true));
        ImportSwap.settle(context, dir);
        ImportSwap.chatsLoaded(context, dir);
        assertFalse(ImportSwap.notLoaded(context, dir));
        assertEquals(ImportSwap.TABLES.length, rows());
        assertEquals(Collections.emptyList(), writes);
        same(OLD, live);
        assertEquals(Collections.emptyList(), storesGone);
    }

    @Test
    public void the_save_of_an_import_that_does_not_open_gives_its_place_back_byte_for_byte() throws IOException
    {
        assertTrue(ImportSwap.swapIn(context, dir, chosen(NEW)));

        assertTrue(ImportSwap.notLoaded(context, dir));
        same(OLD, live);
        assertFalse(before.exists());
        assertNoMarks();
        assertEquals("the tables were never wiped", ImportSwap.TABLES.length, rows());
        assertEquals(Collections.emptyList(), writes);
    }

    @Test
    public void a_save_that_does_not_open_with_no_copy_before_is_left_to_the_rules_before() throws IOException
    {
        write(live, NEW);
        prefs.edit().putString(ImportSwap.PREF, ImportSwap.SWAPPED).commit();
        assertFalse(ImportSwap.notLoaded(context, dir));
        same(NEW, live);
        assertEquals(ImportSwap.SWAPPED, prefs.getString(ImportSwap.PREF, null));
    }

    @Test
    public void the_copy_before_goes_once_the_chats_are_loaded_and_the_tables_were_wiped() throws IOException
    {
        assertTrue(ImportSwap.swapIn(context, dir, chosen(NEW)));
        ImportSwap.chatsLoaded(context, dir);
        assertTrue("the tables wait", before.exists());

        assertTrue(ImportSwap.atStart(context, dir, false));
        ImportSwap.chatsLoaded(context, dir);
        assertFalse(before.exists());
        same(NEW, live);
    }

    @Test
    public void a_copy_before_no_import_holds_is_parked_under_its_own_name_and_never_deleted() throws IOException
    {
        write(before, OLD);
        write(new File(dir, ImportSwap.BEFORE + "." + MOMENT), SECOND);

        ImportSwap.settle(context, dir);
        assertFalse(before.exists());
        same(SECOND, parked(MOMENT));
        same(OLD, parked(MOMENT + 1));
        ImportSwap.settle(context, dir);
        ImportSwap.chatsLoaded(context, dir);
        assertTrue(ImportHold.begin(prefs));
        ImportSwap.chatsLoaded(context, dir);
        same(OLD, parked(MOMENT + 1));
        same(SECOND, parked(MOMENT));
    }

    // ---- Delete profile and Erase everything ----

    @Test
    public void delete_profile_takes_the_copies_the_new_save_and_the_state() throws IOException
    {
        final List<File> files = importFiles();
        DbSecretKeyStorage.wipeUserProfile(context);
        for (final File file : files)
        {
            assertFalse(file.getName(), file.exists());
        }
        assertFalse(prefs.contains(ImportSwap.PREF));
    }

    @Test
    public void erase_everything_takes_them_too() throws IOException
    {
        final List<File> files = importFiles();
        assertTrue(AppLockHelper.beginErase(context));
        AppLockHelper.finishErase(context);
        for (final File file : files)
        {
            assertFalse(file.getName(), file.exists());
        }
        assertFalse(prefs.contains(ImportSwap.PREF));
    }

    // ---- the places that call it ----

    @Test
    public void the_import_wipes_no_table_and_writes_nothing_over_the_live_save_itself()
    {
        final String imported = body(read(JAVA + "HelperGeneric.java"), "static void import_toxsave_file_unsecure(");
        // The code only: the comments may tell what the import did before.
        final String code = imported.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "");
        for (final String gone : new String[]{"orma.deleteFrom", "io_file_copy(", "ImportHold.begin(",
                                              "PREF_IDENTITY_REANCHOR_ONCE", "everythingGone(", "profileImported("})
        {
            assertFalse(gone, code.contains(gone));
        }
        assertInOrder(bare(imported), "finalbooleantox_is_down=!is_tox_started;",
                      "copied=tox_is_down&&ImportSwap.swapIn(context,newFile(MainActivity.app_files_directory),f_src);",
                      "f_src.delete();", "finalbooleanrestart_in_process=copied&&tox_is_down;",
                      "if(restart_in_process){ToxStart.stopped();}");
    }

    @Test
    public void the_start_runs_each_step_in_its_place()
    {
        final String start = bare(body(read(JAVA + "TrifaToxService.java"), "void tox_thread_start_fg()"));
        assertInOrder(start, "if(get_my_toxid()==null){",
                      "finalbooleanimport_back=ImportSwap.notLoaded(TrifaToxService.this,"
                      + "newFile(MainActivity.app_files_directory));",
                      "if(import_back){", "}elseif(current_savedata.exists()&&!MainActivity.has_identity_anchor(",
                      "sayProfileNotOpened(context_s,savedata_parked,import_back);", "System.exit(0);return;}",
                      "if(!ImportSwap.atStart(TrifaToxService.this,newFile(MainActivity.app_files_directory),"
                      + "MainActivity.identity_load_blocked)){",
                      "sayProfileNotOpened(context_s,false);", "System.exit(0);return;}",
                      "booleanold_is_tox_started=is_tox_started;",
                      "ImportLeftovers.atStart(TrifaToxService.this,ImportLeftovers.TOXCORE);",
                      "load_and_add_all_friends();",
                      "if(chats_loaded){ImportSwap.chatsLoaded(TrifaToxService.this,"
                      + "newFile(MainActivity.app_files_directory));ImportHold.chatsLoaded(TrifaToxService.this);}");
        for (final String once : new String[]{"ImportSwap.notLoaded(", "ImportSwap.atStart(",
                                              "ImportSwap.chatsLoaded("})
        {
            assertEquals(once, start.indexOf(once), start.lastIndexOf(once));
        }
        final String heal = bare(body(read(JAVA + "MainActivity.java"), "private static boolean init_tox_with_heal("));
        assertInOrder(heal, "own_nodes_only_to_native(prefs);",
                      "ImportSwap.settle(context,newjava.io.File(app_files_directory));",
                      "booleansd_usable=is_usable_savedata(sd);", "natives.init(");
    }

    /**
     * H1d with W8b: at the start after an import the mark of the opening of the log (ReportLog) comes before the wipe
     * of the tables, so a report reads nothing of the profile before from the wipe on. The wipe runs once, in the start
     * of the core (ImportSwap.atStart), on the database of the profile. That database opens in one place,
     * MainActivity.open_profile_database, which ProfileStore.openOnce calls only once it wrote the mark; the one other
     * call builds a profile from a backup before the swap, with no profile open, and closes it again. The import writes
     * a mark of its own before its save takes the place of the live one (ReportLogTest).
     */
    @Test
    public void the_start_wipes_the_tables_of_an_import_after_the_mark_of_the_opening_of_the_log() throws IOException
    {
        assertInOrder(bare(body(read(JAVA + "ProfileStore.java"), "private static Opened openOnce(")),
                      "ReportLog.opened(context);", "opener.open(path,key);");
        assertTrue(bare(read(JAVA + "ProfileStore.java")).contains(
                "staticOpeneropener=MainActivity::open_profile_database;"));
        final String backup = bare(read(JAVA + "AndroidBackupImport.java"));
        assertInOrder(backup, "if(orma!=null){thrownewIOException(\"aprofileisopen\");}",
                      "MainActivity.open_profile_database(database.getAbsolutePath(),key);", "orma=null;");
        final List<String> opens = new ArrayList<>();
        final List<String> profileOpens = new ArrayList<>();
        final List<String> wipes = new ArrayList<>();
        final String root = new File("src/main/java").isDirectory() ? "src/main/java" : "app/src/main/java";
        try (java.util.stream.Stream<java.nio.file.Path> files = Files.walk(new File(root).toPath()))
        {
            files.filter(p -> p.toString().endsWith(".java")).forEach(p -> {
                final String name = p.getFileName().toString();
                final String code = bare(read(p.toString()));
                for (final String[] one : new String[][]{{"newOrmaDatabase(", "o"}, {"open_profile_database(", "p"},
                                                          {"ImportSwap.atStart(", "w"}})
                {
                    for (int at = code.indexOf(one[0]); at >= 0; at = code.indexOf(one[0], at + 1))
                    {
                        ("o".equals(one[1]) ? opens : "p".equals(one[1]) ? profileOpens : wipes).add(name);
                    }
                }
            });
        }
        Collections.sort(profileOpens);
        assertEquals(Collections.singletonList("MainActivity.java"), opens);
        assertEquals(Arrays.asList("AndroidBackupImport.java", "MainActivity.java"), profileOpens);
        assertTrue(bare(body(read(JAVA + "MainActivity.java"), "static void open_profile_database(")).contains(
                "orma=OrmaDatabase_wrapper(dbs_path,pref__db_secrect_key,PREF__DB_wal_mode);"));
        assertEquals("one wipe of the start", Collections.singletonList("TrifaToxService.java"), wipes);
        assertTrue(bare(body(read(JAVA + "TrifaToxService.java"), "void tox_thread_start_fg()")).contains(
                "ImportSwap.atStart(TrifaToxService.this,"));
    }

    @Test
    public void the_start_takes_every_table_and_everything_beside_them_the_import_took()
    {
        assertEquals(Arrays.asList("FriendList", "ConferenceDB", "GroupDB", "Message", "ConferenceMessage",
                                   "GroupMessage", "GroupPeerDB", "ConferencePeerCacheDB", "FileDB", "Filetransfer",
                                   "RelayListDB"), Arrays.asList(ImportSwap.TABLES));
        final String swap = read(JAVA + "ImportSwap.java");
        assertEquals("{ChatBadgeBook.everythingGone();GroupPhotos.everythingGone();GroupHiddenList.everythingGone();"
                     + "GroupModeration.everythingGone();ChatResumeStore.everythingGone();"
                     + "EditHistoryBook.everythingGone();GroupFileTailBook.everythingGone();"
                     + "ForumTopics.everythingGone();GroupWholeBook.everythingGone();"
                     + "MessagePins.everythingGone(MessagePins.prefs(context));CircleRows.everythingGone(context);"
                     + "GroupPeerSnapshot.changed();OnlineAsks.profileImported();}",
                     bare(body(swap, "static void storesGone(")));
        assertEquals("the stores of the phone", "ImportSwap::storesGone",
                     bare(swap).replaceAll("(?s).*staticvolatileConsumer<Context>stores=", "")
                               .replaceAll("(?s);.*", ""));
        assertInOrder(bare(body(swap, "static boolean atStart(")),
                      "if(!OrmaDatabase.delete_all_rows_in_one_transaction(TABLES)){", "stores.accept(context);",
                      "prefs.edit().remove(PREF).commit()");
    }

    // ---- helpers ----

    /** The live save, the marks and the files as before the import: none of it, the old save in place. */
    private void untouched() throws IOException
    {
        same(OLD, live);
        assertFalse("no new save beside it", staged.exists());
        assertFalse("no copy before", before.exists());
        assertFalse("none parked", new File(dir, ImportSwap.BEFORE + "." + MOMENT).exists());
        assertNoMarks();
        assertEquals(ImportSwap.TABLES.length, rows());
        assertEquals(Collections.emptyList(), writes);
    }

    private void assertNoMarks()
    {
        for (final String key : new String[]{ImportSwap.PREF, ImportHold.PREF, ImportHold.KEY_BEFORE,
                                             ImportHold.SWEPT, MainActivity.PREF_IDENTITY_REANCHOR_ONCE})
        {
            assertFalse(key, prefs.contains(key));
        }
        assertEquals("the anchor stays", OURS, prefs.getString(ANCHOR, null));
    }

    /** The files an import and a start after it left, each there, and the state. */
    private List<File> importFiles() throws IOException
    {
        final List<File> files = Arrays.asList(live, write(before, OLD), write(staged, NEW),
                                               write(new File(dir, ImportSwap.BEFORE + "." + MOMENT), SECOND));
        prefs.edit().putString(ImportSwap.PREF, ImportSwap.SWAPPED).commit();
        for (final File file : files)
        {
            assertTrue(file.getName(), file.isFile());
        }
        return files;
    }

    private File parked(final long at)
    {
        return new File(dir, ImportSwap.BEFORE + "." + at);
    }

    private File chosen(final byte[] content) throws IOException
    {
        return write(new File(own.getRoot(), "chosen.tox"), content);
    }

    /** One row of {@code table}: the values it requires, and its key when the key is text (FriendList, GroupDB). */
    private ContentValues row(final String table)
    {
        final ContentValues values = AppSchemaForTest.required(db, table);
        try (Cursor c = db.rawQuery("PRAGMA table_info(\"" + table + "\")", null))
        {
            while (c.moveToNext())
            {
                if ((c.getInt(c.getColumnIndexOrThrow("pk")) > 0)
                    && c.getString(c.getColumnIndexOrThrow("type")).toUpperCase(Locale.ROOT).contains("TEXT"))
                {
                    values.put(c.getString(c.getColumnIndexOrThrow("name")), "CD".repeat(32));
                }
            }
        }
        return values;
    }

    private int rows()
    {
        int rows = 0;
        for (final String table : ImportSwap.TABLES)
        {
            rows += (int) AppSchemaForTest.number(db, "SELECT count(*) FROM \"" + table + "\"");
        }
        return rows;
    }

    private static void ends(final Runnable work)
    {
        try
        {
            work.run();
            fail("the process went on");
        }
        catch (ProcessEnds expected)
        {
            // as a kill
        }
    }

    private static File write(final File file, final byte[] content) throws IOException
    {
        Files.write(file.toPath(), content);
        return file;
    }

    private static void same(final byte[] expected, final File file) throws IOException
    {
        assertTrue(file.getName() + " is there", file.isFile());
        assertArrayEquals(file.getName(), expected, Files.readAllBytes(file.toPath()));
    }

    private static byte[] bytes(final String text, final int length)
    {
        final byte[] out = new byte[length];
        final byte[] words = text.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < length; i++)
        {
            out[i] = words[i % words.length];
        }
        return out;
    }
}
