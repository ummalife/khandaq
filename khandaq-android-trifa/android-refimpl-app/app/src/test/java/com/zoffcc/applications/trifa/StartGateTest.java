package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.trifa.StartGate.Facts;
import com.zoffcc.applications.trifa.StartGate.Row;

import org.khandaq.messenger.BuildConfig;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.file.Files;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SYS-03; docs/DESIGN-start-without-screen.md 2): whether Khandaq starts by itself after an update, after a
 * restart of the phone and under the PIN of the first screen, asks the person to open it, or does neither: each row of
 * the gate, alone and before every row under it, and the facts as they are read.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class StartGateTest
{
    private static final long NOW = 1_800_000_000_000L;
    private static final long DAY = TimeUnit.DAYS.toMillis(1L);
    private static final String KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";

    /** What makes each row hold, in the order of the rows; the last holds without. */
    private final Map<Row, Consumer<Facts>> holds = new EnumMap<>(Row.class);
    private Context app;
    private SharedPreferences prefs;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        holds.put(Row.RUNNING, facts -> facts.running = true);
        holds.put(Row.SECOND_SPACE, facts -> facts.secondSpace = true);
        holds.put(Row.ERASING, facts -> facts.erasing = true);
        holds.put(Row.NO_PROFILE, facts -> facts.profile = false);
        holds.put(Row.NOT_OPENED, facts -> facts.notOpened = true);
        holds.put(Row.LOGGED_OUT, facts -> facts.loggedIn = false);
        holds.put(Row.SWITCH_OFF, facts -> facts.switchOn = false);
        holds.put(Row.UNUSED, facts -> facts.toxRanMs = NOW - 31 * DAY);
        holds.put(Row.PROXY, facts -> facts.proxyFault = true);
        holds.put(Row.LEVEL_TWO, facts -> facts.levelTwo = true);
        holds.put(Row.WAITS, facts -> facts.waits = true);
        holds.put(Row.IDENTITY, facts -> facts.identityRefused = true);
        holds.put(Row.FAILED, facts -> facts.aloneFails = StartGate.ALONE_FAILS);
        holds.put(Row.START, facts -> {
        });
    }

    /** A profile in use that is offline after a restart of the phone. */
    private static Facts offline()
    {
        final Facts facts = new Facts();
        facts.why = ToxStart.Why.RESTART;
        facts.profile = true;
        facts.loggedIn = true;
        facts.toxRanMs = NOW - DAY;
        facts.nowMs = NOW;
        return facts;
    }

    @Test
    public void each_row_answers_alone_and_before_every_row_under_it()
    {
        assertEquals(EnumSet.allOf(Row.class), holds.keySet());
        for (final Row row : Row.values())
        {
            final Facts alone = offline();
            holds.get(row).accept(alone);
            assertEquals(row, StartGate.row(alone));
            for (final Row under : EnumSet.range(row, Row.START))
            {
                final Facts both = offline();
                holds.get(row).accept(both);
                holds.get(under).accept(both);
                assertEquals(row + " before " + under, row, StartGate.row(both));
            }
        }
    }

    @Test
    public void the_person_is_asked_where_khandaq_would_start_and_cannot_by_itself()
    {
        final Set<Row> asks = EnumSet.noneOf(Row.class);
        for (final Row row : Row.values())
        {
            if (row.asks)
            {
                asks.add(row);
            }
        }
        // START asks only when the system refused the service or the start brought no Tox (BootReceiver, ToxStart).
        assertEquals(EnumSet.of(Row.NOT_OPENED, Row.LEVEL_TWO, Row.WAITS, Row.IDENTITY, Row.FAILED, Row.START), asks);
    }

    @Test
    public void thirty_days_without_tox_are_not_in_use_and_nothing_noted_is()
    {
        final Facts facts = offline();
        facts.toxRanMs = NOW - 30 * DAY;
        assertEquals(Row.START, StartGate.row(facts));
        facts.toxRanMs = NOW - 30 * DAY - 1L;
        assertEquals(Row.UNUSED, StartGate.row(facts));
        // The first update to this version: the one before noted nothing.
        facts.toxRanMs = 0L;
        assertEquals(Row.START, StartGate.row(facts));
        // The clock was set back.
        facts.toxRanMs = NOW + 400 * DAY;
        assertEquals(Row.START, StartGate.row(facts));
    }

    /**
     * Row 6: with Start after a restart off, a restart starts nothing, and an update only what ran since the phone
     * started; with the count of the starts of the phone unknown, an update starts nothing either.
     */
    @Test
    public void the_switch_off_keeps_khandaq_offline_after_a_restart_and_as_it_was_after_an_update()
    {
        final Facts facts = offline();
        facts.switchOn = false;
        facts.bootCount = 7;
        facts.toxRanBoot = 7;
        assertEquals(Row.SWITCH_OFF, StartGate.row(facts));
        facts.why = ToxStart.Why.UPDATE;
        assertEquals("Tox ran since the phone started", Row.START, StartGate.row(facts));
        facts.toxRanBoot = 6;
        assertEquals("Tox did not run since the phone started", Row.SWITCH_OFF, StartGate.row(facts));
        facts.bootCount = -1;
        facts.toxRanBoot = -1;
        assertEquals("the count of the starts is not known", Row.SWITCH_OFF, StartGate.row(facts));
        facts.why = null;
        assertEquals("as after an update", Row.SWITCH_OFF, StartGate.row(facts));
        facts.switchOn = true;
        assertEquals(Row.START, StartGate.row(facts));
    }

    /**
     * Item 3: under the PIN of the first screen the person opened the app: the switch and the days not used are theirs to
     * decide, and their own screen is no running Khandaq; every other row holds as after a restart.
     */
    @Test
    public void under_the_lock_the_switch_and_the_days_not_used_do_not_hold()
    {
        for (final Row row : Row.values())
        {
            final Facts facts = offline();
            facts.why = ToxStart.Why.UNDER_LOCK;
            holds.get(row).accept(facts);
            final Row expected = row == Row.SWITCH_OFF || row == Row.UNUSED ? Row.START : row;
            assertEquals(row.toString(), expected, StartGate.row(facts));
        }
    }

    @Test
    public void two_starts_by_itself_of_one_version_that_brought_no_tox_ask_the_person()
    {
        final Facts facts = offline();
        facts.aloneFails = StartGate.ALONE_FAILS - 1;
        assertEquals(Row.START, StartGate.row(facts));
        facts.aloneFails = StartGate.ALONE_FAILS;
        assertEquals(Row.FAILED, StartGate.row(facts));
        facts.usableSave = false;
        assertEquals("a save with no profile", Row.IDENTITY, StartGate.row(facts));
    }

    @Test
    public void the_facts_are_read_from_the_disk() throws Exception
    {
        assertEquals("nothing here yet", Row.NO_PROFILE, now());
        final File database = new File(app.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME);
        Files.write(database.toPath(), new byte[1024]);
        assertEquals("Tox never loaded the profile", Row.NO_PROFILE, now());
        prefs.edit().putString("kq_own_tox_pubkey", KEY).commit();
        assertEquals("the anchor and no save", Row.IDENTITY, now());
        final File save = new File(app.getFilesDir(), "savedata.tox");
        Files.write(save.toPath(), new byte[31]);
        assertEquals("a save cut short", Row.IDENTITY, now());
        Files.write(save.toPath(), new byte[32]);
        assertEquals(Row.START, now());

        StartGate.countAlone(app, ToxStart.Why.RESTART);
        assertEquals(Row.START, now());
        StartGate.countAlone(app, ToxStart.Why.UPDATE);
        assertEquals(Row.FAILED, now());
        prefs.edit().putInt(StartGate.PREF_ALONE_VERSION, BuildConfig.VERSION_CODE - 1).commit();
        assertEquals("the failures of the version before", Row.START, now());
        prefs.edit().putInt("kq_identity_block_count", 1).commit();
        assertEquals("a start without the profile counted", Row.IDENTITY, now());
        prefs.edit().putBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, true).commit();
        assertEquals("an import waits", Row.WAITS, now());
        prefs.edit().remove(MainActivity.PREF_IDENTITY_REANCHOR_ONCE).commit();
        final File restore = new File(app.getDir("restore", Context.MODE_PRIVATE), ProfileRestore.STATE);
        Files.write(restore.toPath(), new byte[1]);
        assertEquals("a restore waits", Row.WAITS, now());
        final File levelTwo = new File(AppLockHelper.vaultFile(app).getParentFile(), "key.bin");
        assertTrue(levelTwo.getParentFile().mkdirs());
        Files.write(levelTwo.toPath(), new byte[1]);
        assertEquals(AppLockHelper.vaultOn ? Row.LEVEL_TWO : Row.WAITS, now());

        prefs.edit().putBoolean(SocksProxy.PREF_OWN_ENABLED, true).commit();
        assertEquals("a proxy without an address", Row.PROXY, now());
        prefs.edit().putString(SocksProxy.PREF_OWN_HOST, "127.0.0.1").commit();
        assertTrue(levelTwo.delete() && restore.delete());
        prefs.edit().remove("kq_identity_block_count").commit();
        assertEquals(Row.START, now());
        prefs.edit().putLong(StartGate.PREF_TOX_RAN_MS, System.currentTimeMillis() - 31 * DAY).commit();
        assertEquals(Row.UNUSED, now());
        assertEquals("the person opened the app", Row.START,
                     StartGate.row(StartGate.read(app, ToxStart.Why.UNDER_LOCK)));
        prefs.edit().putBoolean(StartGate.PREF_SWITCH, false).commit();
        assertEquals(Row.SWITCH_OFF, now());
        // The key before: Settings wrote its default, Off, so a choice cannot be told from it, and it is not read.
        prefs.edit().putBoolean(StartGate.PREF_SWITCH, true).putBoolean("start_on_boot", false).commit();
        assertEquals(Row.UNUSED, now());
        DbSecretKeyStorage.setSessionLoggedIn(app, false);
        assertEquals(Row.LOGGED_OUT, now());
        prefs.edit().putBoolean(DbSecretKeyStorage.PREFS_REKEY_PENDING, true).commit();
        assertEquals("a password change", Row.NOT_OPENED, now());
        prefs.edit().remove(DbSecretKeyStorage.PREFS_REKEY_PENDING)
             .putBoolean(CheckPasswordActivity.PREF_PROFILE_NOT_OPENED, true).commit();
        assertEquals(Row.NOT_OPENED, now());
        Files.write(database.toPath(), new byte[0]);
        assertEquals(Row.NO_PROFILE, now());
        prefs.edit().putBoolean(ProfileDetailsActivity.PREF__pending_profile_wipe, true).commit();
        assertEquals(Row.ERASING, now());
        prefs.edit().remove(ProfileDetailsActivity.PREF__pending_profile_wipe)
             .putBoolean(AppLockHelper.PREF_ERASE_PENDING, true).commit();
        assertEquals(Row.ERASING, now());
        final boolean taken = ToxStart.claim();
        try
        {
            assertEquals(Row.RUNNING, now());
        }
        finally
        {
            if (taken)
            {
                ToxStart.stopped();
            }
        }
    }

    private Row now()
    {
        return StartGate.row(StartGate.read(app, ToxStart.Why.RESTART));
    }

    @Test
    public void a_running_tox_is_noted_once_a_day()
    {
        final long before = System.currentTimeMillis();
        StartGate.toxRuns(app);
        final long noted = prefs.getLong(StartGate.PREF_TOX_RAN_MS, 0L);
        assertTrue(noted >= before);

        final long recent = before - DAY / 2;
        prefs.edit().putLong(StartGate.PREF_TOX_RAN_MS, recent).commit();
        StartGate.toxRuns(app);
        assertEquals(recent, prefs.getLong(StartGate.PREF_TOX_RAN_MS, 0L));

        for (final long wrong : new long[]{before - 2 * DAY, before + 400 * DAY})
        {
            prefs.edit().putLong(StartGate.PREF_TOX_RAN_MS, wrong).commit();
            StartGate.toxRuns(app);
            final long again = prefs.getLong(StartGate.PREF_TOX_RAN_MS, 0L);
            assertTrue(again >= before && again <= System.currentTimeMillis());
        }
    }

    /**
     * Row 6 and 11: a running Tox notes the count of the phone's starts, and the starts by itself that brought no Tox,
     * with the one try under the lock, are over.
     */
    @Test
    public void a_running_tox_notes_the_start_of_the_phone_and_ends_the_failures()
    {
        android.provider.Settings.Global.putInt(app.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT,
                                                12);
        assertEquals(12, StartGate.bootCount(app));
        StartGate.countAlone(app, ToxStart.Why.UNDER_LOCK);
        assertTrue(StartGate.triedUnderLock(app));
        assertEquals(1, StartGate.aloneFails(prefs));
        StartGate.toxRuns(app);
        assertEquals(12, prefs.getInt(StartGate.PREF_TOX_RAN_BOOT, -1));
        assertEquals(0, StartGate.aloneFails(prefs));
        assertTrue(!StartGate.triedUnderLock(app));
        assertTrue(!prefs.contains(StartGate.PREF_ALONE_FAILS) && !prefs.contains(StartGate.PREF_ALONE_VERSION));
        StartGate.countAlone(app, ToxStart.Why.RESTART);
        assertTrue("only under the lock it is the one try", !StartGate.triedUnderLock(app));
    }

    @Test
    public void tox_is_noted_when_it_starts_and_while_it_runs()
    {
        assertTrue(java("TrifaToxService.java").contains(
                "is_tox_started = true; StartGate.toxRuns(getApplicationContext());"));
        final String worker = body(java("NetworkKeepAliveWorker.java"), "public Result doWork()");
        final int runs = worker.indexOf(
                "if (TrifaToxService.is_tox_started) { StartGate.toxRuns(getApplicationContext()); }");
        // An online Tox is not rebootstrapped, but noted.
        assertTrue(runs > 0 && runs < worker.indexOf("global_self_connection_status"));
    }
}
