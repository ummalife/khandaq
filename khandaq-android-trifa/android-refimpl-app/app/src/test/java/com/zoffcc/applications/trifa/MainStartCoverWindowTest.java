package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (19.12.2026): the start's waiting picture of the main screen (main_start_cover, splash_bg) stood inside the
 * root's insets (fitsSystemWindows), under the status bar, its tile 12dp under the tile of the launch screens and of
 * the sign-in's launch cover, so it jumped as the main screen came. It covers the whole window now, as they do.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MainStartCoverWindowTest
{
    @Test
    public void the_waiting_picture_covers_the_whole_window_over_the_page()
    {
        final Activity screen = Robolectric.buildActivity(Activity.class).create().get();
        final FrameLayout root = new FrameLayout(screen);
        root.setFitsSystemWindows(true);
        final View page = new View(screen);
        final View cover = new View(screen);
        cover.setId(R.id.main_start_cover);
        root.addView(page);
        root.addView(cover);
        screen.setContentView(root);

        MainActivity.coverWholeWindow(screen);

        final ViewGroup window = (ViewGroup) screen.getWindow().getDecorView();
        assertSame(window, cover.getParent());
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, cover.getLayoutParams().width);
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, cover.getLayoutParams().height);
        assertSame("over everything the window holds", cover, window.getChildAt(window.getChildCount() - 1));
        assertEquals(1, root.getChildCount());
        // It is still found as before, so setting up the main screen takes it away (hideStartCover).
        assertSame(cover, screen.findViewById(R.id.main_start_cover));
        // Once: a second call leaves it where it is.
        MainActivity.coverWholeWindow(screen);
        assertSame(window, cover.getParent());
        assertTrue(window.indexOfChild(cover) >= 0);
    }

    @Test
    public void the_main_screen_moves_it_before_anything_is_laid_over_the_window()
    {
        final String source = ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/MainActivity.java");
        final int content = source.indexOf("setContentView(R.layout.activity_main);");
        final int move = source.indexOf("coverWholeWindow(this);");
        final int snapshot = source.indexOf("ThemeTransitionHelper.scheduleCrossfadeAfterCreate(this);");
        assertTrue(content > 0 && move > content && snapshot > move);
    }
}
