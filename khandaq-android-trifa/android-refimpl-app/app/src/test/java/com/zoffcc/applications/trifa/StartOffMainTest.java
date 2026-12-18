package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (04.12.2026): the start screens called the Android Keystore and read the profile's files on the main thread
 * at every start (StartMainActivityWrapper.proceedStartup, CheckPasswordActivity.onCreate), which on a busy device kept
 * it past the start of the app. That work runs on a thread now (OffMainStart), and its answer comes back on the main
 * thread only to a screen that still stands: one finished or destroyed meanwhile (Back, a rotation) does not get it.
 * The sign-in page stays bare until then, and says that the profile opens, to TalkBack too.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class StartOffMainTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Before
    public void aFreshApp()
    {
        final SharedPreferences prefs =
                PreferenceManager.getDefaultSharedPreferences(ApplicationProvider.getApplicationContext());
        prefs.edit().clear().commit();
    }

    @Test
    public void the_work_runs_off_the_main_thread_and_its_answer_comes_on_it() throws Exception
    {
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).create().start();
        final AtomicReference<Thread> worked = new AtomicReference<>();
        final AtomicReference<Thread> answered = new AtomicReference<>();
        final AtomicReference<String> result = new AtomicReference<>();
        OffMainStart.run(screen.get(), "kq-test", () -> {
            worked.set(Thread.currentThread());
            return "the key";
        }, (still, read) -> {
            answered.set(Thread.currentThread());
            result.set(read);
        });
        settle(() -> result.get() != null);

        assertNotSame(Looper.getMainLooper().getThread(), worked.get());
        assertSame(Looper.getMainLooper().getThread(), answered.get());
        assertEquals("the key", result.get());
    }

    @Test
    public void a_screen_finished_before_the_answer_does_not_get_it() throws Exception
    {
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).create().start();
        final CountDownLatch go = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<Boolean> answered = new AtomicReference<>(false);
        OffMainStart.run(screen.get(), "kq-test", () -> {
            go.await(10, TimeUnit.SECONDS);
            done.countDown();
            return "the key";
        }, (still, read) -> answered.set(true));
        // Back, before the key is read.
        screen.get().finish();
        go.countDown();
        assertTrue(done.await(10, TimeUnit.SECONDS));
        idleFor(200);

        assertFalse(answered.get());
    }

    @Test
    public void a_screen_destroyed_before_the_answer_does_not_get_it() throws Exception
    {
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).create().start();
        final CountDownLatch go = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<Boolean> answered = new AtomicReference<>(false);
        OffMainStart.run(screen.get(), "kq-test", () -> {
            go.await(10, TimeUnit.SECONDS);
            done.countDown();
            return "the key";
        }, (still, read) -> answered.set(true));
        // A rotation: this screen goes, another one reads again.
        screen.pause().stop().destroy();
        go.countDown();
        assertTrue(done.await(10, TimeUnit.SECONDS));
        idleFor(200);

        assertFalse(answered.get());
    }

    @Test
    public void work_that_throws_answers_null() throws Exception
    {
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).create().start();
        final AtomicReference<Boolean> answered = new AtomicReference<>(false);
        final AtomicReference<String> result = new AtomicReference<>("not yet");
        OffMainStart.<Activity, String>run(screen.get(), "kq-test", () -> {
            throw new IllegalStateException("keystore");
        }, (still, read) -> {
            answered.set(true);
            result.set(read);
        });
        settle(answered::get);

        assertNull(result.get());
    }

    @Test
    public void the_first_start_goes_to_the_first_launch_and_a_profile_to_the_sign_in()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        assertSame(AirFirstLaunchActivity.class, StartMainActivityWrapper.route(context));
        PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean("PW_SET_SCREEN_DONE", true).commit();
        assertSame(CheckPasswordActivity.class, StartMainActivityWrapper.route(context));
    }

    @Test
    public void the_start_screens_read_the_key_off_the_main_thread()
    {
        final String start =
                bare(AntispamOnRequestTest.code(BubbleTokens.read(JAVA + "StartMainActivityWrapper.java")));
        final String proceed = body(start, "privatevoidproceedStartup()");
        assertTrue(proceed.contains("OffMainStart.run(this,\"kq-start-route\",()->route(app),"
                                    + "StartMainActivityWrapper::go);"));
        assertFalse(proceed.contains("DbSecretKeyStorage"));
        final String route = body(start, "staticClass<?>route(finalContextcontext)");
        assertTrue(route.contains("DbSecretKeyStorage.resolveDbSecretKey(context)"));
        assertTrue(route.contains("DbSecretKeyStorage.recoverInconsistentUnlockStateIfNeeded(context)"));

        final String signIn = bare(AntispamOnRequestTest.code(BubbleTokens.read(JAVA + "CheckPasswordActivity.java")));
        final String create = body(signIn, "protectedvoidonCreate(@NullablefinalBundlesavedInstanceState)");
        assertTrue(create.contains("showReading();finalContextapp=getApplicationContext();"
                                   + "OffMainStart.run(this,\"kq-signin-key\",()->KeyRead.of(app),"
                                   + "CheckPasswordActivity::keyRead);"));
        assertFalse(create.contains("DbSecretKeyStorage"));
        assertFalse(create.contains("AirProfileCheck"));
        final String read = body(signIn, "staticKeyReadof(finalContextcontext)");
        assertTrue(read.contains("DbSecretKeyStorage.loadAutoGeneratedKey(context)"));
        assertTrue(read.contains("DbSecretKeyStorage.resolveDbSecretKey(context)"));
        assertTrue(read.contains("AirProfileCheck.unreadable(databaseFile(context),saveFile(context))"));
    }

    /**
     * The sign-in page says that the profile opens while the key is read, to TalkBack at once (the window's title).
     * KHANDAQ (19.12.2026): as the launch screen (SignInOpeningTest), the spinner under the tile after a second, named;
     * the page that asks for the password takes the launch screen away.
     */
    @Test
    public void the_bare_sign_in_page_says_that_the_profile_opens()
    {
        final String signIn = bare(AntispamOnRequestTest.code(BubbleTokens.read(JAVA + "CheckPasswordActivity.java")));
        final String reading = body(signIn, "privatevoidshowReading()");
        assertTrue(reading, reading.equals("titleWindow(getString(R.string.air_signin_opening));showLaunchCover();"));
        assertTrue(body(signIn, "privatevoidshowLaunchCover()").contains(
                "main.postDelayed(showSpinner,LAUNCH_SPINNER_MS);"));
        assertTrue(signIn.contains("privatestaticfinallongLAUNCH_SPINNER_MS=1000L;"));
        assertTrue(signIn.contains("spinner.setContentDescription(getString(R.string.air_signin_opening));"));
        final String done = body(signIn, "privatevoidhideLaunchCover()");
        assertTrue(done.contains("main.removeCallbacks(showSpinner);"));
        assertTrue(done.contains("((ViewGroup)window.getDecorView()).removeView(launchCover);"));
        final String read = body(signIn, "privatevoidkeyRead(@NullablefinalKeyReadread)");
        assertTrue(read.indexOf("hideLaunchCover();") > read.indexOf("finishUnlock(key);return;"));
        assertTrue(read.indexOf("hideLaunchCover();") < read.indexOf("finalbooleanneedsPassword="));
    }

    /** Runs the main looper until done says so, or 10 s went by. */
    private static void settle(final java.util.function.BooleanSupplier done) throws InterruptedException
    {
        final long until = System.currentTimeMillis() + 10_000L;
        while (!done.getAsBoolean() && (System.currentTimeMillis() < until))
        {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static void idleFor(final long ms) throws InterruptedException
    {
        final long until = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < until)
        {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError(head + " has no end");
    }
}
