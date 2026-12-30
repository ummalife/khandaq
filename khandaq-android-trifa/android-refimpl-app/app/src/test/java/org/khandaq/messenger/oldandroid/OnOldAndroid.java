package org.khandaq.messenger.oldandroid;

import android.app.Activity;
import android.app.Application;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Build;
import android.os.Bundle;
import android.os.LocaleList;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;

import com.zoffcc.applications.trifa.OldAndroidProfile;

import org.junit.After;
import org.junit.Before;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.experimental.LazyApplication;
import org.robolectric.annotation.experimental.LazyApplication.LazyLoad;
import org.robolectric.shadows.ShadowLog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.WindowCompat;
import androidx.recyclerview.widget.RecyclerView;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (21.12.2026): the app's own screens, from its start to an open chat, on a version of Android. Three faults in
 * a row showed themselves only on versions older than the phones a release was tried on, each at the first screen or in
 * the first chat: every screen was made again without end below Android 13 (#1874), a chat with a file under way closed
 * the app below Android 14 (#1903), and a fixed language closed it at each start up to Android 11 (#1970).
 *
 * <p>Gradle's testOldAndroid runs what extends this (old_android.gradle; docs/BUILDING.md, a gate of every release):
 * with the app's resources, merged manifest and application, on the framework of the version and with no class Android
 * has only from a later one. It is Robolectric: the native libraries, the encrypted store, the drawing and the firmware
 * of a real phone are not in it.
 *
 * <p>One test in a class. Robolectric loads every class again for each version, so the app of a test never ran before,
 * as in a new process; a second test would get the statics of the first: Lingver takes one application for good, and
 * the app of the second then speaks no language at all.
 */
@RunWith(RobolectricTestRunner.class)
@LazyApplication(LazyLoad.ON)
@Config(sdk = {27, 28, 29, 30, 34}, application = OldAndroidApp.class, qualifiers = "w360dp-h740dp-xhdpi",
        instrumentedPackages = {"com.zoffcc.applications", "info.guardianproject"},
        shadows = {CountedRemakes.class, EmptyStore.class})
public abstract class OnOldAndroid
{
    private static final long PATIENCE_MS = 60_000L;
    /** The rows a chat loads at once, or more. */
    private static final int A_PAGE = 30;

    private final List<Throwable> threadsDied = Collections.synchronizedList(new ArrayList<>());
    private Thread.UncaughtExceptionHandler handlerBefore;
    private CaughtFaults caught;

    @Before
    public void setUp()
    {
        // On a phone the app's own handler closes it; here a thread that dies fails the test.
        handlerBefore = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, died) -> threadsDied.add(died));
        caught = new CaughtFaults(System.err);
        System.setErr(caught);
    }

    @After
    public void tearDown()
    {
        Thread.setDefaultUncaughtExceptionHandler(handlerBefore);
        System.setErr(caught.before);
        for (final Throwable died : threadsDied)
        {
            throw new AssertionError("a thread of the app died", died);
        }
        for (final ShadowLog.LogItem item : ShadowLog.getLogs())
        {
            caught.look(Log.getStackTraceString(item.throwable));
        }
        assertEquals("caught by the app, but a fault", Collections.emptySet(), caught.found);
    }

    static Application app()
    {
        return RuntimeEnvironment.getApplication();
    }

    /** The app starts on a phone that speaks {@code phone}, in {@code chosen}, or as the phone does for null. */
    static void start(@Nullable final String chosen, final String phone)
    {
        assertFalse("another test ran in this process", OldAndroidApp.ran);
        OldAndroidApp.chosen = chosen;
        OldAndroidApp.phone = phone;
        final Locale wanted = chosen != null ? Locale.forLanguageTag(chosen) : LocaleList.forLanguageTags(phone).get(0);
        assertEquals("the app speaks", wanted.getLanguage(), languageOf(app()));
        OldAndroidProfile.open();
    }

    private static String languageOf(final Context context)
    {
        return context.getResources().getConfiguration().getLocales().get(0).getLanguage();
    }

    /** The main screen with each of its tabs, the chat with a contact, opened twice, and the chat of a group. */
    final void theChatsOpen()
    {
        final Screen main = new Screen(OldAndroidProfile.main(app()));
        main.await("the two chats in the list", () -> main.longestList() >= 2);
        OldAndroidProfile.eachTab(main.activity(), () -> {
            idle(400);
            main.draw();
        });
        main.eachRow();
        main.leaveAndComeBack();
        main.close();

        for (int time = 0; time < 2; time++)
        {
            final Screen chat = new Screen(OldAndroidProfile.chatWithContact(app()));
            chat.await("the messages of the contact",
                       () -> chat.longestList() >= OldAndroidProfile.CONTACT_MESSAGES);
            assertTrue("no file under way in the rows of the chat", chat.eachRow() > 0);
            chat.leaveAndComeBack();
            chat.close();
        }

        final Screen group = new Screen(OldAndroidProfile.chatOfGroup(app()));
        group.await("the messages of the group", () -> group.longestList() >= A_PAGE);
        group.eachRow();
        group.leaveAndComeBack();
        group.close();
    }

    /** Fails with every one that did, by its name. */
    static void none(final Map<String, Throwable> failed)
    {
        if (!failed.isEmpty())
        {
            final AssertionError all = new AssertionError("on API " + Build.VERSION.SDK_INT + ": " + failed);
            failed.values().forEach(all::addSuppressed);
            throw all;
        }
    }

    /** What the manifest names of our own: activities, services, receivers or providers. */
    static List<ComponentInfo> ours(final int kind) throws PackageManager.NameNotFoundException
    {
        final PackageInfo info = app().getPackageManager().getPackageInfo(app().getPackageName(), kind);
        final ComponentInfo[] all = kind == PackageManager.GET_ACTIVITIES ? info.activities
                                    : kind == PackageManager.GET_SERVICES ? info.services
                                      : kind == PackageManager.GET_RECEIVERS ? info.receivers : info.providers;
        final List<ComponentInfo> ours = new ArrayList<>();
        for (final ComponentInfo one : all)
        {
            if (one.name.startsWith("com.zoffcc.") || one.name.startsWith("org.khandaq."))
            {
                ours.add(one);
            }
        }
        assertTrue("nothing of ours in the manifest", !ours.isEmpty());
        return ours;
    }

    /** An empty intent, or what a screen cannot do without: the app opens it with nothing else. */
    static Intent intentOf(final String name) throws ClassNotFoundException
    {
        final Class<?> type = Class.forName(name);
        switch (type.getSimpleName())
        {
            case "GroupMessageListActivity":
                return OldAndroidProfile.chatOfGroup(app());
            case "ConferenceAudioActivity":
            case "ConferenceMessageListActivity":
                return new Intent(app(), type).putExtra("conf_id", "ab");
            case "ImageviewerActivity":
                return new Intent(app(), type).putExtra("image_filename", "/photo.jpg");
            case "CallingActivity":
                // A call that comes to a locked phone; Robolectric cannot unlock one that is open.
                Shadows.shadowOf((KeyguardManager) app().getSystemService(Context.KEYGUARD_SERVICE))
                       .setKeyguardLocked(true);
                return new Intent(app(), type);
            default:
                return new Intent(app(), type);
        }
    }

    /**
     * What the system does up to Android 11 at each change of the phone's configuration, its own code: the app's first
     * language goes into the default list of the process, in front of the phone's.
     */
    private static void systemTakesTheLanguage()
    {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R)
        {
            final Object thread = RuntimeEnvironment.getActivityThread();
            ReflectionHelpers.callInstanceMethod(
                    thread.getClass(), thread, "updateLocaleListFromAppContext",
                    ClassParameter.from(Context.class, app()),
                    ClassParameter.from(LocaleList.class, LocaleList.forLanguageTags(OldAndroidApp.phone)));
        }
    }

    /**
     * System.err while a test runs. The app catches much and goes on, and prints what it caught: most of it comes of
     * the native libraries that are not here, but a class or a method Android has only later is a fault all the same,
     * and so is an exception that comes from the row of a message.
     */
    private static final class CaughtFaults extends PrintStream
    {
        private static final Pattern MISSING = Pattern.compile(
                "[\\w.]*(?:NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError|NoSuchFieldError"
                + "|AbstractMethodError|RuntimeException: Stub!).*");
        final PrintStream before;
        final Set<String> found = Collections.synchronizedSet(new TreeSet<>());
        private volatile Object thrown;

        CaughtFaults(final PrintStream before)
        {
            super(before, true);
            this.before = before;
        }

        void look(final String printed)
        {
            final Matcher missing = MISSING.matcher(printed);
            while (missing.find())
            {
                found.add(missing.group());
            }
        }

        /** A stack trace comes this way, the exception first, then its frames one by one. */
        @Override
        public void println(final Object line)
        {
            if (line instanceof Throwable)
            {
                thrown = line;
            }
            else if (String.valueOf(line).contains("bindMessageList("))
            {
                found.add(thrown + " in a row" + line);
            }
            look(String.valueOf(line));
            super.println(line);
        }

        @Override
        public void println(final String line)
        {
            look(String.valueOf(line));
            super.println(line);
        }
    }

    static void idle(final long ms)
    {
        ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS);
    }

    /**
     * KHANDAQ (23.12.2026): what Air's list caught at a refresh, as the app logged it, or null. The list catches every
     * fault of its refresh and keeps the rows it showed (AirRepository, "refresh:EE:"), so an empty list told no more:
     * the_chats_open failed on every version with "its longest list has 0" while the database of the tests could not
     * read a term of the chat list (#2113). Now that fault is the failure.
     */
    @Nullable
    private static String listCaught()
    {
        for (final ShadowLog.LogItem item : ShadowLog.getLogs())
        {
            if (item.msg != null && item.msg.startsWith("refresh:EE:"))
            {
                return item.tag + " " + item.msg;
            }
        }
        return null;
    }

    /** A screen of the app as the system runs it, from its first moment to its last. */
    static final class Screen
    {
        private final ActivityController<? extends Activity> run;
        private final String name;

        Screen(final Intent intent)
        {
            this(intent, null);
        }

        /**
         * KHANDAQ (APP-15 level 5g): the same, the screen made again with what it kept of itself, {@code kept}, as
         * after a turn of the phone; null for a screen opened anew.
         */
        Screen(final Intent intent, @Nullable final Bundle kept)
        {
            systemTakesTheLanguage();
            CountedRemakes.asked = 0;
            try
            {
                final Class<? extends Activity> type =
                        Class.forName(intent.getComponent().getClassName()).asSubclass(Activity.class);
                name = type.getSimpleName();
                run = Robolectric.buildActivity(type, intent);
            }
            catch (ClassNotFoundException e)
            {
                throw new AssertionError(e);
            }
            run.create(kept).start().postCreate(kept).resume().visible();
            idle(100);
            assertEquals(name + " speaks", languageOf(app()), languageOf(activity()));
            buttonsCanBeSeen();
            stays();
        }

        Activity activity()
        {
            return run.get();
        }

        private View decor()
        {
            return activity().getWindow().getDecorView();
        }

        /** The buttons of the navigation bar are dark on a light bar and light on a dark one. */
        private void buttonsCanBeSeen()
        {
            final Window window = activity().getWindow();
            // The theme sets the old flag up to Android 11, the app's own code (androidx) that one or the new one.
            final boolean dark = (decor().getSystemUiVisibility() & View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR) != 0
                                 || WindowCompat.getInsetsController(window, decor()).isAppearanceLightNavigationBars();
            assertEquals(name + ", dark buttons on " + Integer.toHexString(window.getNavigationBarColor()),
                         ColorUtils.calculateLuminance(window.getNavigationBarColor()) > 0.5, dark);
        }

        /** Nothing about the look or the language moved, so the screen has no reason to be made again. */
        private void stays()
        {
            assertEquals(name + " asks to be made again", 0, CountedRemakes.asked);
        }

        /** Runs the app until {@code held}: its threads are its own, so this waits for them in real time. */
        void await(final String what, final BooleanSupplier held)
        {
            final long since = System.currentTimeMillis();
            while (!held.getAsBoolean())
            {
                final String caught = listCaught();
                if (caught != null)
                {
                    fail(name + " never held " + what + ": " + caught);
                }
                if (System.currentTimeMillis() - since > PATIENCE_MS)
                {
                    fail(name + " never held " + what + "; its longest list has " + longestList());
                }
                idle(100);
                sleep(20);
            }
            stays();
        }

        private void sleep(final long ms)
        {
            try
            {
                Thread.sleep(ms);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        }

        void draw()
        {
            draw(decor());
        }

        private void draw(final View view)
        {
            view.draw(new Canvas(Bitmap.createBitmap(Math.max(1, view.getWidth()), Math.max(1, view.getHeight()),
                                                     Bitmap.Config.ARGB_8888)));
        }

        private List<RecyclerView> lists()
        {
            final List<RecyclerView> lists = new ArrayList<>();
            addLists(decor(), lists);
            return lists;
        }

        private void addLists(final View view, final List<RecyclerView> lists)
        {
            if (view instanceof RecyclerView && view.isShown() && ((RecyclerView) view).getAdapter() != null)
            {
                lists.add((RecyclerView) view);
            }
            else if (view instanceof ViewGroup)
            {
                for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
                {
                    addLists(((ViewGroup) view).getChildAt(i), lists);
                }
            }
        }

        int longestList()
        {
            int most = 0;
            for (final RecyclerView list : lists())
            {
                most = Math.max(most, list.getAdapter().getItemCount());
            }
            return most;
        }

        /** Each row of each list, bound, laid out and drawn; how many of them showed a file under way. */
        int eachRow()
        {
            int underWay = 0;
            for (final RecyclerView list : lists())
            {
                for (int row = 0; row < list.getAdapter().getItemCount(); row++)
                {
                    list.scrollToPosition(row);
                    idle(50);
                    assertTrue(name + " shows no row " + row, list.getChildCount() > 0);
                    for (int i = 0; i < list.getChildCount(); i++)
                    {
                        underWay += OldAndroidProfile.isUnderWay(list.getChildAt(i)) ? 1 : 0;
                    }
                }
                draw(list);
            }
            stays();
            return underWay;
        }

        void leaveAndComeBack()
        {
            run.pause().stop().restart().resume();
            idle(500);
            stays();
        }

        /**
         * KHANDAQ (APP-15 level 6): the screen left and back as leaveAndComeBack, with no time passing after it:
         * what it draws as it comes back is read before its next frame.
         */
        void leaveAndComeBackAtOnce()
        {
            run.pause().stop().restart().resume();
            stays();
        }

        /**
         * KHANDAQ (APP-15 level 6): {@code intent} given to the screen on top as the system gives a screen of a single
         * top its intent: paused, the intent, resumed; with no time passing after it.
         */
        void newIntent(final Intent intent)
        {
            run.pause();
            run.newIntent(intent);
            run.resume();
            stays();
        }

        void close()
        {
            run.pause().stop().destroy();
            idle(500);
        }
    }
}
