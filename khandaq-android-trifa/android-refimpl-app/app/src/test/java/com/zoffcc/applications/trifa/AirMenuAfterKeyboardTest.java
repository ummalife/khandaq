package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.BubbleRows.frames;
import static com.zoffcc.applications.trifa.BubbleRows.framesOnTheClock;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (QA 20.12.2026, w36): the menu of a message held down with the keyboard up is placed by its message once the
 * keyboard has gone and the log stands in the room it left (AirMenuAfterKeyboard), never where the keyboard had left
 * the message. On Android 16 the menu was placed at the first layout without the keyboard: the message was still drawn
 * where the keyboard had left it, and the menu covered it once it had moved.
 * <p>
 * A log on a window, laid out from its end with the list's own item animator, its change animations off, as the
 * chats had it until inbox #254: in a layout at another height with a row changed, it moves the rows from where
 * they stood. Since then the logs of the chats stand in their new room at once (AirArrival.LogAnimator), so there
 * the wait ends at the first layout without the keyboard; the order tested here is the one it waits for. The
 * keyboard is the bottom padding of the screen, as ViewUtil.applyImeBottomInsets gives it; its insets are
 * {@link #keyboardUp}. The message held down is the last one, and it is lit as its menu opens: a change of its
 * row, as AirMenuHighlightUi.Rows tells it. Frames of 16 ms on the clock.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirMenuAfterKeyboardTest
{
    private static final int WIDTH = 300;
    private static final int HEIGHT = 400;
    private static final int KEYBOARD = 160;
    private static final int ROW = 40;
    private static final int ROWS = 20;
    private static final long WAIT_MS = 600L;
    private static final Object LIT = new Object();
    /** What went wrong on Android 16 (w36), as the failure of an assertion says it. */
    private static final String NOT_WHERE_THE_KEYBOARD_LEFT_IT =
            "the menu is placed by the message where the keyboard left it";

    @Rule
    public final Screens screens = new Screens();

    private Activity screen;
    private FrameLayout room;
    private RecyclerView log;
    /** The keyboard as the insets of the screen tell it. */
    private boolean keyboardUp = true;
    /** How many times the menu was placed, when the last time was, and where its message stood on the screen then. */
    private int placed = 0;
    private long placedAtMs = 0L;
    private int messageTopWhenPlaced = Integer.MIN_VALUE;
    private boolean logMovingWhenPlaced = false;

    @Before
    public void setUp()
    {
        framesOnTheClock();
        screen = screens.build(Activity.class).setup().get();
        room = new FrameLayout(screen);
        room.setPadding(0, 0, 0, KEYBOARD);
        log = new RecyclerView(screen);
        final LinearLayoutManager layout = new LinearLayoutManager(screen);
        layout.setStackFromEnd(true);
        log.setLayoutManager(layout);
        final DefaultItemAnimator moves = new DefaultItemAnimator();
        moves.setSupportsChangeAnimations(false);
        log.setItemAnimator(moves);
        log.setAdapter(new Rows());
        room.addView(log, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                       ViewGroup.LayoutParams.MATCH_PARENT));
        screen.setContentView(room, new ViewGroup.LayoutParams(WIDTH, HEIGHT));
        frames(5);
        assertEquals(HEIGHT - KEYBOARD, log.getHeight());
        assertEquals(top(room) + HEIGHT - KEYBOARD - ROW, top(message()));
    }

    /**
     * The old order, which the wait is there for: the first layout without the keyboard gives the log its new height,
     * and the message held down is still drawn where the keyboard left it. A menu placed then, even after that pass,
     * stands by the message with the keyboard up.
     */
    @Test
    public void at_the_first_layout_without_the_keyboard_the_message_still_stands_where_the_keyboard_left_it()
    {
        final int withKeyboard = top(message());
        final int[] seen = {-1, Integer.MIN_VALUE};
        final View decor = screen.getWindow().getDecorView();
        decor.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            if (seen[0] < 0)
            {
                seen[0] = log.getHeight();
                decor.post(() -> seen[1] = top(message()));
            }
        });

        keyboardGoesAsTheMessageIsLit();
        frames(1);

        assertEquals("the log has its new height", HEIGHT, seen[0]);
        assertEquals("the message is drawn where the keyboard left it", withKeyboard, seen[1]);
        frames(30);
        assertEquals(withKeyboard + KEYBOARD, top(message()));
    }

    @Test
    public void the_menu_is_placed_once_its_message_has_come_to_rest_in_the_room_the_keyboard_left()
    {
        final int withKeyboard = top(message());
        final long startMs = SystemClock.uptimeMillis();
        waitForKeyboard().start(WAIT_MS);
        frames(3);
        assertEquals("the keyboard is still up", 0, placed);

        keyboardGoesAsTheMessageIsLit();
        frames(1);
        assertEquals(HEIGHT, log.getHeight());
        assertNotEquals(NOT_WHERE_THE_KEYBOARD_LEFT_IT, withKeyboard, messageTopWhenPlaced);
        assertEquals("the message is on its way", 0, placed);

        frames(20);
        assertEquals(1, placed);
        assertTrue("before the wait was over", placedAtMs - startMs < WAIT_MS);
        assertEquals("by the message where it stands", withKeyboard + KEYBOARD, messageTopWhenPlaced);
        assertEquals(top(message()), messageTopWhenPlaced);
        // The rows that came into sight above may still fade in: the menu does not wait for them.
        assertTrue(logMovingWhenPlaced);
        frames(40);
        assertEquals("once", 1, placed);
    }

    /** The insets may tell the keyboard gone before the log was laid out again: the menu waits for its new height. */
    @Test
    public void a_keyboard_gone_before_the_log_has_its_new_height_keeps_the_menu_waiting()
    {
        final int withKeyboard = top(message());
        waitForKeyboard().start(WAIT_MS);
        keyboardUp = false;
        room.requestLayout();
        frames(3);
        assertEquals(HEIGHT - KEYBOARD, log.getHeight());
        assertNotEquals(NOT_WHERE_THE_KEYBOARD_LEFT_IT, withKeyboard, messageTopWhenPlaced);
        assertEquals(0, placed);

        room.setPadding(0, 0, 0, 0);
        frames(2);
        assertEquals(1, placed);
        assertEquals(withKeyboard + KEYBOARD, messageTopWhenPlaced);
    }

    @Test
    public void a_keyboard_that_stays_lets_the_menu_in_after_the_wait_at_most_and_a_menu_gone_meanwhile_never()
    {
        final int withKeyboard = top(message());
        final long startMs = SystemClock.uptimeMillis();
        waitForKeyboard().start(WAIT_MS);
        frames(36);
        assertEquals(0, placed);
        frames(3);
        assertEquals(1, placed);
        assertTrue(placedAtMs - startMs >= WAIT_MS);
        assertEquals("as things stand", withKeyboard, messageTopWhenPlaced);

        final AirMenuAfterKeyboard gone = waitForKeyboard();
        gone.start(WAIT_MS);
        gone.cancel();
        keyboardGoesAsTheMessageIsLit();
        frames(60);
        assertEquals(1, placed);
    }

    /**
     * Before Android 11 the insets of the keyboard are guessed from hidden fields, and a phone may keep them from the
     * app: the keyboard is gone once the window has grown back, whatever they say. From Android 11 on, the insets.
     */
    @Test
    public void before_android_11_the_keyboard_is_gone_once_the_window_has_grown_back()
    {
        final int[] roomBottom = {1100};
        final AirMenuAfterKeyboard.Keyboard guessedGone = () -> false;
        final AirMenuAfterKeyboard.Keyboard before11 = AirMenuAfterKeyboard.keyboard(29, guessedGone,
                                                                                    () -> roomBottom[0]);
        assertTrue(before11.up());
        roomBottom[0] = 1099;
        assertTrue(before11.up());
        roomBottom[0] = 1800;
        assertFalse(before11.up());

        assertSame(guessedGone, AirMenuAfterKeyboard.keyboard(30, guessedGone, () -> roomBottom[0]));
        assertNotEquals(0, AirMenuAfterKeyboard.roomBottom(log));
    }

    // ---- the screen ----

    private AirMenuAfterKeyboard waitForKeyboard()
    {
        final View decor = screen.getWindow().getDecorView();
        return new AirMenuAfterKeyboard(decor, log, this::shownMessage, () -> keyboardUp, () -> {
            placed++;
            placedAtMs = SystemClock.uptimeMillis();
            messageTopWhenPlaced = top(message());
            logMovingWhenPlaced = log.isAnimating();
        });
    }

    /** In one pass, as AirMessagePopup.show() has it: the message is lit, and the keyboard goes. */
    private void keyboardGoesAsTheMessageIsLit()
    {
        log.getAdapter().notifyItemChanged(ROWS - 1, LIT);
        keyboardUp = false;
        room.setPadding(0, 0, 0, 0);
    }

    private View message()
    {
        final View row = shownMessage();
        if (row == null)
        {
            throw new AssertionError("the message is not on the screen");
        }
        return row;
    }

    /** The row of the message held down, as AirMessagePopup finds it (AirMenuHighlightUi.Rows.rowOf). */
    @Nullable
    private View shownMessage()
    {
        final RecyclerView.ViewHolder holder = log.findViewHolderForAdapterPosition(ROWS - 1);
        return (holder == null) ? null : holder.itemView;
    }

    /** The top of {@code view} on the screen, as it is drawn. */
    private static int top(final View view)
    {
        final int[] at = new int[2];
        view.getLocationOnScreen(at);
        return at[1];
    }

    private static final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            final View row = new View(parent.getContext());
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ROW));
            return new RecyclerView.ViewHolder(row)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
        }

        @Override
        public int getItemCount()
        {
            return ROWS;
        }
    }
}
