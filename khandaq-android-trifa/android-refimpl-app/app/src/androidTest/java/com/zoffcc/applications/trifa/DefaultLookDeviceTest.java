package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 56, PARITY APP-15 level 4): the look without a person's colours, as a build draws it, in pictures:
 * the main screen of a test profile on each of its tabs and a page with a closed header, by day and by night. The
 * pictures of two builds on one phone and one profile are compared pixel by pixel outside this class, so that "as
 * before" is a measure and not a word. They go into the app's files/default-look (MainScreenDevice.shot). Nothing
 * here uses what a level brings: the class runs on a build of master as on the level's.
 */
@RunWith(AndroidJUnit4.class)
public class DefaultLookDeviceTest
{
    private static final String FOLDER = "default-look";

    @Test
    public void the_main_screen_on_each_tab_and_a_page_by_day_and_by_night()
    {
        final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        assertNotNull("the main screen of the test profile", MainScreenDevice.open());
        try
        {
            for (final String choice : new String[]{ProfileAppearance.LIGHT, ProfileAppearance.DARK})
            {
                final String side = ProfileAppearance.LIGHT.equals(choice) ? "light" : "dark";
                final MainActivity main = madeIn(choice);
                final List<AirTabBar.Item> tabs = tabsOf(main);
                assertFalse("the tabs", tabs.isEmpty());
                for (final AirTabBar.Item tab : tabs)
                {
                    instrumentation.runOnMainSync(tab::performClick);
                    final String name = side + "-" + tab.tab.key;
                    assertNotNull(name, MainScreenDevice.shot(main, FOLDER, name));
                }
                instrumentation.runOnMainSync(tabs.get(0)::performClick);
                MainScreenDevice.settle();
                final Activity page = page(main);
                try
                {
                    assertNotNull(side + " a page", MainScreenDevice.shot(page, FOLDER, side + "-page"));
                }
                finally
                {
                    instrumentation.runOnMainSync(page::finish);
                    MainScreenDevice.settle();
                }
            }
        }
        finally
        {
            instrumentation.runOnMainSync(() -> ProfileAppearance.choose(ProfileAppearance.SYSTEM));
        }
    }

    /** The main screen made again in a mode, by the choice of Appearance: what it draws at its first start. */
    @NonNull
    static MainActivity madeIn(@NonNull final String choice)
    {
        final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> ProfileAppearance.choose(choice));
        MainScreenDevice.settle();
        final Activity before = MainScreenDevice.resumed();
        assertTrue("the main screen in front", before instanceof MainActivity);
        instrumentation.runOnMainSync(before::recreate);
        for (int i = 0; i < 40; i++)
        {
            MainScreenDevice.settle();
            final Activity now = MainScreenDevice.resumed();
            if (now instanceof MainActivity && now != before)
            {
                return (MainActivity) now;
            }
            SystemClock.sleep(250);
        }
        throw new AssertionError("the main screen was not made again");
    }

    /** The tabs of the main screen, in their order. */
    @NonNull
    static List<AirTabBar.Item> tabsOf(@NonNull final MainActivity main)
    {
        final List<AirTabBar.Item> items = new ArrayList<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            final AirTabBar bar = MainScreenDevice.firstOf(main.getWindow().getDecorView(), AirTabBar.class);
            if (bar != null)
            {
                for (int i = 0; i < bar.getChildCount(); i++)
                {
                    if (bar.getChildAt(i) instanceof AirTabBar.Item)
                    {
                        items.add((AirTabBar.Item) bar.getChildAt(i));
                    }
                }
            }
        });
        return items;
    }

    /** A page with a closed header (the sounds of Settings), opened over the main screen as Settings opens it. */
    @NonNull
    static Activity page(@NonNull final MainActivity main)
    {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(
                () -> main.startActivity(new Intent(main, AirSoundSetActivity.class)));
        final AtomicReference<Activity> shown = new AtomicReference<>();
        for (int i = 0; i < 40 && shown.get() == null; i++)
        {
            MainScreenDevice.settle();
            final Activity now = MainScreenDevice.resumed();
            if (now instanceof AirSoundSetActivity)
            {
                shown.set(now);
            }
        }
        assertNotNull("the page in front", shown.get());
        return shown.get();
    }
}
