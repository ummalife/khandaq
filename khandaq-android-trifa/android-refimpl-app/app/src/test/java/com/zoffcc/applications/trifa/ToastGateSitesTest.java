package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1): the toasts that can come after a lock did keep their words until it goes
 * (ToastGate.Keep.UNTIL_UNLOCK): a save, a forward, a file refused for its size, what comes by itself with one person,
 * and the result of a work whose screen went. The one toast past the gate says its words over a lock: the profile did
 * not open and the process ends. Every other toast of the app that does not ask the gate is on a list, with why.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ToastGateSitesTest
{
    private static final String PERSON_A_KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String JAVA = "src/main/java/";
    private static final String TRIFA = JAVA + "com/zoffcc/applications/trifa/";

    /**
     * The toasts that do not ask the gate: the file, how many it makes and why. The answer to a tap on the screen in
     * front cannot come under a lock: the lock's page covers that screen first.
     */
    private static final String[][] STRAIGHT = {
            {"ToastGate.java", "1", "the gate's own toast"},
            {"TrifaToxService.java", "1", "the profile did not open, the process ends four seconds later"},
            {"AirChatPanel.java", "1", "a copy or a tray's problem, to a tap on the chat in front"},
            {"AirForwardPicker.java", "3", "a chat the forward cannot go to, to its tap in the picker"},
            {"AirMessagePopup.java", "1", "Copy, to its tap in a message's menu"},
            {"AirRowActions.java", "1", "the group's key copied, to its tap"},
            {"AppLockHelper.java", "1", "Erase everything, on its page, as the process ends"},
            {"ChangePasswordActivity.java", "1", "the password changed, on its page, as the process ends"},
            {"ChatMuteMenu.java", "1", "a time already past, to its pick in the picker"},
            {"FriendListFragment.java", "1", "the ID copied, to its tap"},
            {"HelperConference.java", "2", "the messages copied, to the tap"},
            {"HelperGeneric.java", "1", "a profile imported, as its screen starts again from nothing"},
            {"HelperMessage.java", "1", "the messages copied, to the tap"},
            {"MainHeaderBrandingHelper.java", "1", "the connection's dot, to its tap"},
            {"MediaGridAdapter.java", "1", "too many chosen, to the tap"},
            {"ProfileContentFragment.java", "4", "the ID copied, a photo, the profile saved, to their taps"},
            {"ProfileDetailsActivity.java", "1", "the profile deleted, on its page, as the process ends"},
            {"ShareActivity.java", "1", "a share before the profile is open, as the app starts with its lock"},
    };

    private Application app;
    private Context strings;
    private SharedPreferences prefs;
    private Handler handlerBefore;
    private Context contextBefore;
    private MessageListActivity chatBefore;
    private GroupMessageListActivity groupBefore;
    private ActivityController<Activity> screen;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        strings = new GroupRelayedHistoryTest.AppStrings(app);
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
        AppLockHelper.markProcessUnlocked();
        ReflectionHelpers.setStaticField(AppLockHelper.class, "started_count", 0);
        ReflectionHelpers.setStaticField(AppLockHelper.class, "suppress_next_lock", false);
        AppLockHelper.register(app);
        ToastGate.register(app);
        ToastGate.HELD.clear();
        ToastGate.lockScreens = 0;
        ShadowToast.reset();
        handlerBefore = MainActivity.main_handler_s;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        contextBefore = MainActivity.context_s;
        MainActivity.context_s = strings;
        // No conversation on screen: what comes by itself comes as a toast.
        chatBefore = MainActivity.message_list_activity;
        groupBefore = MainActivity.group_message_list_activity;
        MainActivity.message_list_activity = null;
        MainActivity.group_message_list_activity = null;
    }

    @After
    public void tearDown()
    {
        if (screen != null)
        {
            screen.pause().stop().destroy();
            screen = null;
        }
        prefs.edit().clear().commit();
        AppLockHelper.markProcessUnlocked();
        ToastGate.HELD.clear();
        ToastGate.lockScreens = 0;
        MainActivity.main_handler_s = handlerBefore;
        MainActivity.context_s = contextBefore;
        MainActivity.message_list_activity = chatBefore;
        MainActivity.group_message_list_activity = groupBefore;
    }

    // ---- kept until the lock goes ----

    @Test
    public void where_a_save_put_its_files_is_said_after_the_lock_and_for_its_four_and_a_half_seconds()
    {
        underThePin();
        MainActivity.saySaved(strings, "Saved to Download: clip.mov");
        idle();
        assertHeldPastItsLife(1);
        assertEquals("Saved to Download: clip.mov", ShadowToast.getTextOfLatestToast());
        final Toast toast = ShadowToast.getLatestToast();
        idleFor(Duration.ofMillis(4400));
        assertFalse(shadowOf(toast).isCancelled());
        idleFor(Duration.ofMillis(200));
        assertTrue(shadowOf(toast).isCancelled());
    }

    @Test
    public void what_a_forward_came_to_is_said_after_the_lock_in_the_toast_and_when_no_sheet_can_hold_it()
    {
        final List<AirForwardTargets.ToastLine> two = Collections.singletonList(
                new AirForwardTargets.ToastLine(AirForwardTargets.ToastLine.Kind.FORWARDED, 2, "", ""));
        underThePin();
        AirForwardPicker.told(strings, new AirForwardTargets.Result(null, two, false, false), Collections.emptyMap());
        settle(() -> !ToastGate.HELD.isEmpty() || (ShadowToast.shownToastCount() > 0));
        assertHeldPastItsLife(1);
        assertEquals(AirForwardPicker.toastText(strings, two), ShadowToast.getTextOfLatestToast());

        // One that names a chat stays on a sheet until closed; with no screen to hold it, it is a long toast.
        final List<AirForwardTargets.ToastLine> named = Collections.singletonList(
                new AirForwardTargets.ToastLine(AirForwardTargets.ToastLine.Kind.NOT_SENT, 0, "Ample", "offline"));
        underThePin();
        AirForwardPicker.told(strings, new AirForwardTargets.Result(null, named, true, false), Collections.emptyMap());
        idle();
        assertHeldPastItsLife(2);
        assertEquals(AirForwardPicker.toastText(strings, named), ShadowToast.getTextOfLatestToast());
        assertEquals(Toast.LENGTH_LONG, ShadowToast.getLatestToast().getDuration());
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 6): what follows what a forward came to (a share screen
     * closes) runs once it is said, at once when no sheet holds it: nothing to say, the toast, and the words of a sheet
     * with no screen to show it on, said by the long toast instead.
     */
    @Test
    public void what_follows_what_a_forward_came_to_runs_once_it_is_said()
    {
        final int[] runs = {0};
        final Runnable done = () -> runs[0]++;
        final String none = ShareToldApi.told(
                strings, new AirForwardTargets.Result(null, Collections.emptyList(), false, false),
                Collections.emptyMap(), done);
        final int afterNone = runs[0];
        final List<AirForwardTargets.ToastLine> two = Collections.singletonList(
                new AirForwardTargets.ToastLine(AirForwardTargets.ToastLine.Kind.FORWARDED, 2, "", ""));
        final String toast = ShareToldApi.told(strings, new AirForwardTargets.Result(null, two, false, false),
                                               Collections.emptyMap(), done);
        final int afterToast = runs[0];
        final List<AirForwardTargets.ToastLine> named = Collections.singletonList(
                new AirForwardTargets.ToastLine(AirForwardTargets.ToastLine.Kind.NOT_SENT, 0, "Ample", "offline"));
        final String instead = ShareToldApi.told(strings, new AirForwardTargets.Result(null, named, true, false),
                                                 Collections.emptyMap(), done);
        final int afterInstead = runs[0];
        // The toast of the forward comes from a thread of its own after 300 ms of the clock on the wall, which the
        // looper's clock does not wait for: both toasts are waited for before anything is asserted, so that none is
        // left for the test after this one, whatever fails here.
        settle(() -> ShadowToast.shownToastCount() == 2);
        assertNull(none);
        assertEquals("nothing to say", 1, afterNone);
        assertNull(toast);
        assertEquals("the toast", 2, afterToast);
        assertNull("no screen to show the sheet on", instead);
        assertEquals("the long toast instead", 3, afterInstead);
        assertEquals("the toast and the long toast", 2, ShadowToast.shownToastCount());
        assertEquals(3, runs[0]);
    }

    @Test
    public void a_file_refused_for_its_size_with_no_chat_on_screen_is_said_after_the_lock()
    {
        underThePin();
        OutgoingFileLimit.tell(strings, Collections.singletonList("clip.mov: larger than 2 GB"), false);
        idle();
        assertHeldPastItsLife(1);
        assertEquals("clip.mov: larger than 2 GB", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void what_comes_by_itself_with_one_person_and_no_chat_on_screen_is_said_after_the_lock()
    {
        underThePin();
        AirComposerNotice.sayInChat(PERSON_A_KEY, "The file of Ample was not received: too large", true);
        idle();
        assertHeldPastItsLife(1);
        assertEquals("The file of Ample was not received: too large", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void the_results_of_a_work_whose_screen_went_keep_their_words_until_the_lock_goes()
    {
        assertTrue(bare(read(TRIFA + "GroupMemberActions.java"))
                           .contains("display_toast(text.toString(),false,200,ToastGate.Keep.UNTIL_UNLOCK);"));
        assertTrue(bare(read(TRIFA + "AirSheet.java"))
                           .contains("ToastGate.show(context.getApplicationContext(),words,Toast.LENGTH_LONG,"
                                     + "ToastGate.Keep.UNTIL_UNLOCK);"));
        // The saves of a chat's screen all say where through saySaved, the selection's too.
        final String main = bare(read(TRIFA + "MainActivity.java"));
        assertEquals(5, count(main, "saySaved(c,c.getString(R.string."));
        assertEquals(1, count(main, "display_toast_with_context_custom_duration("));
    }

    // ---- past the gate ----

    @Test
    public void the_profile_that_did_not_open_is_said_over_a_lock_as_the_process_ends()
    {
        underThePin();
        TrifaToxService.sayProfileNotOpened(strings, true);
        assertEquals("the one toast past the gate", 1, ShadowToast.shownToastCount());
        assertEquals(strings.getText(R.string.air_profile_load_failed_parked).toString(),
                     ShadowToast.getTextOfLatestToast());
        TrifaToxService.sayProfileNotOpened(strings, false);
        assertEquals(2, ShadowToast.shownToastCount());
        assertEquals(strings.getText(R.string.air_profile_load_failed_kept).toString(),
                     ShadowToast.getTextOfLatestToast());
        // KHANDAQ (docs/KEEP-HISTORY.md, W8b): the save of an import that did not open, the save before it back.
        TrifaToxService.sayProfileNotOpened(strings, true, true);
        assertEquals(3, ShadowToast.shownToastCount());
        assertEquals(strings.getText(R.string.settings_import_tox_profile_failed).toString(),
                     ShadowToast.getTextOfLatestToast());
        assertTrue(ToastGate.HELD.isEmpty());
        final String service = bare(read(TRIFA + "TrifaToxService.java"));
        assertTrue(service.contains(
                "main_handler_s.post(()->{try{sayProfileNotOpened(context_s,savedata_parked,import_back);}"));
        // And a start whose wipe after an import failed (ImportSwap.atStart).
        assertTrue(service.contains("main_handler_s.post(()->{try{sayProfileNotOpened(context_s,false);}"));
    }

    @Test
    public void every_toast_that_does_not_ask_the_gate_is_on_the_list_with_why()
    {
        final Map<String, Integer> listed = new TreeMap<>();
        for (final String[] straight : STRAIGHT)
        {
            assertFalse("a reason for " + straight[0], straight[2].isEmpty());
            listed.put(straight[0], Integer.parseInt(straight[1]));
        }
        final Map<String, Integer> found = new TreeMap<>();
        for (final Path source : sources())
        {
            final String code = bare(codeOnly(new String(readBytes(source), StandardCharsets.UTF_8)));
            final String name = source.getFileName().toString();
            final int made = count(code, "Toast.makeText(");
            if (made > 0)
            {
                found.put(name, made);
            }
            assertFalse(name, code.contains("importstaticandroid.widget.Toast.makeText;"));
            assertFalse(name, code.contains("importstaticandroid.widget.Toast.*;"));
            assertEquals(name, 0, count(code, "newToast(") + count(code, "newandroid.widget.Toast("));
        }
        assertEquals("the toasts past the gate, by file", listed, found);
    }

    @Test
    public void the_list_counts_toasts_in_code_not_in_words()
    {
        final String source = "a(); // Toast.makeText(c, w, 0).show();\n"
                              + "/* Toast.makeText(c, w, 0) */ String s = \"Toast.makeText(\\\"\";\n"
                              + "char q = '\"'; Toast\n    .makeText(c, w, Toast.LENGTH_SHORT).show();\n"
                              + "String k = \"\"\"\n Toast.makeText(\n\"\"\";";
        assertEquals(1, count(bare(codeOnly(source)), "Toast.makeText("));
    }

    // ---- helpers ----

    /** The PIN up over a screen: a lock with its PIN, raised. */
    private void underThePin()
    {
        AppLockHelper.turnedOn(prefs);
        AppLockHelper.savePin(app, "4590");
        prefs.edit().putInt(AppLockHelper.PREF_TIMEOUT, 60).putBoolean(AppLockHelper.PREF_TIMEOUT_USER_SET, true)
             .commit();
        AppLockHelper.markGateRaised();
    }

    /**
     * Nothing over the lock; past any toast's own life (five seconds) the PIN goes and a screen comes back: the words
     * come then, {@code shown} toasts in all.
     */
    private void assertHeldPastItsLife(final int shown)
    {
        assertEquals("a toast over the lock", shown - 1, ShadowToast.shownToastCount());
        assertEquals(1, ToastGate.HELD.size());
        idleFor(Duration.ofSeconds(5));
        AppLockHelper.markProcessUnlocked();
        if (screen == null)
        {
            screen = Robolectric.buildActivity(Activity.class).setup();
        }
        else
        {
            screen.pause().resume();
        }
        assertEquals("the words after the lock", shown, ShadowToast.shownToastCount());
        assertTrue(ToastGate.HELD.isEmpty());
    }

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static void idleFor(final Duration duration)
    {
        shadowOf(Looper.getMainLooper()).idleFor(duration);
    }

    /** The main thread run until {@code done}, for what a thread of its own posts to it: five seconds at most. */
    private static void settle(final BooleanSupplier done)
    {
        for (int i = 0; i < 250; i++)
        {
            idle();
            if (done.getAsBoolean())
            {
                return;
            }
            try
            {
                Thread.sleep(20L);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                break;
            }
        }
        fail("the toast's thread posted nothing in five seconds");
    }

    /** The code of a source without its comments, strings and characters: a toast in words is no toast. */
    static String codeOnly(final String source)
    {
        final StringBuilder out = new StringBuilder(source.length());
        final int n = source.length();
        int i = 0;
        while (i < n)
        {
            final char c = source.charAt(i);
            final char next = (i + 1 < n) ? source.charAt(i + 1) : '\0';
            if ((c == '/') && (next == '/'))
            {
                final int end = source.indexOf('\n', i);
                i = (end < 0) ? n : end;
            }
            else if ((c == '/') && (next == '*'))
            {
                final int end = source.indexOf("*/", i + 2);
                i = (end < 0) ? n : end + 2;
                out.append(' ');
            }
            else if (source.startsWith("\"\"\"", i))
            {
                final int end = source.indexOf("\"\"\"", i + 3);
                i = (end < 0) ? n : end + 3;
                out.append("\"\"");
            }
            else if ((c == '"') || (c == '\''))
            {
                int j = i + 1;
                while ((j < n) && (source.charAt(j) != c))
                {
                    j += (source.charAt(j) == '\\') ? 2 : 1;
                }
                i = Math.min(n, j + 1);
                out.append(c).append(c);
            }
            else
            {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    private static int count(final String text, final String what)
    {
        int n = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
        {
            n++;
        }
        return n;
    }

    /** Every Java and Kotlin source of the app. */
    private static List<Path> sources()
    {
        final File root = file(JAVA);
        try (Stream<Path> walk = Files.walk(root.toPath()))
        {
            final List<Path> found = walk.filter(p -> {
                final String name = p.getFileName().toString();
                return name.endsWith(".java") || name.endsWith(".kt");
            }).sorted().collect(Collectors.toCollection(ArrayList::new));
            assertTrue("the sources were not found", found.size() > 500);
            return found;
        }
        catch (IOException e)
        {
            throw new AssertionError(e);
        }
    }

    private static byte[] readBytes(final Path path)
    {
        try
        {
            return Files.readAllBytes(path);
        }
        catch (IOException e)
        {
            throw new AssertionError(e);
        }
    }

    private static String read(final String path)
    {
        return new String(readBytes(file(path).toPath()), StandardCharsets.UTF_8);
    }

    /** A path of the app's module, from the module or from the project, as Gradle or an IDE runs the test. */
    private static File file(final String path)
    {
        for (final String base : new String[]{"", "app/"})
        {
            final File f = new File(base + path);
            if (f.exists())
            {
                return f;
            }
        }
        throw new AssertionError("not found: " + path);
    }
}
