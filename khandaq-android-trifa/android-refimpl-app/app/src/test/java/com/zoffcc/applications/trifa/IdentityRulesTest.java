package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowActivity;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/DESIGN-start-without-screen.md, sections 8 and 11, commit 5): the rules that guard the identity, as the
 * start of Tox runs them (MainActivity.init_tox_with_heal and the identity check after the core came up), held as they
 * were before commit 5 made the start static and as they are after it. The worst a fault of that move could do is a new
 * ID for a person, and every contact goes with the old one. So these say what a start does when only the anchor is
 * left, when only the save is there, when the save is of another identity, when it is under an older key, when no key
 * opens it, when a copy was set aside, and when an import asked for another identity.
 *
 * <p>The core is a stand-in for the native library ({@link FakeCore}): a save opens with the passphrase it was written
 * under and gives its key; no save, or an empty one, gives a new key pair, as toxcore makes one; a save the passphrase
 * does not open gives no Tox. The start is called as it stands, through reflection: an instance method of the main
 * screen before commit 5 and a static one after it, with the screen as its context and as the instance of the two
 * native methods, as the screen's own callers pass them. So the very same tests run on both sides of the move.
 *
 * <p>Commit 8 (section 6): a start by itself, with no screen (ToxStart), runs the same rules with one difference: what
 * only a person's start may do it leaves to that start. It makes no key pair, brings no copy set aside back, counts no
 * start without the profile and moves no anchor for an import; it stops, and the person is asked (StartGate). Each case
 * above is held for it too, as {@link #byItself()}.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class,
        instrumentedPackages = "com.zoffcc.applications.trifa.MainActivity", shadows = IdentityRulesTest.FakeCore.class)
public class IdentityRulesTest
{
    private static final String KEY_NOW = "the database key of now";
    private static final String KEY_BEFORE = "the database key of before";
    private static final String OURS = "A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1";
    private static final String THEIRS = "B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2";
    private static final String ANCHOR = "kq_own_tox_pubkey";
    private static final String BLOCKS = "kq_identity_block_count";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private MainActivity screen;
    private SharedPreferences prefs;
    private File save;
    private String filesBefore;
    private String keyBefore;
    private String userHashBefore;

    @Before
    public void setUp()
    {
        filesBefore = MainActivity.app_files_directory;
        keyBefore = MainActivity.PREF__DB_secrect_key;
        userHashBefore = TRIFAGlobals.PREF__DB_secrect_key__user_hash;
        MainActivity.app_files_directory = folder.getRoot().getAbsolutePath();
        MainActivity.PREF__DB_secrect_key = KEY_NOW;
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = "";
        MainActivity.identity_load_blocked = false;
        MainActivity.savedata_not_opened = false;
        FakeCore.reset();
        screen = Robolectric.buildActivity(MainActivity.class).get();
        prefs = PreferenceManager.getDefaultSharedPreferences(screen);
        prefs.edit().clear().commit();
        save = new File(folder.getRoot(), "savedata.tox");
    }

    @After
    public void tearDown()
    {
        MainActivity.app_files_directory = filesBefore;
        MainActivity.PREF__DB_secrect_key = keyBefore;
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = userHashBefore;
        MainActivity.identity_load_blocked = false;
        MainActivity.savedata_not_opened = false;
        FakeCore.reset();
    }

    @Test
    public void only_the_anchor_left_the_core_is_not_asked_for_a_key_pair() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();

        assertFalse(start());
        assertEquals("no Tox at all, so no new key pair", 0, FakeCore.tries.size());
        assertTrue("the session may write nothing", MainActivity.identity_load_blocked);
        assertEquals("one start without the profile counted", 1, prefs.getInt(BLOCKS, 0));
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertFalse(save.exists());
    }

    @Test
    public void a_save_cut_short_is_no_profile_and_stays_as_it_is() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        Files.write(save.toPath(), new byte[31]);

        assertFalse(start());
        assertEquals(0, FakeCore.tries.size());
        assertTrue(MainActivity.identity_load_blocked);
        assertEquals(31, save.length());
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): no start makes a new identity by itself, however many in a
     * row find no profile. The tenth forgot the anchor and let the core make a key pair, which the eleventh kept: every
     * contact went with the old ID, and nobody was asked. Now the anchor stays, and from the tenth on the next start
     * stops on the sign-in page of a profile that does not open (CheckPasswordActivity), which asks the person: try
     * again, or set the profile aside and create a new one.
     */
    @Test
    public void no_start_without_a_profile_makes_a_key_pair_and_the_tenth_asks_the_person() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        for (int i = 1; i <= 12; i++)
        {
            assertFalse("start " + i, start());
            assertEquals(i, prefs.getInt(BLOCKS, 0));
            assertEquals("start " + i + ": no key pair", 0, FakeCore.tries.size());
            assertEquals(OURS, prefs.getString(ANCHOR, ""));
            assertTrue("the session may write nothing", MainActivity.identity_load_blocked);
            assertEquals("start " + i + ": the person is asked from the tenth on", i >= 10,
                         prefs.getBoolean(CheckPasswordActivity.PREF_PROFILE_NOT_OPENED, false));
        }
        assertFalse(save.exists());
    }

    @Test
    public void only_the_save_it_opens_under_the_key_of_now_and_becomes_the_anchor() throws Exception
    {
        write(save, KEY_NOW, OURS);

        assertTrue(start());
        assertEquals(Arrays.asList(pass(KEY_NOW)), FakeCore.tries);
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertEquals(0, prefs.getInt(BLOCKS, -1));
        assertFalse(MainActivity.identity_load_blocked);
        assertEquals("nothing written again", 0, FakeCore.resaves.size());
        assertEquals("the packets of Khandaq are taken from the first", 184, (int) FakeCore.packets.get(0));
    }

    @Test
    public void the_anchor_in_small_letters_is_the_same_identity() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS.toLowerCase(Locale.ROOT)).commit();
        write(save, KEY_NOW, OURS);

        assertTrue(start());
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
    }

    @Test
    public void a_save_of_another_identity_than_the_anchor_is_refused() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        write(save, KEY_NOW, THEIRS);
        final byte[] before = Files.readAllBytes(save.toPath());

        assertFalse(start());
        assertTrue("the session may write nothing over the profile", MainActivity.identity_load_blocked);
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertTrue("no packets: the session does not run", FakeCore.packets.isEmpty());
        assertArrayEquals(before, Files.readAllBytes(save.toPath()));
    }

    @Test
    public void a_save_under_the_key_of_before_opens_and_is_written_again_under_the_key_of_now() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = KEY_BEFORE;
        write(save, KEY_BEFORE, OURS);

        assertTrue(start());
        assertEquals(Arrays.asList(pass(KEY_NOW), pass(KEY_BEFORE)), FakeCore.tries);
        assertEquals(Arrays.asList(pass(KEY_NOW)), FakeCore.resaves);
        assertEquals(pass(KEY_NOW), read(save)[0]);
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertFalse(MainActivity.identity_load_blocked);
        assertEquals(184, (int) FakeCore.packets.get(0));
    }

    @Test
    public void the_key_of_before_opening_another_identity_writes_nothing_again() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = KEY_BEFORE;
        write(save, KEY_BEFORE, THEIRS);

        assertFalse(start());
        assertTrue(FakeCore.resaves.isEmpty());
        assertEquals(pass(KEY_BEFORE), read(save)[0]);
        assertTrue(MainActivity.identity_load_blocked);
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
    }

    @Test
    public void a_save_no_key_opens_is_kept_and_sends_the_next_start_to_the_sign_in() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        write(save, "a key this phone never had", OURS);
        final byte[] before = Files.readAllBytes(save.toPath());

        assertFalse(start());
        assertTrue(MainActivity.savedata_not_opened);
        assertEquals("no key pair made", 0, FakeCore.minted);
        assertArrayEquals(before, Files.readAllBytes(save.toPath()));
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
    }

    @Test
    public void the_newest_copy_set_aside_comes_back_and_stays_set_aside() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        final File older = new File(folder.getRoot(), "savedata.tox.broken");
        write(older, KEY_NOW, THEIRS);
        assertTrue(older.setLastModified(1_000_000_000_000L));
        final File newer = new File(folder.getRoot(), "savedata.tox.broken.1700000000000");
        write(newer, KEY_NOW, OURS);
        assertTrue(newer.setLastModified(1_700_000_000_000L));

        assertTrue(start());
        assertEquals(OURS, read(save)[1]);
        assertTrue("copied, not moved", older.exists() && newer.exists());
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertEquals(0, FakeCore.minted);
    }

    @Test
    public void an_import_moves_the_anchor_at_the_next_start_and_only_then() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).putBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, true).commit();
        write(save, KEY_NOW, THEIRS);

        assertTrue(start());
        assertEquals(THEIRS, prefs.getString(ANCHOR, ""));
        assertFalse(prefs.contains(MainActivity.PREF_IDENTITY_REANCHOR_ONCE));

        write(save, KEY_NOW, OURS);
        assertFalse("a second identity after it is refused", start());
        assertEquals(THEIRS, prefs.getString(ANCHOR, ""));
        assertTrue(MainActivity.identity_load_blocked);
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, W8b): the copy of the save an import kept, parked under a name of its own
     * (ImportSwap.park), is never brought back by a start, as a copy set aside after a save that did not open is: it is
     * a copy of the same profile, and only the person opens it.
     */
    @Test
    public void a_copy_an_import_parked_is_never_brought_back_by_a_start() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        final File parked = new File(folder.getRoot(), ImportSwap.BEFORE + ".1700000000000");
        write(parked, KEY_NOW, OURS);

        assertFalse(start());
        assertEquals("no Tox at all", 0, FakeCore.tries.size());
        assertFalse("nothing brought back", save.exists());
        assertEquals(OURS, read(parked)[1]);
        assertTrue(MainActivity.identity_load_blocked);
    }

    /** W8b: a start that ended while the save before an import went back puts it back before the core reads a save. */
    @Test
    public void a_start_puts_the_save_before_an_import_back_before_the_core_reads_it() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).putBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, true)
             .putString(ImportSwap.PREF, ImportSwap.BACK).commit();
        write(save, KEY_NOW, THEIRS);
        final File before = new File(folder.getRoot(), ImportSwap.BEFORE);
        write(before, KEY_NOW, OURS);

        assertTrue(start());
        assertEquals(OURS, read(save)[1]);
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertFalse(before.exists());
        assertFalse(prefs.contains(ImportSwap.PREF));
        assertFalse(prefs.contains(MainActivity.PREF_IDENTITY_REANCHOR_ONCE));
    }

    /** W8b: and it takes back an import that a process left before its rename, before the core reads a save. */
    @Test
    public void a_start_takes_back_an_import_the_process_left_before_its_rename() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).putBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, true)
             .putString(ImportSwap.PREF, ImportSwap.READY).putBoolean(ImportHold.PREF, true)
             .putString(ImportHold.KEY_BEFORE, OURS).commit();
        write(save, KEY_NOW, OURS);
        final File staged = new File(folder.getRoot(), ImportSwap.STAGED);
        write(staged, KEY_NOW, THEIRS);
        final File before = new File(folder.getRoot(), ImportSwap.BEFORE);
        Files.copy(save.toPath(), before.toPath());

        assertTrue(start());
        assertEquals(OURS, read(save)[1]);
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertFalse(staged.exists());
        assertFalse(before.exists());
        for (final String key : new String[]{ImportSwap.PREF, ImportHold.PREF, ImportHold.KEY_BEFORE,
                                             MainActivity.PREF_IDENTITY_REANCHOR_ONCE})
        {
            assertFalse(key, prefs.contains(key));
        }
    }

    // ---- the start by itself (commit 8) ----

    @Test
    public void by_itself_only_the_anchor_left_is_left_to_the_person_and_not_counted() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();

        assertFalse(byItself());
        assertEquals("no Tox at all, so no new key pair", 0, FakeCore.tries.size());
        assertTrue("the session may write nothing", MainActivity.identity_load_blocked);
        assertEquals("a start without the profile counted", 0, prefs.getInt(BLOCKS, 0));
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertFalse(save.exists());
        assertNull("the core holds nothing", MainActivity.get_my_toxid());
    }

    @Test
    public void by_itself_a_save_cut_short_stays_as_it_is_and_is_not_counted() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        Files.write(save.toPath(), new byte[31]);

        assertFalse(byItself());
        assertEquals(0, FakeCore.tries.size());
        assertTrue(MainActivity.identity_load_blocked);
        assertEquals(31, save.length());
        assertEquals(0, prefs.getInt(BLOCKS, 0));
    }

    /** However many starts by itself come, only the person's own count toward the tenth that takes the anchor away. */
    @Test
    public void by_itself_no_start_counts_toward_the_tenth() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        for (int i = 1; i <= 12; i++)
        {
            assertFalse("start by itself " + i, byItself());
        }
        assertEquals(0, prefs.getInt(BLOCKS, 0));
        for (int i = 1; i <= 9; i++)
        {
            assertFalse("start " + i, start());
            assertFalse("start by itself after " + i, byItself());
            assertEquals(i, prefs.getInt(BLOCKS, 0));
        }
        assertEquals(0, FakeCore.tries.size());
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
    }

    @Test
    public void by_itself_the_save_it_opens_under_the_key_of_now_becomes_the_anchor() throws Exception
    {
        write(save, KEY_NOW, OURS);

        assertTrue(byItself());
        assertEquals(Arrays.asList(pass(KEY_NOW)), FakeCore.tries);
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertFalse(MainActivity.identity_load_blocked);
        assertEquals(0, FakeCore.resaves.size());
        assertEquals(184, (int) FakeCore.packets.get(0));
    }

    @Test
    public void by_itself_the_anchor_in_small_letters_is_the_same_identity() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS.toLowerCase(Locale.ROOT)).commit();
        write(save, KEY_NOW, OURS);

        assertTrue(byItself());
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
    }

    /** The core holds the identity it refused: the person's start goes on with it (ToxStart, End.REFUSED). */
    @Test
    public void by_itself_a_save_of_another_identity_is_refused_and_the_core_keeps_it() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        write(save, KEY_NOW, THEIRS);
        final byte[] before = Files.readAllBytes(save.toPath());

        assertFalse(byItself());
        assertTrue(MainActivity.identity_load_blocked);
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertTrue(FakeCore.packets.isEmpty());
        assertArrayEquals(before, Files.readAllBytes(save.toPath()));
        assertNotNull("the core holds the refused one", MainActivity.get_my_toxid());
        assertEquals(0, prefs.getInt(BLOCKS, 0));
    }

    @Test
    public void by_itself_a_save_under_the_key_of_before_is_written_again_under_the_key_of_now() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = KEY_BEFORE;
        write(save, KEY_BEFORE, OURS);

        assertTrue(byItself());
        assertEquals(Arrays.asList(pass(KEY_NOW), pass(KEY_BEFORE)), FakeCore.tries);
        assertEquals(Arrays.asList(pass(KEY_NOW)), FakeCore.resaves);
        assertEquals(pass(KEY_NOW), read(save)[0]);
        assertFalse(MainActivity.identity_load_blocked);
    }

    @Test
    public void by_itself_the_key_of_before_opening_another_identity_writes_nothing_again() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = KEY_BEFORE;
        write(save, KEY_BEFORE, THEIRS);

        assertFalse(byItself());
        assertTrue(FakeCore.resaves.isEmpty());
        assertEquals(pass(KEY_BEFORE), read(save)[0]);
        assertTrue(MainActivity.identity_load_blocked);
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
    }

    @Test
    public void by_itself_a_save_no_key_opens_is_kept_and_no_key_pair_is_made() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        write(save, "a key this phone never had", OURS);
        final byte[] before = Files.readAllBytes(save.toPath());

        assertFalse(byItself());
        assertEquals(0, FakeCore.minted);
        assertArrayEquals(before, Files.readAllBytes(save.toPath()));
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertNull(MainActivity.get_my_toxid());
    }

    /** A copy set aside is the person's to bring back: their start does, as before, and none by itself. */
    @Test
    public void by_itself_no_copy_set_aside_comes_back() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        final File newer = new File(folder.getRoot(), "savedata.tox.broken.1700000000000");
        write(newer, KEY_NOW, OURS);
        final byte[] kept = Files.readAllBytes(newer.toPath());

        assertFalse(byItself());
        assertFalse("brought back", save.exists());
        assertArrayEquals(kept, Files.readAllBytes(newer.toPath()));
        assertEquals(0, FakeCore.tries.size());
        assertEquals(0, FakeCore.minted);
        assertEquals(0, prefs.getInt(BLOCKS, 0));

        assertTrue("the person's start", start());
        assertEquals(OURS, read(save)[1]);
    }

    /** The import's start is the person's: one by itself moves no anchor and leaves the mark for it. */
    @Test
    public void by_itself_an_import_moves_no_anchor() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).putBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, true).commit();
        write(save, KEY_NOW, THEIRS);

        assertFalse(byItself());
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertTrue(prefs.getBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, false));
        assertTrue(MainActivity.identity_load_blocked);

        MainActivity.identity_load_blocked = false;
        assertTrue("the person's start", start());
        assertEquals(THEIRS, prefs.getString(ANCHOR, ""));
        assertFalse(prefs.contains(MainActivity.PREF_IDENTITY_REANCHOR_ONCE));
    }

    private boolean start() throws Exception
    {
        return start(true);
    }

    /** A start by itself (commit 8); before it there was none, and the start always ran as a person's. */
    private boolean byItself() throws Exception
    {
        return start(false);
    }

    /**
     * One start as it stands: init_tox_with_heal with the switches of a start with UDP and the local network, given the
     * screen wherever it takes a context or the instance of the native methods, on the screen when it is a method of
     * one; {@code byPerson} where it takes whether the start is a person's.
     */
    private boolean start(final boolean byPerson) throws Exception
    {
        Method heal = null;
        for (final Method m : MainActivity.class.getDeclaredMethods())
        {
            if (m.getName().equals("init_tox_with_heal"))
            {
                assertNull("one init_tox_with_heal", heal);
                heal = m;
            }
        }
        assertNotNull(heal);
        heal.setAccessible(true);
        final Object[] switches = {1, 1, 0, "127.0.0.1", 9050L, 1, 0, 600, 47, 32000, 48000, 1};
        final Class<?>[] types = heal.getParameterTypes();
        final Object[] args = new Object[types.length];
        int next = 0;
        boolean told = false;
        for (int i = 0; i < types.length; i++)
        {
            if (types[i] == boolean.class)
            {
                args[i] = byPerson;
                told = true;
            }
            else
            {
                args[i] = types[i].isInstance(screen) ? screen : switches[next++];
            }
        }
        assertEquals("the switches as before", switches.length, next);
        assertTrue("the start cannot be told it is one by itself", byPerson || told);
        return (Boolean) heal.invoke(Modifier.isStatic(heal.getModifiers()) ? null : screen, args);
    }

    private static String pass(final String key)
    {
        return MainActivity.savedata_passphrase_for(key);
    }

    /** A save of the stand-in: the passphrase it opens with and the key it gives. */
    static void write(final File file, final String key, final String publicKey) throws IOException
    {
        Files.write(file.toPath(), (FakeCore.MAGIC + "\n" + pass(key) + "\n" + publicKey + "\n").getBytes(
                StandardCharsets.UTF_8));
    }

    /** The passphrase and the key of a save of the stand-in; none for no file or an empty one; empty for another. */
    static String[] read(final File file) throws IOException
    {
        if (!file.isFile() || (file.length() == 0))
        {
            return null;
        }
        final String[] lines = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).split("\n");
        if ((lines.length < 3) || !lines[0].equals(FakeCore.MAGIC))
        {
            return new String[]{"", ""};
        }
        return new String[]{lines[1], lines[2]};
    }

    /** The native methods the start calls, on the main screen's class; a shadow of an activity as the screen is one. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class FakeCore extends ShadowActivity
    {
        static final String MAGIC = "a save of the stand-in core";
        /** The passphrase of each init, in order. */
        static final List<String> tries = new ArrayList<>();
        /** The passphrase of each time the save was written again. */
        static final List<String> resaves = new ArrayList<>();
        static final List<Integer> packets = new ArrayList<>();
        /** The key the last init brought up, none when it brought up no Tox. */
        static String loaded;
        static int minted;

        static void reset()
        {
            tries.clear();
            resaves.clear();
            packets.clear();
            loaded = null;
            minted = 0;
        }

        @Implementation
        protected void init(String data_dir, int udp_enabled, int local_discovery_enabled, int orbot_enabled,
                            String orbot_host, long orbot_port, String tox_encrypt_passphrase_hash, int enable_ipv6,
                            int force_udp_only_mode, int ngc_video_bitrate, int max_quantizer, int ngc_audio_bitrate,
                            int ngc_audio_sampling_rate, int ngc_audio_channel_count)
        {
            tries.add(tox_encrypt_passphrase_hash);
            final String[] inside;
            try
            {
                inside = read(new File(data_dir, "savedata.tox"));
            }
            catch (IOException e)
            {
                throw new IllegalStateException(e);
            }
            if (inside == null)
            {
                minted++;
                loaded = String.format(Locale.ROOT, "%064X", minted);
                return;
            }
            loaded = inside[0].equals(tox_encrypt_passphrase_hash) ? inside[1] : null;
        }

        @Implementation
        protected static String get_my_toxid()
        {
            return (loaded == null) ? null : (loaded + "0102030405AB");
        }

        @Implementation
        protected static void update_savedata_file(String tox_encrypt_passphrase_hash)
        {
            resaves.add(tox_encrypt_passphrase_hash);
            try
            {
                Files.write(new File(MainActivity.app_files_directory, "savedata.tox").toPath(),
                            (MAGIC + "\n" + tox_encrypt_passphrase_hash + "\n" + loaded + "\n").getBytes(
                                    StandardCharsets.UTF_8));
            }
            catch (IOException e)
            {
                throw new IllegalStateException(e);
            }
        }

        @Implementation
        protected int tox_callback_friend_lossless_packet_per_pktid(int pktid)
        {
            packets.add(pktid);
            return 0;
        }
    }
}
