package com.zoffcc.applications.trifa;

import android.graphics.Rect;
import android.os.Build;
import android.view.View;
import android.view.ViewTreeObserver;

import java.util.function.IntSupplier;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

/**
 * KHANDAQ (QA 20.12.2026, w36): the menu of a message held down with the keyboard up is placed by its message once the
 * keyboard has gone and the log stands in the room the keyboard left (AirMessagePopup.waitForKeyboard), not before:
 * <ul>
 * <li>the keyboard is gone: the insets of the screen say so; before Android 11, where they are guessed, the window has
 * grown back;</li>
 * <li>the log has its new height and nothing more to lay out;</li>
 * <li>the row of the message is drawn where it is laid out. The message held down is lit as its menu opens, a change
 * of its row. When the keyboard goes in that same layout, the log moves its rows from where the keyboard left them to
 * their new places in a move of 250 ms, and until then draws them where they were.</li>
 * </ul>
 * On Android 16 (QA 20.12, w36) the menu was placed at the first layout without the keyboard. The log had its new
 * height there, but its rows were still drawn where the keyboard had left them, so the menu stood by that place, and
 * once the rows had moved it covered its message.
 * <p>
 * It is asked before each frame is drawn while the wait lasts, and the wait ends after {@code maxMs} at most, with
 * things as they stand then. Main thread.
 */
final class AirMenuAfterKeyboard
{
    /** Whether the keyboard is still up over the screen. */
    interface Keyboard
    {
        boolean up();
    }

    /** The row of the message held down as the log shows it now, or null when it is not on the screen. */
    interface Row
    {
        @Nullable
        View now();
    }

    private final View screen;
    @Nullable
    private final RecyclerView log;
    private final Row row;
    private final Keyboard keyboard;
    private final Runnable then;
    /** The height of the log with the keyboard up. */
    private final int heightWithKeyboard;
    private boolean waiting = false;
    private final ViewTreeObserver.OnPreDrawListener drawn = () -> {
        check();
        return true;
    };
    private final Runnable done = this::finish;

    /**
     * {@code screen}: a view of the window whose frames are waited for; {@code log}: the log of the message, or null,
     * and {@code row} its row; {@code then}: what comes once the wait is over, once. Made while the keyboard is up.
     */
    AirMenuAfterKeyboard(final View screen, @Nullable final RecyclerView log, final Row row, final Keyboard keyboard,
                         final Runnable then)
    {
        this.screen = screen;
        this.log = log;
        this.row = row;
        this.keyboard = keyboard;
        this.then = then;
        heightWithKeyboard = (log == null) ? 0 : log.getHeight();
    }

    /** The wait begins: {@code then} comes once it is over, or after {@code maxMs} at most. */
    void start(final long maxMs)
    {
        waiting = true;
        screen.getViewTreeObserver().addOnPreDrawListener(drawn);
        screen.postDelayed(done, maxMs);
    }

    /** The wait ends without {@code then}: the menu went. */
    void cancel()
    {
        waiting = false;
        screen.removeCallbacks(done);
        final ViewTreeObserver observer = screen.getViewTreeObserver();
        if (observer.isAlive())
        {
            observer.removeOnPreDrawListener(drawn);
        }
    }

    /** Whether the menu may be placed now: the keyboard is gone, and the log stands in the room it left. */
    boolean settled()
    {
        if (keyboard.up())
        {
            return false;
        }
        if ((log == null) || !log.isAttachedToWindow())
        {
            return true;
        }
        if ((log.getHeight() == heightWithKeyboard) || log.isLayoutRequested() || log.hasPendingAdapterUpdates())
        {
            return false;
        }
        final View held = row.now();
        return (held == null) || ((held.getTranslationX() == 0f) && (held.getTranslationY() == 0f));
    }

    private void check()
    {
        if (waiting && settled())
        {
            // After this frame, as it is drawn.
            screen.removeCallbacks(done);
            screen.post(done);
        }
    }

    private void finish()
    {
        if (!waiting)
        {
            return;
        }
        cancel();
        then.run();
    }

    /**
     * The keyboard over a window on {@code sdk}: from Android 11 on as its insets say ({@code insets}). Before, they
     * are guessed from hidden fields, which a phone may keep from the app, while the room of the window is its own:
     * the keyboard is gone once the bottom of the room ({@code roomBottom}) is lower than it was when this was asked,
     * with the keyboard up.
     */
    static Keyboard keyboard(final int sdk, final Keyboard insets, final IntSupplier roomBottom)
    {
        if (sdk >= Build.VERSION_CODES.R)
        {
            return insets;
        }
        final int withKeyboard = roomBottom.getAsInt();
        return () -> roomBottom.getAsInt() <= withKeyboard;
    }

    /** The bottom of the visible room of the window of {@code view}, on the screen. */
    static int roomBottom(final View view)
    {
        final Rect room = new Rect();
        view.getWindowVisibleDisplayFrame(room);
        return room.bottom;
    }
}
