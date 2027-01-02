package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (docs/WAKE.md 2.1 P6, 10): the route id of a profile that goes (Delete profile, Erase everything) is revoked
 * before the process ends, by the route capability and the way to the relay read while the profile was open, on a
 * thread of its own; the end comes on the main thread once the relay answered or after 3 s, whichever is first, and
 * once. The relay, the thread and the clock of the main thread are the test's own; so are the stop of Tox and the end
 * of the process of Delete profile.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class PushRoutesLeavingTest
{
    private static final String CAPABILITY = "dGVzdC1yb3V0ZS1jYXBhYmlsaXR5LW9mLXRoZS1wcm9maWxl";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Rule
    public final Screens screens = new Screens();

    /** A task for the main thread, at a time of the test's clock. */
    private static final class Later
    {
        final Runnable task;
        final long at;

        Later(final Runnable task, final long at)
        {
            this.task = task;
            this.at = at;
        }
    }

    private final List<Later> main = new ArrayList<>();
    private final List<Runnable> threads = new ArrayList<>();
    private final List<String> revokes = new ArrayList<>();
    private final List<Proxy> proxies = new ArrayList<>();
    private long now;
    private int ends;
    private int answer = 200;

    private PushRoutes.LeavingRelay keptRelay;
    private Consumer<Runnable> keptThread;
    private PushRoutes.MainLater keptMain;
    private SocksProxy keptOwnProxy;
    private boolean keptOrbot;
    private SocksProxy.Fault keptFault;
    private Runnable keptLogOut;
    private Runnable keptExit;
    private String keptKey;
    private SharedPreferences prefs;

    @Before
    public void setUp()
    {
        TrifaToxService.orma = new InMemoryOrma();
        keptRelay = PushRoutes.leavingRelay;
        keptThread = PushRoutes.leavingThread;
        keptMain = PushRoutes.mainLater;
        keptOwnProxy = MainActivity.PREF__own_proxy;
        keptOrbot = MainActivity.PREF__orbot_enabled;
        keptFault = MainActivity.PREF__own_proxy_fault;
        MainActivity.PREF__own_proxy = null;
        MainActivity.PREF__orbot_enabled = false;
        MainActivity.PREF__own_proxy_fault = null;
        keptLogOut = ProfileDetailsActivity.logOut;
        keptExit = ProfileDetailsActivity.exit;
        keptKey = TRIFAGlobals.PREF__DB_secrect_key__user_hash;
        prefs = PreferenceManager.getDefaultSharedPreferences(ApplicationProvider.getApplicationContext());
        prefs.edit().clear().commit();
        PushRoutes.leavingRelay = (capability, proxy) -> {
            revokes.add(capability);
            proxies.add(proxy);
            return answer;
        };
        PushRoutes.leavingThread = threads::add;
        PushRoutes.mainLater = (task, delayMs) -> main.add(new Later(task, now + delayMs));
    }

    @After
    public void tearDown()
    {
        PushRoutes.leavingRelay = keptRelay;
        PushRoutes.leavingThread = keptThread;
        PushRoutes.mainLater = keptMain;
        PushRoutes.resetLeavingForTests();
        MainActivity.PREF__own_proxy = keptOwnProxy;
        MainActivity.PREF__orbot_enabled = keptOrbot;
        MainActivity.PREF__own_proxy_fault = keptFault;
        ProfileDetailsActivity.logOut = keptLogOut;
        ProfileDetailsActivity.exit = keptExit;
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = keptKey;
        prefs.edit().clear().commit();
        TrifaToxService.orma = null;
    }

    /** The clock of the main thread moves to {@code to}: what is due runs, by its time, then in the order posted. */
    private void advanceTo(final long to)
    {
        while (true)
        {
            Later next = null;
            for (final Later later : main)
            {
                if ((later.at <= to) && ((next == null) || (later.at < next.at)))
                {
                    next = later;
                }
            }
            if (next == null)
            {
                break;
            }
            main.remove(next);
            now = next.at;
            next.task.run();
        }
        now = to;
    }

    private void end()
    {
        ends++;
    }

    @Test
    public void the_route_id_goes_by_what_was_read_while_the_profile_was_open_and_the_end_comes_once()
    {
        HelperGeneric.set_g_opts(PushRoutes.KEY_CAPABILITY, CAPABILITY);
        MainActivity.PREF__orbot_enabled = true;
        final PushRoutes.Leaving leaving = PushRoutes.leaving();
        // The way changes after the reading: it does not reach the revoke.
        MainActivity.PREF__orbot_enabled = false;

        leaving.thenEnd(this::end);
        leaving.thenEnd(this::end);
        // A second Delete profile or Erase everything while the end waits, with the capability or without it.
        PushRoutes.leaving().thenEnd(this::end);
        HelperGeneric.del_g_opts(PushRoutes.KEY_CAPABILITY);
        PushRoutes.leaving().thenEnd(this::end);
        assertEquals("the end waits for the revoke", 0, ends);
        assertEquals("one revoke, on a thread of its own", 1, threads.size());
        assertEquals("one wait", 1, main.size());
        assertEquals("of 3 s", 3_000L, main.get(0).at);
        assertEquals("nothing goes before the thread runs", 0, revokes.size());

        threads.get(0).run();
        assertEquals(1, revokes.size());
        assertEquals("the route capability read while the profile was open", CAPABILITY, revokes.get(0));
        final Proxy proxy = proxies.get(0);
        assertEquals("the way read while the profile was open", Proxy.Type.SOCKS, proxy.type());
        final InetSocketAddress at = (InetSocketAddress) proxy.address();
        assertEquals(TRIFAGlobals.ORBOT_PROXY_HOST, at.getHostString());
        assertEquals(TRIFAGlobals.ORBOT_PROXY_PORT, at.getPort());
        assertEquals("the end is not run on the revoke's thread", 0, ends);
        advanceTo(0);
        assertEquals("the answer brings the end", 1, ends);
        advanceTo(10_000L);
        assertEquals("the wait brings no second end", 1, ends);
    }

    @Test
    public void with_no_answer_the_end_comes_after_3_s_once()
    {
        HelperGeneric.set_g_opts(PushRoutes.KEY_CAPABILITY, CAPABILITY);
        answer = -1;
        final PushRoutes.Leaving leaving = PushRoutes.leaving();

        leaving.thenEnd(this::end);
        advanceTo(2_999L);
        assertEquals("not before 3 s", 0, ends);
        advanceTo(3_000L);
        assertEquals("at 3 s", 1, ends);
        threads.get(0).run();
        advanceTo(10_000L);
        assertEquals("an answer after the wait brings no second end", 1, ends);
        assertEquals("the revoke was still sent, with no proxy", 1, revokes.size());
        assertNull(proxies.get(0));
    }

    @Test
    public void with_nothing_to_revoke_the_end_comes_at_once()
    {
        final PushRoutes.Leaving none = PushRoutes.leaving();
        none.thenEnd(this::end);
        assertEquals("no route capability", 1, ends);
        none.thenEnd(this::end);
        assertEquals("once", 1, ends);

        HelperGeneric.set_g_opts(PushRoutes.KEY_CAPABILITY, "");
        PushRoutes.leaving().thenEnd(this::end);
        assertEquals("an empty one", 2, ends);

        HelperGeneric.set_g_opts(PushRoutes.KEY_CAPABILITY, CAPABILITY);
        MainActivity.PREF__own_proxy_fault = SocksProxy.Fault.PORT;
        PushRoutes.leaving().thenEnd(this::end);
        assertEquals("the network held: nothing goes past the proxy", 3, ends);
        assertEquals("no thread", 0, threads.size());
        assertEquals("no wait", 0, main.size());
        assertEquals("no revoke", 0, revokes.size());
    }

    /**
     * Delete profile with a route capability: Tox stops and the database closes, the wipe is armed, and nothing is
     * started until the end, which starts the first screen and ends the process; {@code answered} says whether the
     * relay answers before the wait ran out.
     */
    private void deleteProfile(final boolean answered)
    {
        HelperGeneric.set_g_opts(PushRoutes.KEY_CAPABILITY, CAPABILITY);
        final Activity you = screens.build(DeleteProfileTest.YouScreen.class).setup().get();
        final List<String> steps = new ArrayList<>();
        ProfileDetailsActivity.logOut = () -> {
            steps.add("Tox stops");
            // The database closes with the profile: the revoke holds what was read before.
            HelperGeneric.del_g_opts(PushRoutes.KEY_CAPABILITY);
        };
        ProfileDetailsActivity.exit = () -> {
            final Intent started = shadowOf(you).getNextStartedActivity();
            steps.add("the end, after " + ((started == null) ? "nothing" : started.getComponent().getClassName()));
        };

        ProfileDetailsActivity.wipeProfile(you);
        assertEquals("the end waits for the revoke", Arrays.asList("Tox stops"), steps);
        assertNull("nothing is started meanwhile", shadowOf(you).peekNextStartedActivity());
        assertTrue("the wipe is armed meanwhile", prefs.getBoolean(ProfileDetailsActivity.PREF__pending_profile_wipe,
                                                                   false));
        assertEquals(1, threads.size());
        final List<String> ended = Arrays.asList(
                "Tox stops", "the end, after " + StartMainActivityWrapper.class.getName());
        if (answered)
        {
            threads.get(0).run();
            advanceTo(0);
            assertEquals("the answer brings the end", ended, steps);
        }
        else
        {
            advanceTo(2_999L);
            assertEquals(1, steps.size());
            advanceTo(3_000L);
            assertEquals("the wait brings the end", ended, steps);
            threads.get(0).run();
        }
        advanceTo(10_000L);
        assertEquals("once", ended, steps);
        assertEquals("the route capability read before Tox stopped", Arrays.asList(CAPABILITY), revokes);
    }

    @Test
    public void delete_profile_ends_once_when_the_relay_answers()
    {
        deleteProfile(true);
    }

    @Test
    public void delete_profile_ends_once_after_3_s_without_an_answer()
    {
        deleteProfile(false);
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + JAVA + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    /** The text from the first {@code from} to the first {@code to} after it. */
    private static String between(final String text, final String from, final String to)
    {
        final int start = text.indexOf(from);
        assertTrue(from, start >= 0);
        final int end = text.indexOf(to, start + from.length());
        assertTrue(to, end > start);
        return text.substring(start, end);
    }

    private static void inOrder(final String text, final String... parts)
    {
        int at = -1;
        for (final String part : parts)
        {
            final int found = text.indexOf(part, at + 1);
            assertTrue(part + " after what came before it", found > at);
            at = found;
        }
    }

    @Test
    public void the_erase_reads_before_it_begins_and_ends_after_the_revoke() throws IOException
    {
        final String lock = read("AppLockHelper.java");
        final String erase = between(lock, "static boolean eraseEverything(final Activity a)", "\n    }\n");
        inOrder(erase, "final PushRoutes.Leaving leaving = PushRoutes.leaving();", "if (!beginErase(a))",
                "MainActivity.manually_log_out();", "leaving.thenEnd(() -> restartAndEnd(a));", "return true;");
        assertFalse("the process ends only after the revoke", erase.contains("System.exit(0);"));
        assertFalse(erase.contains("startActivity("));
        final String end = between(lock, "private static void restartAndEnd(final Activity a)", "\n    }\n");
        inOrder(end, "a.startActivity(restart);", "System.exit(0);");
    }

    @Test
    public void the_delete_reads_before_tox_stops_and_ends_after_the_revoke() throws IOException
    {
        final String details = read("ProfileDetailsActivity.java");
        final String wipe = between(details, "static void wipeProfile(final Activity activity)", "\n    }\n");
        inOrder(wipe, "if (Spaces.secondLive())", "final PushRoutes.Leaving leaving = PushRoutes.leaving();",
                "logOut.run();", ".commit();", "leaving.thenEnd(() -> restartAndEnd(activity));");
        assertFalse("the process ends only after the revoke", wipe.contains("exit.run();"));
        final String end = between(details, "private static void restartAndEnd(final Activity activity)",
                                   "\n    }\n");
        inOrder(end, "activity.startActivity(restart);", "exit.run();");
    }
}
