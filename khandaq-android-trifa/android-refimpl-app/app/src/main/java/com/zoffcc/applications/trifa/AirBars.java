package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.view.ViewParent;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.ColorRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.ImageViewCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 56, PARITY APP-15, Android level 4, design/DESIGN.md "Colours of the whole app"): a person's bars on
 * the main menu, the headers and the system bars beside them. Each element takes the role of a bar that stands where
 * its colour of the palette stood: the ground {@link #BAR}, a title {@link #INK}, a glyph or a second line
 * {@link #INK_2}, what the accent drew {@link #ACCENT}, the plate {@link #SELECTED} and what stands on it
 * {@link #ON_SELECTED}, a hairline {@link #LINE}, online {@link #LIVE}, a word that destroys {@link #DANGER}, the ring
 * of the focus {@link #FOCUS}; the derivation fits each on the bar or on the plate (KqDerive.layBars). The bars are
 * those of the screen (KqPalette.barsOf); without them each call leaves the element as its layout or its code drew it,
 * and {@link #colour} gives the colour it drew before.
 */
final class AirBars
{
    static final String BAR = "bar";
    static final String SELECTED = "bar-selected";
    static final String ON_SELECTED = "bar-on-selected";
    static final String LINE = "bar-line";
    static final String INK = "bar-ink";
    static final String INK_2 = "bar-ink-2";
    static final String ACCENT = "bar-accent";
    static final String LIVE = "bar-live";
    static final String DANGER = "bar-danger";
    static final String FOCUS = "bar-focus";

    private AirBars()
    {
    }

    /** Whether a colour is light, OKLCH lightness 0.5 or more, as the derivation reads a bar: dark icons go on it. */
    static boolean light(@ColorInt final int colour)
    {
        return KqDerive.oklch(colour)[0] >= 0.5;
    }

    /**
     * A role of a bar in a context: the person's bars it draws, else {@code before} read through the palette in force
     * (AirUi.color), the colour the element drew before.
     */
    @ColorInt
    static int colour(@NonNull final Context context, @NonNull final String role, @ColorRes final int before)
    {
        final int[] bars = KqPalette.barsOf(context);
        return bars != null ? bars[KqDerive.barIndex(role)] : AirUi.color(context, before);
    }

    /** The ground of a bar, or its hairline ({@code role}), on a view; nothing without bars. */
    static void ground(@Nullable final View view, @NonNull final Context context, @NonNull final String role)
    {
        final int[] bars = KqPalette.barsOf(context);
        if (view != null && bars != null)
        {
            view.setBackgroundColor(bars[KqDerive.barIndex(role)]);
        }
    }

    /** Words on a bar in a role of it (a title INK, a count INK); nothing without bars. */
    static void text(@Nullable final TextView view, @NonNull final Context context, @NonNull final String role)
    {
        final int[] bars = KqPalette.barsOf(context);
        if (view != null && bars != null)
        {
            view.setTextColor(bars[KqDerive.barIndex(role)]);
        }
    }

    /** A glyph of a bar that is no button (the mark of Khandaq) in a role of it; nothing without bars. */
    static void glyph(@Nullable final ImageView view, @NonNull final Context context, @NonNull final String role)
    {
        final int[] bars = KqPalette.barsOf(context);
        if (view != null && bars != null)
        {
            ImageViewCompat.setImageTintList(view, ColorStateList.valueOf(bars[KqDerive.barIndex(role)]));
        }
    }

    /**
     * A bare icon button of a bar (Widget.KQ.Air.IconButton): its glyph in {@code role} (INK_2, ACCENT for Compose) at
     * rest and ON_SELECTED while pressed, on the plate of {@link #plate}; nothing without bars.
     */
    static void iconButton(@Nullable final ImageView button, @NonNull final Context context,
                           @NonNull final String role)
    {
        final int[] bars = KqPalette.barsOf(context);
        if (button != null && bars != null)
        {
            ImageViewCompat.setImageTintList(button, pressedOn(bars, role));
            button.setBackground(plate(button.getResources(), bars));
        }
    }

    /**
     * The glyph of a bare icon button of a bar in {@code role} at rest and ON_SELECTED while pressed, as
     * {@link #iconButton} tints it, for a glyph whose role goes with a state (the video of a group's header); null
     * without bars.
     */
    @Nullable
    static ColorStateList buttonGlyph(@NonNull final Context context, @NonNull final String role)
    {
        final int[] bars = KqPalette.barsOf(context);
        return bars != null ? pressedOn(bars, role) : null;
    }

    /** A button of words on a bar (Cancel and Delete of a choice, Done) in {@code role}, as {@link #iconButton}. */
    static void textButton(@Nullable final TextView button, @NonNull final Context context,
                           @NonNull final String role)
    {
        final int[] bars = KqPalette.barsOf(context);
        if (button != null && bars != null)
        {
            button.setTextColor(pressedOn(bars, role));
            button.setBackground(plate(button.getResources(), bars));
        }
    }

    /**
     * The ground of a button of a bar on a view (your photo on Chats), in place of air_bg_icon_button: nothing at rest,
     * the plate SELECTED while pressed, the ring FOCUS under a keyboard, in the corners of a control; nothing without
     * bars.
     */
    static void plate(@Nullable final View view, @NonNull final Context context)
    {
        final int[] bars = KqPalette.barsOf(context);
        if (view != null && bars != null)
        {
            view.setBackground(plate(view.getResources(), bars));
        }
    }

    /**
     * Your tile on a bar (Chats, level 5), without a photo: its ground {@link #ACCENT} and your initials {@link #BAR},
     * in place of the accent and on-accent: the accent can be the colour of the bar, and the tile went with it, its
     * initials alone on the bar. The two stand 4.5:1 apart on any bar, and ACCENT is the accent where the accent stands
     * so already. A photo is drawn as it is; nothing without bars.
     */
    static void you(@Nullable final AirTileView tile, @NonNull final Context context)
    {
        final int[] bars = KqPalette.barsOf(context);
        if (tile != null && bars != null)
        {
            tile.setOwnColours(bars[KqDerive.barIndex(ACCENT)], bars[KqDerive.barIndex(BAR)]);
        }
    }

    /**
     * The dot of online on a photo of a bar (a conversation's header): its ring {@link #BAR}, cut into the photo, and
     * the dot {@link #LIVE}; without bars the ring the surface and the dot the theme's, as before.
     */
    static void presence(@NonNull final AirTileView tile, @NonNull final Context context, final boolean shown,
                         final boolean animate)
    {
        final int[] bars = KqPalette.barsOf(context);
        if (bars == null)
        {
            tile.setPresence(shown, AirUi.color(context, R.color.kq_surface), animate);
        }
        else
        {
            tile.setPresence(shown, bars[KqDerive.barIndex(BAR)], bars[KqDerive.barIndex(LIVE)], animate);
        }
    }

    /**
     * The disc of a small mark on a photo of a bar (the timer of auto-delete on a conversation's header), in place of
     * the surface and its ring: the bar, cut into the photo as the ring of the dot of online is; nothing without bars.
     */
    static void disc(@Nullable final View view, @NonNull final Context context)
    {
        final int[] bars = KqPalette.barsOf(context);
        if (view != null && bars != null)
        {
            final GradientDrawable disc = new GradientDrawable();
            disc.setShape(GradientDrawable.OVAL);
            disc.setColor(bars[KqDerive.barIndex(BAR)]);
            view.setBackground(disc);
        }
    }

    /**
     * The ring of the focus of a bar (FOCUS, kq_stroke_focus, in the corners of a control) {@code inset} inside the
     * edge of the view it goes on, nothing at rest: for a cell of a bar with a plate inside it (a tab); null without
     * bars.
     */
    @Nullable
    static Drawable focusRing(@NonNull final Context context, final int inset)
    {
        final int[] bars = KqPalette.barsOf(context);
        if (bars == null)
        {
            return null;
        }
        final Resources res = context.getResources();
        return new InsetDrawable(MediaTap.focusRing(res.getDimensionPixelSize(R.dimen.kq_stroke_focus),
                                                    bars[KqDerive.barIndex(FOCUS)],
                                                    res.getDimension(R.dimen.kq_radius_control)), inset);
    }

    /** {@code role} at rest and ON_SELECTED while pressed: what stands on the plate is fitted on it alone. */
    @NonNull
    private static ColorStateList pressedOn(@NonNull final int[] bars, @NonNull final String role)
    {
        return new ColorStateList(new int[][]{{android.R.attr.state_pressed}, {}},
                                  new int[]{bars[KqDerive.barIndex(ON_SELECTED)], bars[KqDerive.barIndex(role)]});
    }

    /** air_bg_icon_button in the roles of a bar. */
    @NonNull
    private static Drawable plate(@NonNull final Resources res, @NonNull final int[] bars)
    {
        final float radius = res.getDimension(R.dimen.kq_radius_control);
        final GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(bars[KqDerive.barIndex(SELECTED)]);
        pressed.setCornerRadius(radius);
        final GradientDrawable focused = new GradientDrawable();
        focused.setColor(Color.TRANSPARENT);
        focused.setStroke(res.getDimensionPixelSize(R.dimen.kq_stroke_focus), bars[KqDerive.barIndex(FOCUS)]);
        focused.setCornerRadius(radius);
        final StateListDrawable plate = new StateListDrawable();
        plate.setExitFadeDuration(res.getInteger(R.integer.kq_dur_tap));
        plate.addState(new int[]{android.R.attr.state_pressed}, pressed);
        plate.addState(new int[]{android.R.attr.state_focused}, focused);
        plate.addState(new int[]{}, new ColorDrawable(Color.TRANSPARENT));
        return plate;
    }

    /**
     * The ground of a view whose top part is a bar: {@code bar} from its top down to the bottom of {@code band}, a view
     * inside it, read as it is drawn, so a band that folds away (the top row of Chats while a search goes on) takes its
     * bar along; {@code below} under it, where the screens stand (the search and the filters of Chats). It draws again
     * whenever the band is laid out anew.
     */
    static final class TopBand extends Drawable
    {
        private final View band;
        private final View host;
        private final Paint top = new Paint();
        private final Paint bottom = new Paint();

        TopBand(@NonNull final View band, @NonNull final View host, @ColorInt final int bar, @ColorInt final int below)
        {
            this.band = band;
            this.host = host;
            top.setStyle(Paint.Style.FILL);
            bottom.setStyle(Paint.Style.FILL);
            top.setColor(bar);
            bottom.setColor(below);
            band.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> invalidateSelf());
        }

        @ColorInt
        int bar()
        {
            return top.getColor();
        }

        @ColorInt
        int below()
        {
            return bottom.getColor();
        }

        /** The bottom of the band in the host, 0 while it is gone or not inside the host. */
        int bandBottom()
        {
            if (band.getVisibility() == View.GONE)
            {
                return 0;
            }
            int bottomOf = band.getBottom();
            ViewParent parent = band.getParent();
            while (parent instanceof View && parent != host)
            {
                bottomOf += ((View) parent).getTop();
                parent = parent.getParent();
            }
            return parent == host ? bottomOf : 0;
        }

        @Override
        public void draw(@NonNull final Canvas canvas)
        {
            final Rect bounds = getBounds();
            final int split = Math.min(bounds.bottom, bounds.top + Math.max(0, bandBottom()));
            if (split > bounds.top)
            {
                canvas.drawRect(bounds.left, bounds.top, bounds.right, split, top);
            }
            if (bounds.bottom > split)
            {
                canvas.drawRect(bounds.left, split, bounds.right, bounds.bottom, bottom);
            }
        }

        @Override
        public void setAlpha(final int alpha)
        {
            top.setAlpha(alpha);
            bottom.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable final ColorFilter colorFilter)
        {
            top.setColorFilter(colorFilter);
            bottom.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity()
        {
            return PixelFormat.OPAQUE;
        }
    }
}
