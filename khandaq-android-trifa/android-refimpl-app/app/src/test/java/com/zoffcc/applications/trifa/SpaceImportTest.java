package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18; docs/DESIGN-spaces.md 3.1, 13.3, PRF-01): a second space made from a profile file. A file of the
 * main space's account is refused; the save goes into the new space sealed under its SK (never as a plain file there),
 * the staged copy goes, and at the space's first opening the save becomes its savedata.tox.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SpaceImportTest
{
    /** The folders of the app are those of the test (DeleteGuard). */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private static final String MAIN_ID = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855";

    private Context app;
    private LockSession session;
    private final LockVaultTestPrimitives primitives = new LockVaultTestPrimitives();

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        Spaces.spacesOn = true;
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
        session = new LockSession(AppLockHelper.vaultFile(app), state, primitives, new LockSecondSpaceTest.Binding(),
                                  clock, new LockSession.OldPin()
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
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit();
        Spaces.runMain();
        Spaces.spacesOn = Spaces.SPACES;
    }

    @Test
    public void the_main_space_s_own_profile_is_refused()
    {
        PreferenceManager.getDefaultSharedPreferences(app).edit().putString("kq_own_tox_pubkey", MAIN_ID).commit();
        assertTrue(SpaceKeeper.sameAsMain(app, MAIN_ID.toLowerCase(java.util.Locale.ROOT) + "0102030405A6"));
        assertFalse(SpaceKeeper.sameAsMain(app, "F" + MAIN_ID.substring(1) + "0102030405A6"));
        assertFalse(SpaceKeeper.sameAsMain(app, null));
    }

    @Test
    public void the_save_goes_in_sealed_and_opens_at_the_first_start()
    {
        final byte[] save = "a plain Tox save with its secret key".getBytes(StandardCharsets.US_ASCII);
        final File staging = SpaceKeeper.importStaging(app);
        try
        {
            Files.write(staging.toPath(), save);
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
        final LockVault.Slot made = SpaceKeeper.create(app, session, primitives,
                                                       (database, secret) -> new SpacePreferencesTest.MemoryStore(),
                                                       "730418", session.newRecoveryKeyBytes(), staging);
        assertNotNull(made);
        assertFalse("the staged copy goes", staging.exists());
        final File dir = SpaceRoots.spaceDir(app.getFilesDir(), Spaces.idText(made.spaceId));
        final File sealed = new File(dir, SpaceKeeper.IMPORT_FILE);
        assertTrue(sealed.isFile());
        assertFalse("no plain save in the space", new File(dir, "savedata.tox").exists());
        assertFalse("the save is not readable in import.bin", contains(readBytes(sealed), save));
        // Another key opens nothing, and it stays for the right one.
        final LockVault.Slot wrong = new LockVault.Slot(1, LockVault.KIND_SECOND, 2, made.spaceId, new byte[32]);
        assertFalse(SpaceKeeper.openImport(app.getFilesDir(), primitives, wrong));
        assertTrue(sealed.isFile());
        assertTrue(SpaceKeeper.openImport(app.getFilesDir(), primitives, made));
        assertArrayEquals(save, readBytes(new File(dir, "savedata.tox")));
        assertFalse(sealed.exists());
    }

    @Test
    public void a_refused_pin_leaves_no_space_and_no_staged_file()
    {
        final File staging = SpaceKeeper.importStaging(app);
        try
        {
            Files.write(staging.toPath(), new byte[100]);
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
        assertNull(SpaceKeeper.create(app, session, primitives, (database, secret) -> new SpacePreferencesTest.MemoryStore(),
                                      "582039", session.newRecoveryKeyBytes(), staging));
        assertFalse(staging.exists());
        assertTrue(SpaceKeeper.ids(app.getFilesDir()).isEmpty());
    }

    @Test
    public void the_settings_read_the_file_off_the_main_thread_and_refuse_the_main_account()
    {
        final String settings = bare(read("src/main/java/com/zoffcc/applications/trifa/AirLockSettingsActivity.java"));
        assertTrue(settings.contains("elseif(SpaceKeeper.sameAsMain(app,summary.toxId)){refusal=R.string.air_space_import_same;}"));
        assertTrue(settings.contains("==ToxProfileImportHelper.TOXSAVE_ENCRYPTED){refusal=R.string.air_import_encrypted;}"));
        final String keeper = bare(read("src/main/java/com/zoffcc/applications/trifa/SpaceKeeper.java"));
        assertTrue(keeper.contains("if(secret!=null&&!openImport(app.getFilesDir(),LockVault.NATIVE,slot))"));
    }

    private static byte[] readBytes(final File f)
    {
        try
        {
            return Files.readAllBytes(f.toPath());
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
    }

    private static boolean contains(final byte[] haystack, final byte[] needle)
    {
        for (int i = 0; i + needle.length <= haystack.length; i++)
        {
            if (Arrays.equals(Arrays.copyOfRange(haystack, i, i + needle.length), needle))
            {
                return true;
            }
        }
        return false;
    }
}
