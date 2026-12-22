package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 19C, SYS-03; docs/DESIGN-start-without-screen.md, sections 2, 6 and 10, commit 8): Start after a
 * restart. Before commit 8 it opened a screen after a restart, which Android 10 and later never let it do, so it was
 * drawn on Android 8 and 9 only. Now it is a key of its own, on for everyone: a restart and an update start Khandaq with
 * no screen, the receiver asks the service at once, and nothing opens. The key before is not read: Settings wrote its
 * default, Off, in everyone who opened Settings once, so a choice of a person cannot be told from it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class StartAfterRestartTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String OLD_KEY = "start_on_boot";
    private static final String KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";

    private Application app;
    private SharedPreferences prefs;

    @Before
    public void setUp() throws Exception
    {
        app = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
        ToxStart.stopped();
    }

    @After
    public void tearDown()
    {
        prefs.edit().clear().commit();
        ToxStart.stopped();
    }

    @Test
    public void the_switch_is_a_key_of_its_own_on_by_default()
    {
        final String xml = read("src/main/res/xml/pref_general.xml").replaceAll("(?s)<!--.*?-->", "");
        final Matcher sw = Pattern.compile("<SwitchPreference([^>]*android:key=\"start_after_restart\"[^>]*)/>")
                                  .matcher(xml);
        assertTrue("no switch", sw.find());
        final String row = sw.group(1);
        assertTrue(row.contains("android:defaultValue=\"true\""));
        assertTrue(row.contains("android:title=\"@string/air_pref_start_after_restart_title\""));
        assertTrue(row.contains("android:summary=\"@string/air_pref_start_after_restart_online\""));
        assertEquals("start_after_restart", StartGate.PREF_SWITCH);
        assertFalse("the key before", xml.contains("android:key=\"" + OLD_KEY + "\""));
        // No code reads the key before any more.
        for (final File f : sources())
        {
            assertFalse(f.getName(), read(JAVA + f.getName()).contains("\"" + OLD_KEY + "\""));
        }
    }

    /**
     * At level 2 only the PIN opens the profile, so Khandaq never starts by itself (StartGate, row 8): the switch has no
     * row there, which would promise it, and stays in the tree with its value.
     */
    @Test
    public void at_level_two_the_switch_has_no_row()
    {
        assertTrue(SettingsActivity.GeneralPreferenceFragment.notDrawn(StartGate.PREF_SWITCH, true));
        assertFalse(SettingsActivity.GeneralPreferenceFragment.notDrawn(StartGate.PREF_SWITCH, false));
        assertTrue(read(JAVA + "SettingsActivity.java").contains(
                "collect(screen, byKey, byCategory, DbSecretKeyStorage.deviceCopiesForbidden(context));"));
    }

    /**
     * Main's answer of 22.12 to (a): with the key before Off or On, the new one is on, and the key before has no
     * effect; only the new one turned off keeps Khandaq offline after a restart.
     */
    @Test
    public void the_key_before_has_no_effect_off_or_on() throws Exception
    {
        for (final Boolean before : new Boolean[]{null, false, true})
        {
            prefs.edit().clear().commit();
            profileInUse();
            if (before != null)
            {
                prefs.edit().putBoolean(OLD_KEY, before).commit();
            }
            final String with = "with the key before " + before;
            assertTrue(with, StartGate.read(app, ToxStart.Why.RESTART).switchOn);
            assertEquals(with, StartGate.Row.START, StartGate.row(StartGate.read(app, ToxStart.Why.RESTART)));
            assertEquals(with, StartGate.Row.START, StartGate.row(StartGate.read(app, ToxStart.Why.UPDATE)));
            prefs.edit().putBoolean(StartGate.PREF_SWITCH, false).commit();
            assertEquals(with, StartGate.Row.SWITCH_OFF, StartGate.row(StartGate.read(app, ToxStart.Why.RESTART)));
        }
    }

    @Test
    public void a_restart_and_an_update_start_khandaq_with_no_screen() throws Exception
    {
        profileInUse();

        new BootReceiver().onReceive(app, new Intent(Intent.ACTION_BOOT_COMPLETED));
        final Intent restart = shadowOf(app).getNextStartedService();
        assertNotNull("the service not asked", restart);
        assertEquals(new ComponentName(app, TrifaToxService.class), restart.getComponent());
        assertEquals(ToxStart.ACTION_ALONE, restart.getAction());
        assertEquals(ToxStart.Why.RESTART, ToxStart.why(restart));
        assertEquals("counted before it opens", 1,
                     StartGate.aloneFails(PreferenceManager.getDefaultSharedPreferences(app)));

        new BootReceiver().onReceive(app, new Intent(Intent.ACTION_MY_PACKAGE_REPLACED));
        final Intent update = shadowOf(app).getNextStartedService();
        assertNotNull(update);
        assertEquals(ToxStart.Why.UPDATE, ToxStart.why(update));

        assertNull("a screen opened", shadowOf(app).getNextStartedActivity());
        assertTrue("the person asked", shadowOf(app.getSystemService(NotificationManager.class))
                                           .getAllNotifications().isEmpty());
        assertFalse("the receiver took the start", ToxStart.started());

        // Any other intent, or none: the receiver is exported, and does nothing.
        new BootReceiver().onReceive(app, new Intent());
        new BootReceiver().onReceive(app, new Intent("com.example.ANY"));
        new BootReceiver().onReceive(app, null);
        assertNull(shadowOf(app).getNextStartedService());
    }

    @Test
    public void with_the_switch_off_a_restart_starts_nothing_and_asks_nothing() throws Exception
    {
        profileInUse();
        prefs.edit().putBoolean(StartGate.PREF_SWITCH, false).commit();

        new BootReceiver().onReceive(app, new Intent(Intent.ACTION_BOOT_COMPLETED));
        assertNull(shadowOf(app).getNextStartedService());
        assertNull(shadowOf(app).getNextStartedActivity());
        assertTrue(shadowOf(app.getSystemService(NotificationManager.class)).getAllNotifications().isEmpty());
        assertEquals(0, StartGate.aloneFails(prefs));
    }

    /** The system refuses a service from the background: ask says so, and the receiver asks the person instead. */
    @Test
    public void a_service_the_system_refuses_is_said() throws Exception
    {
        profileInUse();
        final Context refusing = new ContextWrapper(app)
        {
            @Override
            public ComponentName startForegroundService(final Intent service)
            {
                throw new IllegalStateException("Not allowed to start service Intent");
            }
        };
        assertFalse(ToxStart.ask(refusing, ToxStart.Why.RESTART));
        assertNull(shadowOf(app).getNextStartedService());
        final String receiver = ChatPinsTest.bare(read(JAVA + "BootReceiver.java"));
        assertTrue(receiver.contains("if(row==StartGate.Row.START&&ToxStart.ask(context,why)){return;}"
                                     + "StartNotice.show(context,row);"));
    }

    /** A profile in use, as a start leaves it: its database, the anchor of its identity and its save; logged in. */
    private void profileInUse() throws Exception
    {
        Files.write(new File(app.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME).toPath(),
                    new byte[1024]);
        Files.write(new File(app.getFilesDir(), "savedata.tox").toPath(), new byte[64]);
        prefs.edit().putString("kq_own_tox_pubkey", KEY).commit();
    }

    private static File[] sources()
    {
        File dir = new File(JAVA);
        if (!dir.isDirectory())
        {
            dir = new File("app/" + JAVA);
        }
        final File[] files = dir.listFiles((d, name) -> name.endsWith(".java"));
        assertNotNull(dir.getAbsolutePath(), files);
        return files;
    }
}
