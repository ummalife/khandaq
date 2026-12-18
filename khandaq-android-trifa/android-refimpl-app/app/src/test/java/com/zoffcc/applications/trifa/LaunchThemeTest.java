package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Build;
import android.preference.PreferenceManager;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.fakes.RoboSplashScreen;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.util.ReflectionHelpers;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #108): the system draws the launch screen in the theme chosen in the app, where it can (Android 12 and
 * later). The screen itself is the system's, so what is tested is what the system is told and when, the two themes it is
 * given (their files, since the app's resources are not loaded in the unit tests) and the places that tell it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class, shadows = {LaunchThemeTest.Screen.class})
public class LaunchThemeTest
{
    private static final String RES = "src/main/res/";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private Activity activity;
    private SharedPreferences prefs;

    @Before
    public void setUp()
    {
        Screen.told.clear();
        Screen.refuses = false;
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        prefs = PreferenceManager.getDefaultSharedPreferences(activity);
    }

    // ---- what the system is told ----

    @Test
    public void a_choice_has_the_launch_screen_of_its_theme()
    {
        assertEquals("as in the system", Resources.ID_NULL, LaunchTheme.styleOf("0"));
        assertEquals("dark", R.style.SplashTheme_Dark, LaunchTheme.styleOf("1"));
        assertEquals("light", R.style.SplashTheme_Light, LaunchTheme.styleOf("2"));
        // MainApplication.applyDarkModeFromPref reads whatever else is stored as light.
        assertEquals(R.style.SplashTheme_Light, LaunchTheme.styleOf("3"));
    }

    @Test
    public void the_system_is_told_of_each_change_once()
    {
        LaunchTheme.tell(activity, "1");
        LaunchTheme.tell(activity, "1");
        LaunchTheme.tell(activity, "2");
        LaunchTheme.tell(activity, "0");
        LaunchTheme.tell(activity, "0");
        assertEquals(Arrays.asList(R.style.SplashTheme_Dark, R.style.SplashTheme_Light, Resources.ID_NULL), Screen.told);
        assertEquals("0", prefs.getString(LaunchTheme.PREF_TOLD, null));
    }

    /** The data of the app was cleared, and the system may still keep a theme the app chose before that. */
    @Test
    public void the_first_start_gives_the_launch_screen_to_the_manifest()
    {
        LaunchTheme.tell(activity, "0");
        assertEquals(Collections.singletonList(Resources.ID_NULL), Screen.told);
    }

    @Test
    public void a_system_that_refuses_is_told_again_at_the_next_start()
    {
        Screen.refuses = true;
        LaunchTheme.tell(activity, "1");
        assertNull(prefs.getString(LaunchTheme.PREF_TOLD, null));
        Screen.refuses = false;
        LaunchTheme.tell(activity, "1");
        assertEquals(Collections.singletonList(R.style.SplashTheme_Dark), Screen.told);
        assertEquals("1", prefs.getString(LaunchTheme.PREF_TOLD, null));
    }

    @Test
    public void an_older_android_keeps_no_theme_and_is_told_nothing()
    {
        final int level = Build.VERSION.SDK_INT;
        ReflectionHelpers.setStaticField(Build.VERSION.class, "SDK_INT", Build.VERSION_CODES.R);
        try
        {
            LaunchTheme.tell(activity, "1");
        }
        finally
        {
            ReflectionHelpers.setStaticField(Build.VERSION.class, "SDK_INT", level);
        }
        assertTrue(Screen.told.isEmpty());
        assertFalse(prefs.contains(LaunchTheme.PREF_TOLD));
    }

    // ---- the two themes ----

    /**
     * The colours of the launch screen of each theme, under names that do not change with the phone's theme: the kit's
     * bg of that theme (launch, 18.12.2026), as the launch screen that follows the phone has it (kq_bg).
     */
    @Test
    public void the_launch_screens_have_the_grounds_of_their_themes() throws Exception
    {
        final String light = named("values", "kq_colors.xml", "color", "kq_bg").getTextContent().trim();
        final String dark = named("values-night", "kq_colors.xml", "color", "kq_bg").getTextContent().trim();
        assertEquals(light, colour("values", "launch_bg_light"));
        assertEquals(dark, colour("values", "launch_bg_dark"));
        assertTrue(BubbleTokens.read(RES + "drawable/splash_bg.xml").contains(
                "<solid android:color=\"?attr/kqBg\" />"));
        for (final File folder : new File(RES).listFiles((dir, name) -> name.startsWith("values-")))
        {
            final String other = folder.getName();
            assertNull(other, colour(other, "launch_bg_light"));
            assertNull(other, colour(other, "launch_bg_dark"));
            assertNull(other, style(other, "SplashTheme.Light"));
            assertNull(other, style(other, "SplashTheme.Dark"));
        }
    }

    @Test
    public void a_launch_screen_is_of_its_theme_whatever_the_phones_is() throws Exception
    {
        assertLaunchScreen("SplashTheme.Light", "@color/launch_bg_light", "true");
        assertLaunchScreen("SplashTheme.Dark", "@color/launch_bg_dark", "false");
    }

    private static void assertLaunchScreen(final String name, final String ground, final String darkIcons)
            throws Exception
    {
        final Element style = style("values", name);
        assertNotNull(name, style);
        // The rest is SplashTheme's, by the name's own first part.
        assertFalse(name, style.hasAttribute("parent"));
        assertEquals(name, ground, item(style, "android:windowBackground"));
        assertEquals(name, ground, item(style, "android:windowSplashScreenBackground"));
        assertEquals(name, ground, item(style, "android:statusBarColor"));
        assertEquals(name, darkIcons, item(style, "android:windowLightStatusBar"));
    }

    /**
     * KHANDAQ (launch, 18.12.2026): the app's tile in the middle of every launch screen, Pine on light and Night on dark
     * and on the lock's ground, at 120dp in the 288dp of an icon without a ground, so the circle of 192dp Android 12
     * and later cut it with leaves its corners whole; older Android and the main screen's waiting picture show the same
     * tile at the same size (splash_bg).
     */
    @Test
    public void the_launch_screens_show_the_tile_whole() throws Exception
    {
        final Element splash = style("values", "SplashTheme");
        assertEquals("?attr/kqBg", item(splash, "android:windowSplashScreenBackground"));
        assertEquals("@drawable/launch_splash_icon", item(splash, "android:windowSplashScreenAnimatedIcon"));
        assertEquals("@drawable/launch_splash_icon_pine", item(style("values", "SplashTheme.Light"),
                                                                "android:windowSplashScreenAnimatedIcon"));
        assertEquals("@drawable/launch_splash_icon_night", item(style("values", "SplashTheme.Dark"),
                                                                 "android:windowSplashScreenAnimatedIcon"));
        assertEquals("@drawable/launch_splash_icon_night", item(style("values", "SplashTheme.Lock"),
                                                                 "android:windowSplashScreenAnimatedIcon"));
        final String[][] icons = {{"launch_splash_icon", "@drawable/launch_tile"},
                                  {"launch_splash_icon_pine", "@drawable/launch_tile_pine"},
                                  {"launch_splash_icon_night", "@drawable/launch_tile_night"}};
        for (final String[] icon : icons)
        {
            final String xml = BubbleTokens.read(RES + "drawable/" + icon[0] + ".xml");
            assertTrue(icon[0], xml.contains("android:width=\"288dp\""));
            assertTrue(icon[0], xml.contains("android:drawable=\"" + icon[1] + "\""));
            assertTrue(icon[0], xml.contains("android:width=\"120dp\""));
            // The tile's diagonal inside the circle.
            assertTrue(icon[0], Math.sqrt(2) * 120 <= 192);
        }
        final String bg = BubbleTokens.read(RES + "drawable/splash_bg.xml");
        assertTrue(bg.contains("android:drawable=\"@drawable/launch_tile\""));
        assertTrue(bg.contains("android:width=\"120dp\""));
        assertTrue(BubbleTokens.read(RES + "drawable/launch_tile.xml").contains("@drawable/launch_tile_pine"));
        assertTrue(BubbleTokens.read(RES + "drawable-night/launch_tile.xml").contains("@drawable/launch_tile_night"));
        assertTrue(new File(RES + "drawable-nodpi/launch_tile_pine.png").isFile());
        assertTrue(new File(RES + "drawable-nodpi/launch_tile_night.png").isFile());
    }

    /** The system keeps the theme it was told by its name: resource shrinking, which is off, is told to leave them. */
    @Test
    public void the_launch_screens_are_kept_by_their_names() throws Exception
    {
        final String kept = parsed(RES + "raw/keep.xml").getDocumentElement().getAttribute("tools:keep");
        assertTrue(kept, kept.startsWith("@style/") && kept.endsWith("*") && !kept.contains(",") && !kept.contains("."));
        final String start = kept.substring("@style/".length(), kept.length() - 1);
        for (final String name : new String[]{"SplashTheme.Light", "SplashTheme.Dark"})
        {
            assertNotNull(name, style("values", name));
            // As the shrinker knows it.
            assertTrue(name, name.replace('.', '_').startsWith(start));
        }
    }

    // ---- who tells the system ----

    /**
     * KHANDAQ (task 16, stage 2): the theme is the profile's, and the launch screen comes before a profile opens: it
     * follows the system (design/DESIGN.md, "Before a profile is open"). A theme told before is taken back once.
     */
    @Test
    public void a_theme_told_before_is_taken_back_once()
    {
        prefs.edit().putString(LaunchTheme.PREF_TOLD, "1").commit();
        LaunchTheme.followSystem(activity);
        LaunchTheme.followSystem(activity);
        assertEquals(Collections.singletonList(Resources.ID_NULL), Screen.told);
        assertEquals("0", prefs.getString(LaunchTheme.PREF_TOLD, null));
    }

    @Test
    public void the_launch_screen_follows_the_system_and_a_choice_tells_it_nothing() throws Exception
    {
        assertFalse(code("ThemeTransitionHelper.java").contains("LaunchTheme."));
        // The system looks the activity up, which an activity that is not created yet may not survive: once resumed.
        final String main = bare(body(code("MainActivity.java"), "protected void onResume()"));
        // KHANDAQ (task 18): the lock's ground while the lock is on, the system's otherwise (forLock).
        assertBefore(main, "super.onResume();",
                     "LaunchTheme.forLock(this,AppLockHelper.isEnabled(this)&&AppLockHelper.hasPin(this));");
        assertFalse(main.contains("LaunchTheme.tell("));
    }

    /**
     * KHANDAQ (task 18; docs/DESIGN-spaces.md 3.3, 7.1): with the lock on, the launch screen is the lock's ground, so
     * the first frame of a start, and of the restart of a switch of space, is the lock's; without it, the system's.
     */
    @Test
    public void with_the_lock_on_the_launch_screen_is_the_lock_s_ground() throws Exception
    {
        assertEquals(R.style.SplashTheme_Lock, LaunchTheme.styleOf(LaunchTheme.LOCK));
        LaunchTheme.forLock(activity, true);
        LaunchTheme.forLock(activity, true);
        LaunchTheme.forLock(activity, false);
        assertEquals(Arrays.asList(R.style.SplashTheme_Lock, Resources.ID_NULL), Screen.told);
        assertEquals(named("values", "kq_colors.xml", "color", "kq_lock_top").getTextContent().trim(),
                     colour("values", "launch_bg_lock"));
        assertEquals("@color/launch_bg_lock", item(style("values", "SplashTheme.Lock"), "android:windowSplashScreenBackground"));
        assertEquals("@color/launch_bg_lock", item(style("values", "SplashTheme.Lock"), "android:windowBackground"));
    }

    /** KHANDAQ (task 18): the start screen's window, between the launch screen and the lock, is the lock's ground too. */
    @Test
    public void with_the_lock_on_the_start_screen_s_window_is_the_lock_s_ground() throws Exception
    {
        final Themed window = new Themed();
        LaunchTheme.startWindow(window, false);
        assertEquals("without the lock, the manifest's", 0, window.theme);
        LaunchTheme.startWindow(window, true);
        assertEquals(R.style.SplashTheme_Lock, window.theme);
        final String start = bare(body(code("StartMainActivityWrapper.java"), "protected void onCreate("));
        assertBefore(start, "LaunchTheme.startWindow(this,AppLockHelper.isEnabled(this)&&AppLockHelper.hasPin(this));",
                     "super.onCreate(savedInstanceState);");
    }

    /**
     * The system keeps a theme it was told through an update of the app (seen on Android 13: package-restrictions.xml
     * keeps splash-screen-theme over pm install -r), so this build finds there the theme a build before it told:
     * 0.2.101 and earlier told the app's theme ("0", "1", "2") and never the lock's ground. The first resumed screen of
     * this build tells its own, once, whatever the build before stored.
     */
    @Test
    public void a_theme_told_by_a_build_before_is_replaced_once_at_the_first_start()
    {
        for (final String before : new String[]{null, "0", "1", "2"})
        {
            for (final boolean lockOn : new boolean[]{true, false})
            {
                Screen.told.clear();
                if (before == null)
                {
                    prefs.edit().remove(LaunchTheme.PREF_TOLD).commit();
                }
                else
                {
                    prefs.edit().putString(LaunchTheme.PREF_TOLD, before).commit();
                }
                LaunchTheme.forLock(activity, lockOn);
                LaunchTheme.forLock(activity, lockOn);
                final String name = "told before " + before + ", lock " + lockOn;
                if (lockOn)
                {
                    assertEquals(name, Collections.singletonList(R.style.SplashTheme_Lock), Screen.told);
                }
                else if ("0".equals(before))
                {
                    assertTrue(name, Screen.told.isEmpty());
                }
                else
                {
                    assertEquals(name, Collections.singletonList(Resources.ID_NULL), Screen.told);
                }
                assertEquals(name, lockOn ? LaunchTheme.LOCK : "0", prefs.getString(LaunchTheme.PREF_TOLD, null));
            }
        }
    }

    /**
     * KHANDAQ (09.12.2026): the first screen of every start tells the system, so a start that stops at the lock or the
     * sign-in page leaves the right launch screen for the next one (before, only the chat list told it: after an update
     * from 0.2.101 the lock was drawn after a light launch screen until the PIN was entered). Once resumed, as the chat
     * list: the system looks the activity up, and a lookup that fails tells nothing yet records the choice as told.
     */
    @Test
    public void the_start_screen_tells_the_system_once_resumed() throws Exception
    {
        final String start = code("StartMainActivityWrapper.java");
        final String resumed = bare(body(start, "protected void onResume()"));
        assertBefore(resumed, "super.onResume();",
                     "LaunchTheme.forLock(this,AppLockHelper.isEnabled(this)&&AppLockHelper.hasPin(this));");
        final String created = bare(body(start, "protected void onCreate("));
        assertFalse(created.contains("LaunchTheme.forLock("));
        assertFalse(created.contains("LaunchTheme.tell("));
        assertFalse(created.contains("LaunchTheme.followSystem("));
        // The chat list still tells it: the lock turned on or off in Settings is told on the way back to it.
        final String main = bare(body(code("MainActivity.java"), "protected void onResume()"));
        assertTrue(main.contains("LaunchTheme.forLock(this,AppLockHelper.isEnabled(this)&&AppLockHelper.hasPin(this));"));
    }

    /** The screen of a first launch, and of an Android that keeps no theme. */
    @Test
    public void the_manifest_still_has_the_launch_theme_that_follows_the_phone() throws Exception
    {
        final NodeList activities = parsed("src/main/AndroidManifest.xml").getElementsByTagName("activity");
        for (int i = 0; i < activities.getLength(); i++)
        {
            final Element found = (Element) activities.item(i);
            if (found.getAttribute("android:name").endsWith(".StartMainActivityWrapper"))
            {
                assertEquals("@style/SplashTheme", found.getAttribute("android:theme"));
                return;
            }
        }
        throw new AssertionError("no launcher activity");
    }

    // ---- helpers ----

    /**
     * The activity with the launch screen of the system: the themes it is told. Robolectric's own activity gives a fake
     * screen that keeps the last theme only and never refuses.
     */
    @Implements(value = Activity.class, looseSignatures = true)
    public static class Screen extends ShadowActivity
    {
        static final List<Integer> told = new ArrayList<>();
        static boolean refuses = false;

        private final RoboSplashScreen screen = new RoboSplashScreen()
        {
            @Override
            public void setSplashScreenTheme(final int themeId)
            {
                if (refuses)
                {
                    throw new SecurityException("refused");
                }
                told.add(themeId);
                super.setSplashScreenTheme(themeId);
            }
        };

        @Override
        @Implementation(minSdk = Build.VERSION_CODES.S)
        protected synchronized Object getSplashScreen()
        {
            return screen;
        }
    }

    private static Document parsed(final String path) throws Exception
    {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new File(path));
    }

    private static Element named(final String folder, final String file, final String tag, final String name)
            throws Exception
    {
        final File at = new File(RES + folder + "/" + file);
        if (!at.isFile())
        {
            return null;
        }
        final NodeList found = parsed(at.getPath()).getElementsByTagName(tag);
        for (int i = 0; i < found.getLength(); i++)
        {
            if (name.equals(((Element) found.item(i)).getAttribute("name")))
            {
                return (Element) found.item(i);
            }
        }
        return null;
    }

    /** An activity that keeps the theme it is given (the tests have no resources of the app to apply it with). */
    private static final class Themed extends Activity
    {
        int theme;

        @Override
        public void setTheme(final int resid)
        {
            theme = resid;
        }
    }

    private static String colour(final String folder, final String name) throws Exception
    {
        final Element found = named(folder, "colors.xml", "color", name);
        return found == null ? null : found.getTextContent().trim();
    }

    private static Element style(final String folder, final String name) throws Exception
    {
        return named(folder, "styles.xml", "style", name);
    }

    private static String item(final Element style, final String name)
    {
        final NodeList items = style.getElementsByTagName("item");
        for (int i = 0; i < items.getLength(); i++)
        {
            if (name.equals(((Element) items.item(i)).getAttribute("name")))
            {
                return items.item(i).getTextContent().trim();
            }
        }
        return null;
    }

    private static String code(final String name) throws IOException
    {
        return AntispamOnRequestTest.code(new String(Files.readAllBytes(new File(JAVA + name).toPath()),
                                                     StandardCharsets.UTF_8));
    }

    private static String bare(final String text)
    {
        return PowerWiringTest.bare(text);
    }

    private static String body(final String text, final String head)
    {
        return PowerWiringTest.body(text, head);
    }

    private static void assertBefore(final String text, final String first, final String then)
    {
        final int at = text.indexOf(first);
        assertTrue(first + " not found", at >= 0);
        assertTrue(then + " not found after " + first, text.indexOf(then, at + first.length()) >= 0);
    }
}
