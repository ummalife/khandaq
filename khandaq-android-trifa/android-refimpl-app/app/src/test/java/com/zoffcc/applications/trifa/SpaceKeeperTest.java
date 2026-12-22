package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A9; docs/DESIGN-spaces.md 3.1, 5.4, 9.2, 9.7, 13.3, F11): a second space made from the main space:
 * its folder named by its id, key.bin that opens with its SK only, its first settings (notifications off, Block
 * screenshots on) in its own store, then its slots; one made again erases the earlier one; a refused PIN makes
 * nothing; erasing takes its folders, caches and photos; a start of the main space finishes a delete cut short.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SpaceKeeperTest
{
    /** The folders of the app are those of the test (DeleteGuard). */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private Context app;
    private LockSession session;
    private LockSecondSpaceTest.Binding binding;
    private SpacePreferencesTest.MemoryStore store;
    private final LockVaultTestPrimitives primitives = new LockVaultTestPrimitives();
    private File databaseSeen;
    private String secretSeen;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        Spaces.spacesOn = true;
        store = new SpacePreferencesTest.MemoryStore();
        final LockSession.Clock clock = new LockSession.Clock()
        {
            @Override
            public String boot()
            {
                return "boot-1";
            }

            @Override
            public long monotonic()
            {
                return 1000;
            }

            @Override
            public long wall()
            {
                return 1_800_000_000L;
            }
        };
        final LockStateStore state = new LockStateStore(new File(app.getFilesDir(), "lock/state"),
                                                        new File(app.getNoBackupFilesDir(), "lock-state-copy"),
                                                        body -> LockSecondSpaceTest.hmac(new byte[]{7}, body), false);
        binding = new LockSecondSpaceTest.Binding();
        session = new LockSession(AppLockHelper.vaultFile(app), state, primitives, binding, clock,
                                  new LockSession.OldPin()
        {
            @Override
            public boolean has()
            {
                return false;
            }

            @Override
            public boolean verify(final String typed)
            {
                return false;
            }

            @Override
            public void clear()
            {
            }
        }, 1, 64, true, true, SpaceKeeper.folders(app));
        assertNotNull(session.make("582039", LockVault.FORMAT_SIX, session.newRecoveryKeyBytes()));
    }

    @After
    public void tearDown()
    {
        SpaceKeeper.eraseAll(app);
        AppLockHelper.deleteTree(app, new File(app.getFilesDir(), "lock"));
        Spaces.runMain();
        Spaces.spacesOn = Spaces.SPACES;
    }

    private LockVault.Slot create(final String pin)
    {
        return SpaceKeeper.create(app, session, primitives, (database, secret) -> {
            databaseSeen = database;
            secretSeen = secret;
            return store;
        }, pin, session.newRecoveryKeyBytes());
    }

    @Test
    public void a_second_space_is_a_folder_named_by_its_id_with_key_bin_and_its_first_settings()
    {
        final LockVault.Slot made = create("730418");
        assertNotNull(made);
        final List<String> ids = SpaceKeeper.ids(app.getFilesDir());
        assertEquals(1, ids.size());
        final String id = ids.get(0);
        assertEquals(Spaces.idText(made.spaceId), id);
        final File dir = new File(app.getFilesDir(), "spaces/" + id);
        assertTrue(new File(dir, "key.bin").isFile());
        assertEquals(new File(dir, "dbs/settings.db"), databaseSeen);
        // The profile secret: 32 random bytes as 64 hex characters, only in key.bin under the SK.
        assertEquals(64, secretSeen.length());
        assertEquals(secretSeen, SpaceKeeper.secretOf(app.getFilesDir(), primitives, made));
        final LockVault.Slot wrong = new LockVault.Slot(1, LockVault.KIND_SECOND, 2, made.spaceId, new byte[32]);
        assertNull(SpaceKeeper.secretOf(app.getFilesDir(), primitives, wrong));
        // Its first settings: notifications off (F9), Block screenshots on (F17).
        final Map<String, Object> first = store.files.get(app.getPackageName() + "_preferences");
        assertEquals(NotifyLevel.OFF, first.get(NotificationPreference.KEY_LEVEL));
        assertEquals(true, first.get(ScreenshotGuard.PREF_KEY));
        // The biometric copy holds the SK alone: the space is found by the key.bin that opens under it.
        assertArrayEquals(made.spaceId, SpaceKeeper.idOf(app.getFilesDir(), primitives, made.sk));
        assertNull(SpaceKeeper.idOf(app.getFilesDir(), primitives, new byte[32]));
        // Its PIN opens it at the lock.
        final LockVault.Slot opened = session.attempt("730418").opened;
        assertEquals(1, opened.index);
        assertArrayEquals(made.sk, opened.sk);
    }

    @Test
    public void making_one_again_erases_the_earlier_one()
    {
        final LockVault.Slot first = create("730418");
        final String firstId = Spaces.idText(first.spaceId);
        final File photos = SpaceRoots.photosDir(app.getNoBackupFilesDir(), firstId);
        assertTrue(photos.mkdirs());
        final LockVault.Slot second = create("916204");
        assertNotNull(second);
        assertEquals(1, SpaceKeeper.ids(app.getFilesDir()).size());
        assertFalse(new File(app.getFilesDir(), "spaces/" + firstId).exists());
        assertFalse(photos.exists());
        assertNull("the earlier PIN opens nothing", session.attempt("730418").opened);
    }

    @Test
    public void a_refused_pin_makes_nothing()
    {
        assertNull(create("582039"));
        assertNull(create("123456"));
        assertTrue(SpaceKeeper.ids(app.getFilesDir()).isEmpty());
        assertFalse(SpaceKeeper.folders(app).exists());
    }

    @Test
    public void a_key_store_that_refuses_the_slot_leaves_no_folder()
    {
        // The PIN passes the rules, then the key store gives no answer when its slot is sealed: nothing stays.
        binding.deleteKeys();
        assertNull(create("730418"));
        assertTrue(SpaceKeeper.ids(app.getFilesDir()).isEmpty());
    }

    @Test
    public void erasing_takes_its_folders_caches_and_temporary_copies()
    {
        final LockVault.Slot made = create("730418");
        final String id = Spaces.idText(made.spaceId);
        final File cache = new File(app.getCacheDir(), "spaces/" + id);
        final File external = new File(app.getExternalFilesDir(null), "spaces/" + id + "/tmpdir");
        assertTrue(cache.mkdirs());
        assertTrue(external.mkdirs());
        assertTrue(SpaceKeeper.folders(app).exists());
        SpaceKeeper.folders(app).erase();
        assertFalse(SpaceKeeper.folders(app).exists());
        assertFalse(new File(app.getFilesDir(), "spaces").exists());
        assertFalse(cache.exists());
        assertFalse(new File(app.getExternalFilesDir(null), "spaces").exists());
    }

    @Test
    public void a_start_of_the_main_space_finishes_a_delete_cut_short_and_empties_the_temporary_copies()
    {
        final LockVault.Slot made = create("730418");
        final String id = Spaces.idText(made.spaceId);
        final File cache = new File(app.getCacheDir(), "spaces/" + id);
        assertTrue(cache.mkdirs());
        SpaceKeeper.atStart(app);
        assertFalse(Spaces.secondLive());
        assertFalse("its temporary copies go", cache.exists());
        assertTrue("the space itself stays", SpaceKeeper.folders(app).exists());
        assertTrue(new File(app.getFilesDir(), "spaces/" + SpaceKeeper.ERASE_MARKER).mkdirs());
        SpaceKeeper.atStart(app);
        assertFalse("a delete cut short is finished", new File(app.getFilesDir(), "spaces").exists());
    }

    @Test
    public void with_the_switch_off_a_start_touches_nothing()
    {
        final LockVault.Slot made = create("730418");
        final File cache = new File(app.getCacheDir(), "spaces/" + Spaces.idText(made.spaceId));
        assertTrue(cache.mkdirs());
        Spaces.spacesOn = false;
        SpaceKeeper.atStart(app);
        assertTrue(cache.exists());
    }
}
