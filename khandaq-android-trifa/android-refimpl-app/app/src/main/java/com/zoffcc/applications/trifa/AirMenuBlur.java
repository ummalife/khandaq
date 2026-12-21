package com.zoffcc.applications.trifa;

import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

/**
 * KHANDAQ (inbox #186, 21.12.2026): under the menu of a message only the message is clear, as in Telegram
 * (design/DESIGN.md "The menu, the choice, the light on a message"). What the menu's dim covers is blurred as well:
 * every part of the screen under the header (the log with its wallpaper, the plates, the bands, the field); the header
 * stays as it is. The bubble the scrim leaves out stays sharp in the same shape (AirMenuHighlightUi.Cutout), and
 * follows the message on every frame as the scrim does; the reactions and the card stand in the menu's own window,
 * over it all. The screen and the menu are two windows, and each draws in its own time, so the blur comes after the
 * dim and goes before it, and the screen is never seen blurred without its dim: as the menu comes in, the blur comes
 * as the dim does, at once when animations are off, but only once the menu's window is on the display (comeIn); as
 * the menu goes the blur goes at once, and the menu's window, its dim with it, only once the screen has drawn itself
 * clear (clearThen). Android 12 and later (View.setRenderEffect); earlier versions keep the dim alone. Main thread
 * only.
 */
final class AirMenuBlur
{
    private static final String TAG = "trifa.AirMenuBlur";
    /**
     * How long one window waits at most for the other: the menu for the screen under it to draw itself clear (one that
     * draws nothing, not on the display any more, lets it go then), the blur for the menu's window to show (one that
     * never takes the focus is there by then).
     */
    static final long DRAWN_LATEST_MS = 500L;

    /** What lays the blur on a view and takes it off: RenderEffect on a phone, a record in a test. */
    interface Effects
    {
        /** {@code view} blurred by {@code radius} pixels but for the shapes {@code sharp}, in its own coordinates. */
        void blur(View view, float radius, List<AirMenuHighlightUi.Cutout> sharp);

        /** {@code view} as it is. */
        void clear(View view);

        /**
         * {@code then} once the window of {@code view} has drawn a frame from now, or after {@link
         * AirMenuBlur#DRAWN_LATEST_MS} if it draws none; {@code then} is a {@link Once}: a second run does nothing.
         */
        void afterDrawn(View view, Runnable then);

        /**
         * {@code then} once the window of {@code view} is on the display with a frame drawn since: a window just added
         * takes a few frames to show, whatever it draws. As {@link #afterDrawn} otherwise.
         */
        void afterShown(View view, Runnable then);
    }

    /** The parts of the screen under the dim that hold no message: blurred whole. */
    private final List<View> plain;
    /** The part that holds the log: blurred but for the shapes kept sharp. */
    private final View holder;
    /** The radius at the dim's whole alpha, in pixels. */
    private final float full;
    private final Effects effects;
    /** The radius laid now; 0 for none. */
    private float radius = 0f;
    /** The shapes kept sharp, in the coordinates of {@link #holder}. */
    private List<AirMenuHighlightUi.Cutout> sharp = Collections.emptyList();
    /** The menu went, or the blur failed: nothing is laid any more. */
    private boolean over = false;
    /** The menu began to come in: the blur waits for its window, or comes in already. */
    private boolean asked = false;
    /** The blur coming in; null before. */
    @Nullable
    private ValueAnimator coming = null;

    AirMenuBlur(final List<View> plain, final View holder, final float full, final Effects effects)
    {
        this.plain = new ArrayList<>(plain);
        this.holder = holder;
        this.full = full;
        this.effects = effects;
    }

    /**
     * The blur under the menu of a message of the log {@code log} on {@code activity}'s screen; null before Android 12,
     * and when the log does not stand in the screen's content, where nothing could be kept sharp.
     */
    @Nullable
    static AirMenuBlur of(final Activity activity, final View log)
    {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
        {
            return null;
        }
        // The dim starts under the header only while it shows (AirMessagePopup.cutScrim), and so does the blur.
        final View header = activity.findViewById(R.id.toolbar);
        return of(activity.findViewById(android.R.id.content), ((header != null) && header.isShown()) ? header : null,
                  log, activity.getResources().getDimension(R.dimen.air_message_menu_blur), new Rendered());
    }

    /**
     * The blur of what the dim covers in {@code content}, all of it but {@code header} (null when none shows), of
     * radius {@code full} at the dim's whole alpha, laid by {@code effects}; null when {@code log} does not stand in
     * {@code content}.
     */
    @Nullable
    static AirMenuBlur of(@Nullable final View content, @Nullable final View header, final View log, final float full,
                          final Effects effects)
    {
        if (!(content instanceof ViewGroup))
        {
            return null;
        }
        View holder = null;
        final List<View> plain = new ArrayList<>();
        for (final View part : parts((ViewGroup) content, header))
        {
            if ((holder == null) && holds(part, log))
            {
                holder = part;
            }
            else
            {
                plain.add(part);
            }
        }
        return (holder == null) ? null : new AirMenuBlur(plain, holder, full, effects);
    }

    /**
     * The parts of the screen the dim covers, in {@code top}: each view of it whole but the header ({@code header}); a
     * view that holds the header is looked into. With no header (null) the dim covers all of {@code top}, and its
     * views are the parts.
     */
    static List<View> parts(final ViewGroup top, @Nullable final View header)
    {
        final List<View> parts = new ArrayList<>();
        for (int i = 0; i < top.getChildCount(); i++)
        {
            final View child = top.getChildAt(i);
            if (child == header)
            {
                continue;
            }
            if ((header != null) && holds(child, header))
            {
                // Only a group holds a view other than itself.
                parts.addAll(parts((ViewGroup) child, header));
                continue;
            }
            parts.add(child);
        }
        return parts;
    }

    /** Whether {@code view} is {@code part} or stands in it. */
    static boolean holds(final View part, final View view)
    {
        if (view == part)
        {
            return true;
        }
        for (ViewParent at = view.getParent(); at != null; at = at.getParent())
        {
            if (at == part)
            {
                return true;
            }
        }
        return false;
    }

    /** The radius when the dim stands at {@code alpha}, of {@code full} at its whole alpha, to a half pixel; 0 at 0. */
    static float radius(final float full, final float alpha)
    {
        if (!(alpha > 0f) || !(full > 0f))
        {
            return 0f;
        }
        return Math.round(Math.min(alpha, 1f) * full * 2f) / 2f;
    }

    /**
     * The part of the mask of {@code cut}, the size of its box, that shows: what of the box shows, counted from the
     * box's corner; null when nothing of it shows.
     */
    @Nullable
    static Rect inMask(final AirMenuHighlightUi.Cutout cut)
    {
        final Rect box = cut.box();
        final Rect shows = new Rect(cut.shown());
        if (box.isEmpty() || !shows.intersect(box))
        {
            return null;
        }
        shows.offset(-box.left, -box.top);
        return shows;
    }

    /**
     * The dim, in the window of {@code menu}, began to come in, {@code ms} long on {@code curve}: the blur comes the same
     * way once that window is on the display. It shows a few frames after it is added, while the screen under it draws
     * at once (QA 21.12: the log blurred for a frame before the dim). Later on the same curve, it is behind the dim
     * all the way. A second time nothing.
     */
    void comeIn(final View menu, final long ms, final TimeInterpolator curve)
    {
        if (over || asked)
        {
            return;
        }
        asked = true;
        final Runnable once = new Once(() -> start(ms, curve));
        try
        {
            effects.afterShown(menu, once);
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "shown:EE:" + e.getMessage());
            once.run();
        }
    }

    private void start(final long ms, final TimeInterpolator curve)
    {
        if (over)
        {
            return;
        }
        coming = ValueAnimator.ofFloat(0f, 1f);
        coming.setDuration(ms);
        coming.setInterpolator(curve);
        coming.addUpdateListener(animation -> fade((float) animation.getAnimatedValue()));
        coming.start();
    }

    /** The blur coming in, as it goes on by itself; null before it began. */
    @Nullable
    ValueAnimator coming()
    {
        return coming;
    }

    /** The blur as far in as the dim is at {@code alpha}, 0 to 1. */
    void fade(final float alpha)
    {
        final float next = radius(full, alpha);
        if (over || (next == radius))
        {
            return;
        }
        radius = next;
        lay();
    }

    /**
     * The shapes the scrim leaves out now, {@code lights} in the coordinates of the screen's window as
     * AirMenuHighlightUi.seen gives them: they stay sharp. They are copied and left as they are.
     */
    void keepSharp(final List<AirMenuHighlightUi.Cutout> lights)
    {
        final Point at = over ? null : origin(holder);
        if (at == null)
        {
            return;
        }
        final List<AirMenuHighlightUi.Cutout> next = new ArrayList<>(lights.size());
        for (final AirMenuHighlightUi.Cutout light : lights)
        {
            next.add(light.moved(-at.x, -at.y));
        }
        if (next.equals(sharp))
        {
            return;
        }
        sharp = next;
        if (radius > 0f)
        {
            try
            {
                effects.blur(holder, radius, sharp);
            }
            catch (RuntimeException e)
            {
                fail(e);
            }
        }
    }

    /** The menu went: every part as it was, and nothing laid from now on. */
    void clear()
    {
        over = true;
        radius = 0f;
        if (coming != null)
        {
            coming.cancel();
        }
        takeOff();
    }

    /**
     * The menu begins to go: every part as it was at once, as {@link #clear} leaves them, and {@code then} once the
     * screen has drawn itself so; at once when nothing is blurred (the menu went before the blur came, the blur
     * failed). The menu's window, and its dim with it, goes only then.
     */
    void clearThen(final Runnable then)
    {
        final boolean blurred = !over && (radius > 0f);
        clear();
        final Runnable once = new Once(then);
        if (!blurred)
        {
            once.run();
            return;
        }
        try
        {
            effects.afterDrawn(holder, once);
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "drawn:EE:" + e.getMessage());
            once.run();
        }
    }

    /** The blur of the radius now on every part, the shapes kept sharp in the log's; at 0 every part as it was. */
    private void lay()
    {
        if (radius <= 0f)
        {
            takeOff();
            return;
        }
        try
        {
            for (final View part : plain)
            {
                effects.blur(part, radius, Collections.<AirMenuHighlightUi.Cutout>emptyList());
            }
            effects.blur(holder, radius, sharp);
        }
        catch (RuntimeException e)
        {
            fail(e);
        }
    }

    private void takeOff()
    {
        for (final View part : plain)
        {
            effects.clear(part);
        }
        effects.clear(holder);
    }

    /** A blur that cannot be laid is none: the dim alone, as before Android 12. The menu stays. */
    private void fail(final RuntimeException e)
    {
        Log.i(TAG, "blur:EE:" + e.getMessage());
        over = true;
        radius = 0f;
        try
        {
            takeOff();
        }
        catch (RuntimeException ignored)
        {
            // Nothing more can be done for it.
        }
    }

    /** Where the top left corner of {@code view} stands in its window, as getGlobalVisibleRect counts; null unseen. */
    @Nullable
    private static Point origin(final View view)
    {
        final Rect shows = new Rect();
        final Point at = new Point();
        if (!view.getGlobalVisibleRect(shows, at))
        {
            return null;
        }
        // The offset is that of what the view draws, its scroll in it; RenderEffect counts from the view's corner.
        at.offset(view.getScrollX(), view.getScrollY());
        return at;
    }

    /** {@code then} the first time it is run, and nothing after. */
    static final class Once implements Runnable
    {
        @Nullable
        private Runnable then;

        Once(final Runnable then)
        {
            this.then = then;
        }

        @Override
        public void run()
        {
            final Runnable now = then;
            then = null;
            if (now != null)
            {
                now.run();
            }
        }
    }

    /** The blur as RenderEffect lays it on a view: Android 12 and later. */
    @RequiresApi(Build.VERSION_CODES.S)
    static final class Rendered implements Effects
    {
        /** The most masks kept: the message's own, and a few sizes it took while its menu was up. */
        private static final int MASKS_KEPT = 4;
        /** The masks of the shapes kept sharp, by their size and corners. */
        private final Map<String, Bitmap> masks = new HashMap<>();

        @Override
        public void blur(final View view, final float radius, final List<AirMenuHighlightUi.Cutout> sharp)
        {
            final RenderEffect blurred = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP);
            RenderEffect shapes = null;
            for (final AirMenuHighlightUi.Cutout cut : sharp)
            {
                final Rect from = inMask(cut);
                if (from == null)
                {
                    continue;
                }
                final Rect to = new Rect(from);
                to.offset(cut.box().left, cut.box().top);
                final RenderEffect one = RenderEffect.createBitmapEffect(mask(cut), from, to);
                shapes = (shapes == null) ? one : RenderEffect.createBlendModeEffect(shapes, one, BlendMode.SRC_OVER);
            }
            if (shapes == null)
            {
                view.setRenderEffect(blurred);
                return;
            }
            // The view as it is, where the shapes are and nowhere else (DST_IN), over the blur of all of it.
            final RenderEffect kept = RenderEffect.createBlendModeEffect(RenderEffect.createOffsetEffect(0f, 0f),
                                                                         shapes, BlendMode.DST_IN);
            view.setRenderEffect(RenderEffect.createBlendModeEffect(blurred, kept, BlendMode.SRC_OVER));
        }

        @Override
        public void clear(final View view)
        {
            view.setRenderEffect(null);
        }

        /**
         * The frame committed (ViewTreeObserver.registerFrameCommitCallback) is drawn and on its way to the display, so
         * the menu's window, which goes after it, never goes first; a window that draws nothing lets it go later.
         */
        @Override
        public void afterDrawn(final View view, final Runnable then)
        {
            final Handler main = new Handler(Looper.getMainLooper());
            final ViewTreeObserver frames = view.getViewTreeObserver();
            final Runnable drawn = new Runnable()
            {
                @Override
                public void run()
                {
                    main.removeCallbacks(this);
                    if (frames.isAlive())
                    {
                        frames.unregisterFrameCommitCallback(this);
                    }
                    then.run();
                }
            };
            main.postDelayed(drawn, DRAWN_LATEST_MS);
            frames.registerFrameCommitCallback(drawn);
            view.invalidate();
        }

        /**
         * From Android 12 on a window takes the focus only once its surface shows (InputDispatcher grants it to a
         * visible window alone), so the frame it commits after that is seen. One that never takes it (a window of the
         * system over it) is there by the latest time.
         */
        @Override
        public void afterShown(final View view, final Runnable then)
        {
            final Runnable shows = new Once(() -> afterDrawn(view, then));
            if (view.hasWindowFocus())
            {
                shows.run();
                return;
            }
            final Handler main = new Handler(Looper.getMainLooper());
            final ViewTreeObserver windows = view.getViewTreeObserver();
            windows.addOnWindowFocusChangeListener(new ViewTreeObserver.OnWindowFocusChangeListener()
            {
                @Override
                public void onWindowFocusChanged(final boolean hasFocus)
                {
                    if (!hasFocus)
                    {
                        return;
                    }
                    main.removeCallbacks(shows);
                    if (windows.isAlive())
                    {
                        windows.removeOnWindowFocusChangeListener(this);
                    }
                    shows.run();
                }
            });
            main.postDelayed(shows, DRAWN_LATEST_MS);
        }

        /** The shape of {@code cut} as a mask of alpha the size of its box, made once for each size and corners. */
        private Bitmap mask(final AirMenuHighlightUi.Cutout cut)
        {
            final Rect box = cut.box();
            final String key = box.width() + "x" + box.height() + Arrays.toString(cut.radii());
            Bitmap mask = masks.get(key);
            if (mask == null)
            {
                if (masks.size() >= MASKS_KEPT)
                {
                    masks.clear();
                }
                mask = Bitmap.createBitmap(box.width(), box.height(), Bitmap.Config.ALPHA_8);
                final Path shape = new Path();
                shape.addRoundRect(0f, 0f, box.width(), box.height(), cut.radii(), Path.Direction.CW);
                new Canvas(mask).drawPath(shape, new Paint(Paint.ANTI_ALIAS_FLAG));
                masks.put(key, mask);
            }
            return mask;
        }
    }
}
