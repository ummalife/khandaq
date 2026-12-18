package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (tester, Khandaq Testers 19.12.2026, 0.2.113; the owner's lock of 16.12: dark, no photo and no name): after
 * the code of the lock of level 2 the sign-in page stood about a second with the profile's tile and name over "Opening
 * the profile" (video: from 2.49 to 4.21 s, 1 s of it whole), and so did a profile that opens by itself. Then (#1858)
 * the app's tile under the header "Log in", which jumped from the middle of the launch screen to the top and back.
 * Now, as iOS's placeholder (#1844), the page is the launch screen while the key is read and the profile opens: the
 * app's tile at 120dp in the middle of the whole window, on its ground (the lock's with the lock on), no header, the
 * spinner under the tile only after a second, named "Opening the profile"; its window names no profile.
 */
public class SignInOpeningTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void the_opening_page_is_the_launch_screen_and_shows_no_profile()
    {
        final String page = ChatPinsTest.read(JAVA + "CheckPasswordActivity.java");
        final String opening = ChatPinsTest.bare(ChatPinsTest.body(page, "private void showOpening()"));
        assertEquals("{opening=true;busy=true;titleWindow(getString(R.string.air_signin_opening));showLaunchCover();}",
                     opening);
        final String cover = ChatPinsTest.bare(ChatPinsTest.body(page, "private void showLaunchCover()"));
        assertTrue(cover, cover.contains("cover.setBackgroundResource(lock?R.drawable.splash_bg_lock:R.drawable.splash_bg);"));
        assertTrue("the whole window, where the launcher's window has its tile",
                   cover.contains("((ViewGroup)window.getDecorView()).addView(cover,"));
        assertTrue("no header: the page under it is hidden", cover.contains("page.setVisibility(View.INVISIBLE);"));
        assertTrue(cover.contains("finalbooleanlock=AppLockHelper.isEnabled(this)&&AppLockHelper.hasPin(this);"));
        for (final String profile : new String[]{"addPortrait(", "loadProfileName(", "windowTitle(", "profileName",
                                                 "MainBar"})
        {
            assertFalse(profile, opening.contains(profile) || cover.contains(profile));
        }
        // The spinner under the tile, 28 below it as on iOS, after a second, named for TalkBack.
        final String spinner = ChatPinsTest.bare(page.substring(page.indexOf("private final Runnable showSpinner")));
        assertTrue(spinner.contains("spinner.setContentDescription(getString(R.string.air_signin_opening));"));
        assertTrue(spinner.contains("spinner.setTranslationY(res.getDimensionPixelSize(R.dimen.air_launch_tile)/2f"
                                    + "+res.getDimensionPixelSize(R.dimen.kq_space_28)+side/2f);"));
        assertTrue(ChatPinsTest.bare(page).contains("privatestaticfinallongLAUNCH_SPINNER_MS=1000L;"));
        // The main screen comes over it at once, with its waiting picture, the same launch screen.
        final String unlock = ChatPinsTest.bare(ChatPinsTest.body(page, "private void finishUnlock("));
        assertTrue(unlock, unlock.contains("showOpening();"));
        assertTrue(unlock.contains("startActivity(main_act);finish();overridePendingTransition(0,0);"));
    }

    /** The two pictures are the launch screens': the tile at the same size in the middle, on their grounds. */
    @Test
    public void the_cover_is_the_launch_screen_with_and_without_the_lock()
    {
        final String lock = ChatPinsTest.read(RES + "drawable/splash_bg_lock.xml");
        // The PIN lock's ground (lock-top), the token of SplashTheme.Lock's launch_bg_lock.
        assertTrue(lock.contains("<solid android:color=\"?attr/kqLockTop\" />"));
        assertTrue(lock.contains("android:drawable=\"@drawable/launch_tile_night\""));
        final String open = ChatPinsTest.read(RES + "drawable/splash_bg.xml");
        for (final String bg : new String[]{lock, open})
        {
            assertTrue(bg.contains("android:width=\"120dp\""));
            assertTrue(bg.contains("android:height=\"120dp\""));
            assertTrue(bg.contains("android:gravity=\"center\""));
        }
        assertTrue(ChatPinsTest.read(RES + "values/air_dimens.xml").contains(
                "<dimen name=\"air_launch_tile\">120dp</dimen>"));
        final String styles = ChatPinsTest.read(RES + "values/styles.xml");
        assertTrue(styles.contains("<item name=\"android:windowBackground\">@color/launch_bg_lock</item>"));
        assertTrue(styles.contains("<item name=\"android:windowSplashScreenAnimatedIcon\" tools:targetApi=\"31\">"
                                   + "@drawable/launch_splash_icon_night</item>"));
    }

    /** Both ways a profile opens without its password come to it; the page that asks takes it away. */
    @Test
    public void the_ways_into_the_launch_screen_and_out_of_it()
    {
        final String page = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "CheckPasswordActivity.java"));
        assertTrue(page.contains("finishUnlock(PREF__DB_secrect_key__user_hash);"));
        assertTrue(page.contains("Log.i(TAG,\"auto_generated_password:true\");finishUnlock(key);"));
        final String read = ChatPinsTest.body(page, "privatevoidkeyRead(@NullablefinalKeyReadread)");
        final int out = read.indexOf("hideLaunchCover();");
        assertTrue("the lock of level 2 and a profile that opens by itself keep it",
                   out > read.indexOf("startActivityForResult(open,REQ_OPEN_LEVEL_TWO);return;")
                   && out > read.indexOf("finishUnlock(key);return;"));
        assertTrue("the password, Log in without one, or why it did not open, without it",
                   out < read.indexOf("finalbooleanneedsPassword=") && out < read.indexOf("addPortrait(name);"));
        final String done = ChatPinsTest.body(page, "privatevoidhideLaunchCover()");
        assertTrue(done.contains("page.setVisibility(View.VISIBLE);"));
        assertTrue(done.contains("window.setStatusBarColor(pageStatusBar);"));
        assertTrue(done.contains("bars.setAppearanceLightStatusBars(pageLightBars);"));
    }
}
