package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The Screens rule (APP-13 level 1): after the test every screen it built is closed, the last built first, from the
 * state the test left it in, and a list on a screen leaves its window with it. A screen that fails as it closes leaves
 * no other open, and its failure is the test's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ScreensTest
{
    /** A screen that writes its name down as it is destroyed, and then fails if it is told to. */
    public static class Named extends Activity
    {
        static final List<String> DESTROYED = new ArrayList<>();

        @Override
        protected void onDestroy()
        {
            super.onDestroy();
            final String name = getIntent().getStringExtra("name");
            DESTROYED.add(name);
            if (getIntent().getBooleanExtra("fails", false))
            {
                throw new IllegalStateException(name);
            }
        }
    }

    @Before
    public void setUp()
    {
        Named.DESTROYED.clear();
    }

    @Test
    public void every_screen_is_closed_after_the_test_the_last_built_first_from_where_the_test_left_it()
    {
        final Screens screens = new Screens();
        final ActivityController<Named> shown = screens.build(Named.class, named("shown")).setup();
        final ActivityController<Named> made = screens.build(Named.class, named("made")).create();
        final ActivityController<Named> stopped = screens.build(Named.class, named("stopped")).setup().pause().stop();
        final ActivityController<Named> built = screens.build(Named.class, named("built"));
        screens.build(Named.class, named("gone")).setup().pause().stop().destroy();
        assertEquals(List.of("gone"), Named.DESTROYED);

        screens.after();

        assertEquals("the last first; one its test destroyed is not destroyed again, one never made is not made",
                     List.of("gone", "stopped", "made", "shown"), Named.DESTROYED);
        assertTrue(shown.get().isDestroyed());
        assertTrue(made.get().isDestroyed());
        assertTrue(stopped.get().isDestroyed());
        assertFalse(built.get().isDestroyed());
    }

    @Test
    public void a_list_on_a_screen_leaves_its_window_with_it()
    {
        final Screens screens = new Screens();
        final Activity screen = screens.build(Activity.class).setup().get();
        final RecyclerView list = new RecyclerView(screen);
        screen.setContentView(list);
        assertTrue(list.isAttachedToWindow());

        screens.after();

        assertFalse("a list attached to a window is held by the GapWorker of its thread", list.isAttachedToWindow());
    }

    @Test
    public void a_screen_that_fails_as_it_closes_leaves_none_open_and_its_failure_is_the_test_s()
    {
        final Screens screens = new Screens();
        final ActivityController<Named> first = screens.build(Named.class, named("first")).setup();
        screens.build(Named.class, named("second").putExtra("fails", true)).setup();
        screens.build(Named.class, named("third").putExtra("fails", true)).setup();
        try
        {
            screens.after();
            fail("the failures of closing were swallowed");
        }
        catch (IllegalStateException e)
        {
            assertEquals("the first to fail, the last built", "third", e.getMessage());
            assertEquals("the one after it, kept in it", 1, e.getSuppressed().length);
            assertEquals("second", e.getSuppressed()[0].getMessage());
        }
        assertEquals(List.of("third", "second", "first"), Named.DESTROYED);
        assertTrue(first.get().isDestroyed());
    }

    private static Intent named(final String name)
    {
        return new Intent(ApplicationProvider.getApplicationContext(), Named.class).putExtra("name", name);
    }
}
