package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 6): the refresh of a file entry under way on a real row
 * (EntryRefresh.of): drawn each second on screen; nothing while the row is detached or its window hidden; drawn again
 * at once when the list attaches it again without binding it, or when its window is shown again.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 34})
public class EntryRefreshOnScreenTest
{
    @Rule
    public final Screens screens = new Screens();

    private int drawn;
    private View row;

    private void draw()
    {
        drawn++;
        EntryRefresh.of(row).moving(this::draw);
    }

    @Test
    public void a_row_is_drawn_each_second_on_screen_only_and_at_once_when_back()
    {
        final Activity screen = screens.build(Activity.class).setup().get();
        final FrameLayout list = new FrameLayout(screen);
        screen.setContentView(list);
        row = BubbleRows.row(BubbleTokens.context(screen, 1f), 100);
        list.addView(row, new FrameLayout.LayoutParams(100, 100));
        // The window manager shows the window of the chat (Robolectric leaves it hidden).
        appVisible(screen, true);
        assertEquals(View.VISIBLE, row.getWindowVisibility());

        draw();
        assertSame("one a row", EntryRefresh.of(row), EntryRefresh.of(row));
        idle(999L);
        assertEquals(1, drawn);
        idle(1L);
        assertEquals(2, drawn);
        idle(3000L);
        assertEquals(5, drawn);

        // Scrolled away: the list detaches it.
        list.removeView(row);
        idle(10_000L);
        final int away = drawn;
        assertEquals("at most the look that found it away", 5, away);
        // Back from the list's cache, not bound again: drawn at once, then each second.
        list.addView(row, new FrameLayout.LayoutParams(100, 100));
        idle(0L);
        assertEquals(away + 1, drawn);
        idle(1000L);
        assertEquals(away + 2, drawn);

        // The chat goes behind another screen: the window manager hides its window.
        appVisible(screen, false);
        assertEquals(View.GONE, row.getWindowVisibility());
        idle(10_000L);
        final int hidden = drawn;
        assertEquals("at most the look that found it hidden", away + 2, hidden);
        appVisible(screen, true);
        assertEquals("drawn again when its window is shown", hidden + 1, drawn);
        idle(1000L);
        assertEquals(hidden + 2, drawn);
    }

    /** What the window manager tells the window when the app is shown or hidden; its traversal follows. */
    private static void appVisible(final Activity screen, final boolean visible)
    {
        final Object viewRoot = screen.getWindow().getDecorView().getParent();
        ReflectionHelpers.callInstanceMethod(viewRoot, "dispatchAppVisibility",
                                             ReflectionHelpers.ClassParameter.from(boolean.class, visible));
        idle(100L);
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
}
