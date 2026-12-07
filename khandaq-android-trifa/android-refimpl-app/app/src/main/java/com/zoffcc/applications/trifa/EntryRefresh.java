package com.zoffcc.applications.trifa;

import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 6): a file entry under way, on screen, is drawn again once a second
 * while its transfer's ticks have stopped. The ticks come only with bytes, so a transfer that stalled kept its last
 * "3.4 MB/s, 5 min left"; drawn again with no bytes, its speed falls (TransferRates) and its time left goes once the
 * speed is as good as 0.
 *
 * <p>One a row, kept on it as a tag. Nothing runs for a row off screen (not attached, its window not visible, or not
 * shown), for a file that stopped, or once the row shows another file that is not under way: each drawing of the entry
 * says {@link #moving} or {@link #stopped}. A row back on screen, which the list may attach again from its cache without
 * drawing it, or whose chat comes back to the front, is drawn again at once ({@link #backOnScreen}). While the ticks come
 * (twice a second) it draws nothing of its own. Main thread only.
 */
final class EntryRefresh implements Runnable
{
    /** At most once a second. */
    static final long PERIOD_MS = 1000L;

    /** The row it draws: its clock, whether it is on screen, its queue. */
    interface Row
    {
        long nowMs();

        boolean onScreen();

        void postDelayed(Runnable task, long delayMs);

        void remove(Runnable task);
    }

    private final Row row;
    @Nullable
    private Runnable redraw;
    private long drawnAtMs;
    private boolean posted;

    EntryRefresh(final Row row)
    {
        this.row = row;
    }

    /** The refresh of the entry {@code itemRoot}, made with its first file under way. */
    static EntryRefresh of(final View itemRoot)
    {
        final Object tag = itemRoot.getTag(R.id.air_file_refresh);
        if (tag instanceof EntryRefresh)
        {
            return (EntryRefresh) tag;
        }
        final ViewRow row = new ViewRow(itemRoot);
        final EntryRefresh refresh = new EntryRefresh(row);
        row.watch(refresh);
        itemRoot.setTag(R.id.air_file_refresh, refresh);
        return refresh;
    }

    /** The row of {@code itemRoot} shows no file under way: nothing more for it, if it ever had one. */
    static void stoppedOn(final View itemRoot)
    {
        final Object tag = itemRoot.getTag(R.id.air_file_refresh);
        if (tag instanceof EntryRefresh)
        {
            ((EntryRefresh) tag).stopped();
        }
    }

    /** The entry was just drawn under way; {@code redraw} draws it again, and says moving or stopped itself. */
    void moving(final Runnable redraw)
    {
        this.redraw = redraw;
        drawnAtMs = row.nowMs();
        if (!posted)
        {
            posted = true;
            row.postDelayed(this, PERIOD_MS);
        }
    }

    /** The entry was just drawn not under way (or another file in its row): nothing more is drawn for it. */
    void stopped()
    {
        redraw = null;
        if (posted)
        {
            posted = false;
            row.remove(this);
        }
    }

    /** The row came back on screen (attached again, or its window shown again): a file under way is drawn at once. */
    void backOnScreen()
    {
        if ((redraw != null) && !posted)
        {
            // Posted, not drawn here: it comes in the middle of a layout or of an attach.
            posted = true;
            row.postDelayed(this, 0L);
        }
    }

    @Override
    public void run()
    {
        posted = false;
        final Runnable again = redraw;
        if ((again == null) || !row.onScreen())
        {
            // Off screen nothing runs until the row is back (backOnScreen) or drawn by the list.
            return;
        }
        final long since = row.nowMs() - drawnAtMs;
        if (since < PERIOD_MS)
        {
            // A tick drew it meanwhile: it looks again in a second, so while the ticks come it wakes once a second
            // and draws nothing, and it draws at most 2 s after the last tick.
            posted = true;
            row.postDelayed(this, PERIOD_MS);
            return;
        }
        again.run();
    }

    /**
     * A row of the list: its clock is the one of its queue; it is on screen while attached, its window visible and
     * itself shown; its attach and its window's visibility tell the refresh it is back. The window's listener is held
     * only while the row is attached.
     */
    private static final class ViewRow implements Row, View.OnAttachStateChangeListener,
                                                  ViewTreeObserver.OnWindowVisibilityChangeListener
    {
        private final View itemRoot;
        @Nullable
        private EntryRefresh refresh;
        @Nullable
        private ViewTreeObserver watched;

        ViewRow(final View itemRoot)
        {
            this.itemRoot = itemRoot;
        }

        void watch(final EntryRefresh refresh)
        {
            this.refresh = refresh;
            itemRoot.addOnAttachStateChangeListener(this);
            if (itemRoot.isAttachedToWindow())
            {
                watchWindow();
            }
        }

        private void watchWindow()
        {
            unwatchWindow();
            // KHANDAQ (task 24): the visibility of a window can be watched from API 34 on; below it the call is not
            // there, and the app crashed (NoSuchMethodError) as soon as a file under way was on screen. There the row
            // is drawn while it is attached, as before the watch.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            {
                return;
            }
            final ViewTreeObserver observer = itemRoot.getViewTreeObserver();
            if (observer.isAlive())
            {
                observer.addOnWindowVisibilityChangeListener(this);
                watched = observer;
            }
        }

        private void unwatchWindow()
        {
            if ((watched != null) && watched.isAlive() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            {
                watched.removeOnWindowVisibilityChangeListener(this);
            }
            watched = null;
        }

        @Override
        public void onViewAttachedToWindow(final View view)
        {
            watchWindow();
            if (refresh != null)
            {
                refresh.backOnScreen();
            }
        }

        @Override
        public void onViewDetachedFromWindow(final View view)
        {
            unwatchWindow();
        }

        @Override
        public void onWindowVisibilityChanged(final int visibility)
        {
            if ((visibility == View.VISIBLE) && (refresh != null))
            {
                refresh.backOnScreen();
            }
        }

        @Override
        public long nowMs()
        {
            return SystemClock.uptimeMillis();
        }

        @Override
        public boolean onScreen()
        {
            return itemRoot.isAttachedToWindow() && (itemRoot.getWindowVisibility() == View.VISIBLE)
                   && itemRoot.isShown();
        }

        @Override
        public void postDelayed(final Runnable task, final long delayMs)
        {
            itemRoot.postDelayed(task, delayMs);
        }

        @Override
        public void remove(final Runnable task)
        {
            itemRoot.removeCallbacks(task);
        }
    }
}
