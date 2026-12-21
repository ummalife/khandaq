package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.trifa.StartGate.Facts;
import com.zoffcc.applications.trifa.StartGate.Row;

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
 * KHANDAQ (SYS-03; docs/DESIGN-start-without-screen.md 2): who is asked to open Khandaq after an update or a restart of
 * the phone: each row of the gate, alone and before every row under it, and the facts as they are read.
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
        holds.put(Row.UNUSED, facts -> facts.toxRanMs = NOW - 31 * DAY);
        holds.put(Row.PROXY, facts -> facts.proxyFault = true);
        holds.put(Row.OFFLINE, facts -> {
        });
    }

    /** A profile in use that is offline. */
    private static Facts offline()
    {
        final Facts facts = new Facts();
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
            for (final Row under : EnumSet.range(row, Row.OFFLINE))
            {
                final Facts both = offline();
                holds.get(row).accept(both);
                holds.get(under).accept(both);
                assertEquals(row + " before " + under, row, StartGate.row(both));
            }
        }
    }

    @Test
    public void only_a_profile_in_use_or_one_that_did_not_open_is_asked_for()
    {
        final Set<Row> asks = EnumSet.noneOf(Row.class);
        for (final Row row : Row.values())
        {
            if (row.asks)
            {
                asks.add(row);
            }
        }
        assertEquals(EnumSet.of(Row.NOT_OPENED, Row.OFFLINE), asks);
    }

    @Test
    public void thirty_days_without_tox_are_not_in_use_and_nothing_noted_is()
    {
        final Facts facts = offline();
        facts.toxRanMs = NOW - 30 * DAY;
        assertEquals(Row.OFFLINE, StartGate.row(facts));
        facts.toxRanMs = NOW - 30 * DAY - 1L;
        assertEquals(Row.UNUSED, StartGate.row(facts));
        // The first update to this version: the one before noted nothing.
        facts.toxRanMs = 0L;
        assertEquals(Row.OFFLINE, StartGate.row(facts));
        // The clock was set back.
        facts.toxRanMs = NOW + 400 * DAY;
        assertEquals(Row.OFFLINE, StartGate.row(facts));
    }

    @Test
    public void the_facts_are_read_from_the_disk() throws Exception
    {
        assertEquals("nothing here yet", Row.NO_PROFILE, now());
        final File database = new File(app.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME);
        Files.write(database.toPath(), new byte[1024]);
        assertEquals("Tox never loaded the profile", Row.NO_PROFILE, now());
        prefs.edit().putString("kq_own_tox_pubkey", KEY).commit();
        assertEquals(Row.OFFLINE, now());

        prefs.edit().putBoolean(SocksProxy.PREF_OWN_ENABLED, true).commit();
        assertEquals("a proxy without an address", Row.PROXY, now());
        prefs.edit().putString(SocksProxy.PREF_OWN_HOST, "127.0.0.1").commit();
        assertEquals(Row.OFFLINE, now());
        prefs.edit().putLong(StartGate.PREF_TOX_RAN_MS, System.currentTimeMillis() - 31 * DAY).commit();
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
        final boolean before = TrifaToxService.TOX_SERVICE_STARTED;
        TrifaToxService.TOX_SERVICE_STARTED = true;
        try
        {
            assertEquals(Row.RUNNING, now());
        }
        finally
        {
            TrifaToxService.TOX_SERVICE_STARTED = before;
        }
    }

    private Row now()
    {
        return StartGate.row(StartGate.read(app));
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
