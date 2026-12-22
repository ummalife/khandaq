package com.zoffcc.applications.trifa;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 26): a circle in the conversation (docs/VIDEO-MESSAGES.md section 5), a round tile with no bubble: 200
 * dp across, 280 while it plays with sound. Before it is here: {@code sunken}, the length from its tag in the middle in
 * tabular figures, its size, and the Download glyph or the ring of its transfer. Once here: its first picture with a
 * play mark, or its picture playing (CirclePlayback), the length on a plate at its lower start corner (the time left
 * while it plays with sound), and the ring in {@code accent}, 3 wide, while it plays with sound. A circle of theirs not
 * yet played with sound to its end has the unread dot, {@code accent}, 8 across, at its end edge. Sizes do not grow with
 * the text size; the plate's text does.
 */
final class CircleTileView extends FrameLayout
{
    static final int SIDE_DP = 200;
    static final int PLAYING_DP = 280;
    static final int DOT_DP = 8;
    private static final long GROW_MS = 200L;

    /** What the tile shows in its middle. */
    enum Mark
    {
        NONE,
        PLAY,
        DOWNLOAD,
        RETRY
    }

    /** Told the side the tile wants: the entry's frame sizes it. */
    interface SideListener
    {
        void onSide(int px);
    }

    /** What a tile shows of its circle, made by the entry (AirFileEntry) on each bind and state. */
    static final class Binding
    {
        /** Whose and which row: the key of its played mark and of its playback. */
        boolean group;
        long rowId;
        boolean ours;
        /** Its file is here, whole: its picture shows and it can play. */
        boolean here;
        @Nullable
        String path;
        boolean storageFramework;
        int durationMs;
        @Nullable
        String sizeText;
        /** The transfer's share, 0 to 1, or below 0 for no ring of a transfer. */
        float transfer = -1f;
        Mark mark = Mark.NONE;
        /** Not yet played with sound to its end on this device (theirs only). */
        boolean unread;
        /** A tap while it is not here: what its file waits for (accept, retry, cancel). */
        @Nullable
        Runnable act;
    }

    private final FrameLayout face;
    private final ImageView poster;
    private final TextureView video;
    private final LinearLayout middle;
    private final TextView length;
    private final TextView size;
    private final MarkView mark;
    private final CircleRingView ring;
    private final TextView plate;
    private final View dot;
    @Nullable
    private Binding binding;
    @Nullable
    private SideListener sideListener;
    /**
     * KHANDAQ (task 26, 08.12.2026): says the circle's entry anew to the screen reader once its played mark changed
     * (CircleEntry sets it, CirclePlayback runs it): heard to its end, it is no longer "not played yet".
     */
    @Nullable
    Runnable spokenChanged;
    private int sidePx;
    @Nullable
    private ValueAnimator grow;
    private String posterKey = "";
    /** The second the plate shows while it plays with sound; -1 while it shows anything else. */
    private long playedSecond = -1L;

    CircleTileView(final Context context)
    {
        super(context);
        setId(R.id.circle_tile);
        setClipChildren(false);
        face = new FrameLayout(context);
        face.setOutlineProvider(CircleRingView.ROUND);
        face.setClipToOutline(true);
        poster = new ImageView(context);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        face.addView(poster, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        video = new TextureView(context);
        video.setVisibility(GONE);
        video.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        face.addView(video, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(face, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        middle = new LinearLayout(context);
        middle.setOrientation(LinearLayout.VERTICAL);
        middle.setGravity(Gravity.CENTER_HORIZONTAL);
        length = new TextView(context);
        length.setFontFeatureSettings("tnum");
        length.setTextDirection(TEXT_DIRECTION_LTR);
        length.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        size = new TextView(context);
        size.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        middle.addView(length);
        middle.addView(size);
        mark = new MarkView(context);
        final LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        markParams.topMargin = dp(8);
        middle.addView(mark, markParams);
        addView(middle, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        ring = new CircleRingView(context);
        addView(ring, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        plate = new TextView(context);
        plate.setFontFeatureSettings("tnum");
        plate.setTextDirection(TEXT_DIRECTION_LTR);
        plate.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        plate.setPadding(dp(8), dp(2), dp(8), dp(2));
        final LayoutParams plateParams = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                                                          Gravity.BOTTOM | Gravity.START);
        plateParams.setMarginStart(dp(6));
        plateParams.bottomMargin = dp(6);
        addView(plate, plateParams);

        dot = new View(context);
        dot.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LayoutParams dotParams = new LayoutParams(dp(DOT_DP), dp(DOT_DP), Gravity.END | Gravity.CENTER_VERTICAL);
        addView(dot, dotParams);

        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setOnClickListener(v -> tapped());
        sidePx = dp(SIDE_DP);
    }

    /**
     * The look of the theme on screen: the type of its words, the sunken disc, the plate of the media under its time (as
     * the length of a video in an album, redesign v2, C05: the media's shade, white words), the accent of the ring and
     * of the dot. Called by the entry on each draw (CircleEntry); the unit tests, which have no app resources, draw
     * without it.
     */
    void restyle()
    {
        final Context c = getContext();
        length.setTextAppearance(R.style.TextAppearance_KQ_Body);
        length.setFontFeatureSettings("tnum");
        size.setTextAppearance(R.style.TextAppearance_KQ_Caption);
        plate.setTextAppearance(R.style.TextAppearance_KQ_Caption);
        plate.setFontFeatureSettings("tnum");
        plate.setBackgroundResource(R.drawable.air_bg_media_plate);
        plate.setPadding(dp(8), dp(2), dp(8), dp(2));
        face.setBackgroundColor(AirUi.color(c, R.color.kq_sunken));
        length.setTextColor(AirUi.color(c, R.color.kq_ink));
        size.setTextColor(AirUi.color(c, R.color.kq_ink_2));
        plate.setTextColor(AirUi.color(c, R.color.kq_fixed_white));
        final GradientDrawable round = new GradientDrawable();
        round.setShape(GradientDrawable.OVAL);
        round.setColor(AirUi.color(c, R.color.kq_accent));
        round.setStroke(Math.max(1, dp(1)), AirUi.color(c, R.color.kq_surface));
        dot.setBackground(round);
        ring.setColor(AirUi.color(c, R.color.kq_accent));
        mark.setInk(AirUi.color(c, R.color.kq_ink));
    }

    void setSideListener(@Nullable final SideListener listener)
    {
        sideListener = listener;
    }

    /** The side it wants now: 200 dp, or 280 while it plays with sound. */
    int sidePx()
    {
        return sidePx;
    }

    /** Draws the circle of {@code b}. */
    void bind(final Binding b)
    {
        final Binding before = binding;
        binding = b;
        if (before != null && (before.rowId != b.rowId || before.group != b.group))
        {
            CirclePlayback.released(this);
            setGrown(false, false);
        }
        final Context c = getContext();
        length.setVisibility(b.here ? GONE : VISIBLE);
        size.setVisibility(!b.here && b.sizeText != null ? VISIBLE : GONE);
        length.setText(AirUi.localDigits(c, VideoMessages.lengthText(b.durationMs)));
        size.setText(b.sizeText);
        updateMark();
        poster.setVisibility(b.here ? VISIBLE : GONE);
        if (!b.here)
        {
            posterKey = "";
            poster.setImageDrawable(null);
        }
        else if (b.path != null && !b.path.equals(posterKey))
        {
            posterKey = b.path;
            // KHANDAQ (task 47, docs/VIDEO-MESSAGES.md section 5): its cover, not its first frame, which a camera that
            // has only just started gives dark.
            ChatMediaHelper.bindCirclePreview(c, b.path, b.rowId, null, poster, durationMs -> {
            }, false);
        }
        plate.setVisibility(b.here ? VISIBLE : GONE);
        if (!CirclePlayback.isSounding(this))
        {
            playedSecond = -1L;
            plate.setText(AirUi.localDigits(c, VideoMessages.lengthText(b.durationMs)));
            ring.setShare(b.transfer >= 0f ? Math.max(0.02f, b.transfer) : 0f);
        }
        dot.setVisibility(b.unread ? VISIBLE : GONE);
        CirclePlayback.bound(this);
    }

    @Nullable
    Binding binding()
    {
        return binding;
    }

    private void tapped()
    {
        final Binding b = binding;
        if (b == null)
        {
            return;
        }
        if (!b.here)
        {
            if (b.act != null)
            {
                b.act.run();
            }
            return;
        }
        CirclePlayback.tap(this);
    }

    // ---- for CirclePlayback ----

    TextureView video()
    {
        return video;
    }

    /** The player draws here now (true) or no longer (false); the first picture stays under it until it draws. */
    void showVideo(final boolean shown)
    {
        video.setVisibility(shown ? VISIBLE : GONE);
        updateMark();
    }

    /** Play over its picture while nothing plays it; before it is here, what its file waits for. */
    void updateMark()
    {
        final Binding b = binding;
        if (b == null)
        {
            mark.setVisibility(GONE);
            return;
        }
        if (b.here)
        {
            mark.setMark(Mark.PLAY, true);
            mark.setVisibility(CirclePlayback.isPlaying(this) ? GONE : VISIBLE);
            return;
        }
        mark.setMark(b.mark, false);
        mark.setVisibility(b.mark == Mark.NONE ? GONE : VISIBLE);
    }

    /** The player's first picture is on the screen: the poster under it may go. */
    void videoDrawn()
    {
        poster.setVisibility(INVISIBLE);
    }

    void videoGone()
    {
        if (binding != null && binding.here)
        {
            poster.setVisibility(VISIBLE);
        }
    }

    /**
     * While it plays with sound: the ring of its progress and the time left on its plate. KHANDAQ (APP-10): called once
     * a frame, the plate takes new words only when its second changes, as words set anew lay the conversation out.
     */
    void setPlayed(final float share, final long leftMs)
    {
        ring.setShare(share);
        final long second = (Math.max(0L, leftMs) + 999L) / 1000L;
        if (second != playedSecond)
        {
            playedSecond = second;
            plate.setText(AirUi.localDigits(getContext(), CircleOverlay.timerText(second * 1000L)));
        }
    }

    /** Back to its length and no ring. */
    void setRest()
    {
        ring.setShare(0f);
        playedSecond = -1L;
        if (binding != null)
        {
            plate.setText(AirUi.localDigits(getContext(), VideoMessages.lengthText(binding.durationMs)));
        }
        updateMark();
    }

    void setDotShown(final boolean shown)
    {
        dot.setVisibility(shown ? VISIBLE : GONE);
    }

    boolean dotShown()
    {
        return dot.getVisibility() == VISIBLE;
    }

    float ringShare()
    {
        return ring.share();
    }

    CharSequence plateText()
    {
        return plate.getText();
    }

    CharSequence lengthText()
    {
        return length.getText();
    }

    Mark markShown()
    {
        return mark.getVisibility() == VISIBLE ? mark.mark : Mark.NONE;
    }

    /** It grows to 280 while it plays with sound (at once with reduced motion), and shrinks back after. */
    void setGrown(final boolean grown, final boolean animate)
    {
        final int target = dp(grown ? PLAYING_DP : SIDE_DP);
        if (grow != null)
        {
            grow.cancel();
            grow = null;
        }
        if (target == sidePx)
        {
            return;
        }
        if (!animate || AirUi.reducedMotion())
        {
            applySide(target);
            return;
        }
        final ValueAnimator a = ValueAnimator.ofInt(sidePx, target);
        a.setDuration(GROW_MS);
        a.addUpdateListener(an -> applySide((Integer) an.getAnimatedValue()));
        grow = a;
        a.start();
    }

    private void applySide(final int px)
    {
        sidePx = px;
        if (sideListener != null)
        {
            sideListener.onSide(px);
        }
        else
        {
            final ViewGroup.LayoutParams params = getLayoutParams();
            if (params != null)
            {
                params.width = px;
                params.height = px;
                setLayoutParams(params);
            }
        }
    }

    @Override
    protected void onAttachedToWindow()
    {
        super.onAttachedToWindow();
        CirclePlayback.attached(this, list());
    }

    @Override
    protected void onDetachedFromWindow()
    {
        CirclePlayback.detached(this);
        super.onDetachedFromWindow();
    }

    /** The conversation's list this tile is in, or null. */
    @Nullable
    RecyclerView list()
    {
        ViewParent at = getParent();
        while (at != null && !(at instanceof RecyclerView))
        {
            at = at.getParent();
        }
        return (RecyclerView) at;
    }

    private int dp(final int value)
    {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                                                    getResources().getDisplayMetrics()));
    }

    /** The mark in the middle: play on a dark disc, or the glyph of what a file waits for. */
    static final class MarkView extends View
    {
        private Mark mark = Mark.NONE;
        private boolean overPicture;
        private int ink;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        MarkView(final Context context)
        {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setInk(final int color)
        {
            ink = color;
            invalidate();
        }

        void setMark(final Mark mark, final boolean overPicture)
        {
            this.mark = mark;
            this.overPicture = overPicture;
            invalidate();
        }

        @Override
        protected void onDraw(final Canvas canvas)
        {
            final float cx = getWidth() / 2f;
            final float cy = getHeight() / 2f;
            final float r = Math.min(getWidth(), getHeight()) / 2f;
            if (mark == Mark.PLAY)
            {
                ChatMediaHelper.drawPlay(canvas, cx, cy, r);
                return;
            }
            if (mark == Mark.NONE)
            {
                return;
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(AirUi.color(getContext(), R.color.kq_surface));
            canvas.drawCircle(cx, cy, r, paint);
            final Drawable glyph = ContextCompat.getDrawable(getContext(), mark == Mark.DOWNLOAD
                                                                           ? R.drawable.kq_ic_arrow_up
                                                                           : R.drawable.kq_ic_refresh);
            if (glyph == null)
            {
                return;
            }
            final Drawable g = glyph.mutate();
            g.setTint(overPicture ? AirUi.color(getContext(), R.color.kq_fixed_white) : ink);
            final int half = Math.round(r * 0.5f);
            g.setBounds(Math.round(cx) - half, Math.round(cy) - half, Math.round(cx) + half, Math.round(cy) + half);
            canvas.save();
            if (mark == Mark.DOWNLOAD)
            {
                // The arrow of Send, turned down.
                canvas.rotate(180f, cx, cy);
            }
            g.draw(canvas);
            canvas.restore();
        }
    }
}
