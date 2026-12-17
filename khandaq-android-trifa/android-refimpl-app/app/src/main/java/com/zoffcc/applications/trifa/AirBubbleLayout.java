package com.zoffcc.applications.trifa;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.AnimationUtils;
import android.widget.LinearLayout;

import org.khandaq.messenger.R;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Arrays;

/**
 * KHANDAQ (01.12.2026, #102): the bubble of a message (design/DESIGN.md, "Bubbles: the conversation on every client"):
 * the column of its name, its private note, its forwarded line, its quote, its picture, its text and its meta, on the
 * ground {@link AirBubbleDrawable} draws. The row around it stays on the ground of the conversation, so whatever marks
 * a message (an open menu, the choice, the light) is the bubble's own fill and never the row's.
 *
 * <p>It is as wide as its content needs, at most as wide as it is given, and a picture, which fills it from edge to
 * edge, says its width. The words are measured once, in the widest the bubble may be; only what shows the width of the
 * bubble (the plate of a quote, the frame of the meta) is measured again in the width it takes. What stands above a
 * picture keeps the padding, and so does the caption under it ({@link AirEntryMetaLayout}).
 *
 * <p>A picture or a map (KHANDAQ, redesign v2, 16.12.2026, for dsg-media): it stands {@link #PICTURE_INSET_DP} in from
 * the sides of its bubble, from its top where nothing stands over it and from its bottom where nothing stands under
 * it, with corners of {@link #PICTURE_RADIUS_DP} (the bubble's 16 less the inset); the bubble's fill shows around it.
 * What stands over it or under it keeps the bubble's padding: a picture's frame learns how far in it stands
 * ({@link AirEntryMetaLayout#setInset}). Until the redesign it filled the bubble from edge to edge and the bubble's own
 * corners were cut out of it. The corners of the picture are cut out of what the children draw, in a saved layer, so
 * the bubble's fill shows in the cut; a bubble with a picture or a map draws in a hardware layer of its own, so the cut
 * is made once per content and scrolling moves the layer.
 *
 * <p>A large emoji has no bubble: while it is marked, the selected fill of its side lies under the emoji alone. Over a
 * bubble that is all picture lies the scrim while it is chosen or lit, and nothing while its menu is open: the scrim
 * of the menu leaves it out (AirMenuHighlightUi). A service line is a plate of its own colour and padding.
 *
 * <p>It extends LinearLayout for the children's layout params the row holders cast to; it measures and places the
 * children itself, and neither a padding nor a background a holder of the old bubbles gives it has an effect. The sizes
 * are the design's tokens in dp (AirBubbleTokensTest).
 */
public class AirBubbleLayout extends LinearLayout
{
    /** The padding of a bubble (redesign v2: the tokens {@code spacing.bubble-inline} and {@code bubble-block}). */
    static final int SIDE_DP = 12;
    static final int VERTICAL_DP = 9;
    /**
     * After the author's name (KHANDAQ, redesign v2, C06, W1: the kit's .km-author, 4; it was 2); after a note, a
     * forwarded line and a quote.
     */
    static final int AFTER_NAME_DP = 4;
    static final int AFTER_LINE_DP = 4;
    /** The padding of a service line's plate. */
    static final int LINE_SIDE_DP = 10;
    static final int LINE_VERTICAL_DP = 4;
    /** A bubble with a picture is at least this wide, its inset counted. */
    static final int PICTURE_MIN_DP = 120;
    /** How far a picture or a map stands in from the edges of its bubble, and the radius of its corners. */
    static final int PICTURE_INSET_DP = 4;
    static final int PICTURE_RADIUS_DP = 12;

    private static final int NO_LIMIT = 1 << 24;

    /** What a message stands as. */
    enum Kind
    {
        BUBBLE,
        EMOJI,
        LINE
    }

    private final AirBubbleDrawable ground = new AirBubbleDrawable();
    private final Rect groundBox = new Rect();
    private final Path corners = new Path();
    private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect pictureBox = new Rect();
    private final float[] pictureRadii = new float[8];
    private boolean cornersShaped;

    private Kind kind = Kind.BUBBLE;
    private AirBubbleFill fill = AirBubbleFill.OTHER;
    private int scrim = Color.TRANSPARENT;
    /** The child that fills the bubble from edge to edge: the map of a place, or the frame of a picture. */
    @Nullable
    private View edge;
    @Nullable
    private AirEntryMetaLayout frame;
    /** The picture is all there is in the bubble. */
    private boolean allPicture;

    private long messageId = -1L;
    private boolean chosen;
    private boolean menuOpen;
    private float menu;
    private float light;
    @Nullable
    private ValueAnimator menuFade;
    @Nullable
    private ValueAnimator lightFade;
    private final Runnable lightOut = () -> setLight(0f);

    public AirBubbleLayout(final Context context)
    {
        super(context);
        init();
    }

    public AirBubbleLayout(final Context context, @Nullable final AttributeSet attrs)
    {
        super(context, attrs);
        init();
    }

    public AirBubbleLayout(final Context context, @Nullable final AttributeSet attrs, final int defStyleAttr)
    {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init()
    {
        setOrientation(VERTICAL);
        setWillNotDraw(false);
        // The tips of the corners are cleared, never painted: whatever lies under the bubble shows there (the paint's
        // own colour does not count under CLEAR, only its coverage).
        cornerPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        ground.setCallback(this);
    }

    // ---- the look ----

    /**
     * The colours of {@code fill}, and the shape a message of {@code kind} stands in. The tips of the corners over a
     * picture are cut out (task 16, stage 3), so the ground of the conversation is no longer painted there.
     */
    void setLook(final Kind kind, final AirBubbleFill fill)
    {
        final Context context = getContext();
        this.fill = fill;
        setLook(kind, AirUi.color(context, fill.fill), AirUi.color(context, fill.selected),
                AirUi.color(context, R.color.kq_chat_ground), AirUi.color(context, R.color.kq_scrim));
    }

    /**
     * The same with the colours themselves: the fill, the selected one, the conversation's ground (no longer drawn: the
     * tips of a picture's corners are cut out) and the scrim.
     */
    void setLook(final Kind kind, final int fillColor, final int selectedColor, final int groundColor, final int scrim)
    {
        ground.setFills(kind == Kind.EMOJI ? Color.TRANSPARENT : fillColor, selectedColor);
        this.scrim = scrim;
        if (this.kind != kind)
        {
            this.kind = kind;
            requestLayout();
        }
    }

    Kind kind()
    {
        return kind;
    }

    AirBubbleFill fill()
    {
        return fill;
    }

    /** The corners of the bubble: of its place in its run, all round for what stands without one. */
    void setCorners(final float topStart, final float topEnd, final float bottomEnd, final float bottomStart)
    {
        ground.setCorners(topStart, topEnd, bottomEnd, bottomStart);
        cornersShaped = false;
    }

    /** The corners of the bubble as set: top start, top end, bottom end, bottom start. Read only. */
    float[] corners()
    {
        return ground.corners();
    }

    /** The shape of the ground, in the bubble's own coordinates. Read only. */
    Path shape()
    {
        return ground.shape();
    }

    /** Where the ground stands in the bubble: all of it, or the emoji alone. Read only. */
    Rect groundBox()
    {
        return groundBox;
    }

    AirBubbleDrawable ground()
    {
        return ground;
    }

    // ---- the marks: an open menu, the choice, the light ----

    /** The message the bubble shows now: another one than before begins unmarked. */
    void bindMessage(final long id)
    {
        if (messageId == id)
        {
            return;
        }
        messageId = id;
        stopFades();
        chosen = false;
        menuOpen = false;
        menu = 0f;
        light = 0f;
        remark();
    }

    /** Chosen in Select. */
    void setChosen(final boolean chosen)
    {
        if (this.chosen != chosen)
        {
            this.chosen = chosen;
            remark();
        }
    }

    boolean isChosen()
    {
        return chosen;
    }

    /** Its menu is up. */
    boolean isMenuOpen()
    {
        return menuOpen;
    }

    /** Its menu opens or closes: the selected fill comes and goes in the tap time, at once with reduced motion. */
    void setMenuOpen(final boolean open)
    {
        if (menuOpen == open)
        {
            return;
        }
        menuOpen = open;
        if (menuFade != null)
        {
            menuFade.cancel();
            menuFade = null;
        }
        final float target = open ? 1f : 0f;
        if (AirUi.reducedMotion() || !isAttachedToWindow())
        {
            menu = target;
            remark();
            return;
        }
        final ValueAnimator fade = ValueAnimator.ofFloat(menu, target);
        fade.setDuration(getResources().getInteger(R.integer.kq_dur_tap));
        fade.setInterpolator(AnimationUtils.loadInterpolator(getContext(), R.interpolator.kq_ease_out));
        fade.addUpdateListener(at -> {
            menu = (float) at.getAnimatedValue();
            remark();
        });
        menuFade = fade;
        fade.start();
    }

    /**
     * The light on a message that was brought into view: the selected fill in, for a while and out again over
     * {@code duration}; with reduced motion it stands still for as long.
     */
    void light(final long duration)
    {
        stopLight();
        if (AirUi.reducedMotion())
        {
            setLight(1f);
            postDelayed(lightOut, duration);
            return;
        }
        final ValueAnimator fade = ValueAnimator.ofFloat(0f, 1f, 1f, 0f);
        fade.setDuration(duration);
        fade.addUpdateListener(at -> setLight((float) at.getAnimatedValue()));
        lightFade = fade;
        fade.start();
    }

    private void setLight(final float light)
    {
        this.light = light;
        remark();
    }

    private void stopLight()
    {
        removeCallbacks(lightOut);
        if (lightFade != null)
        {
            lightFade.cancel();
            lightFade = null;
        }
    }

    private void stopFades()
    {
        stopLight();
        if (menuFade != null)
        {
            menuFade.cancel();
            menuFade = null;
        }
    }

    private void remark()
    {
        final float marked = Math.max(chosen ? 1f : 0f, light);
        ground.setSelected(Math.max(marked, menu));
        if (frame != null)
        {
            // As its menu comes the shade of a choice or a light goes, and is back as the menu goes.
            frame.setShade(scrim, allPicture ? marked * (1f - menu) : 0f);
        }
    }

    @Override
    protected void onDetachedFromWindow()
    {
        super.onDetachedFromWindow();
        // A row that is gone takes neither a half faded menu nor a light with it.
        stopFades();
        menu = menuOpen ? 1f : 0f;
        light = 0f;
        remark();
    }

    // ---- measuring ----

    private int dp(final int dp)
    {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private int side()
    {
        return kind == Kind.EMOJI ? 0 : dp(kind == Kind.LINE ? LINE_SIDE_DP : SIDE_DP);
    }

    private int vertical()
    {
        return kind == Kind.EMOJI ? 0 : dp(kind == Kind.LINE ? LINE_VERTICAL_DP : VERTICAL_DP);
    }

    /** How far the picture or the map on the bubble's edge stands in from it; 0 without one. */
    private int inset()
    {
        return cutsCorners() ? dp(PICTURE_INSET_DP) : 0;
    }

    /** Nothing stands under the picture or the map on the edge: the inset is its bottom. */
    private boolean endsWithEdge(@Nullable final View last)
    {
        return last != null && last == edge && (edge != frame || frame.isMetaOver());
    }

    private void findParts()
    {
        edge = null;
        frame = null;
        int shown = 0;
        for (int i = 0; i < getChildCount(); i++)
        {
            final View child = getChildAt(i);
            if (child instanceof AirEntryMetaLayout && frame == null)
            {
                frame = (AirEntryMetaLayout) child;
            }
            if (child.getVisibility() == GONE)
            {
                continue;
            }
            shown++;
            if (edge == null && (HelperLocationMessage.isMap(child)
                                 || (child == frame && frame.isPictured())))
            {
                edge = child;
            }
        }
        allPicture = frame != null && edge == frame && shown == 1 && frame.isMetaOver();
        if (frame != null)
        {
            // What stands under a picture keeps the bubble's padding from the bubble's edge.
            frame.setInset(edge == frame ? inset() : 0);
        }
        // A picture's corners are cut once per content in a layer of the bubble's own; any other bubble has none.
        final int layer = cutsCorners() ? LAYER_TYPE_HARDWARE : LAYER_TYPE_NONE;
        if (getLayerType() != layer)
        {
            setLayerType(layer, null);
        }
    }

    /** Whether the corners of a picture or a map on the bubble's edge are cut out of what it draws. */
    private boolean cutsCorners()
    {
        return edge != null && kind == Kind.BUBBLE;
    }

    /** The space over {@code child}, which stands under {@code above} (null for the first one). */
    private int over(final View child, @Nullable final View above)
    {
        if (above == null)
        {
            return child == edge ? inset() : vertical();
        }
        final int id = above.getId();
        if (id == R.id.air_entry_author || id == R.id.air_file_author)
        {
            return dp(AFTER_NAME_DP);
        }
        if (id == R.id.air_entry_note || id == R.id.air_entry_forward || id == R.id.chat_reply_quote_block)
        {
            return dp(AFTER_LINE_DP);
        }
        // Under a picture its caption keeps the padding.
        return above == edge ? vertical() : 0;
    }

    private static int heightSpec(final View child)
    {
        final int height = child.getLayoutParams().height;
        return height >= 0 ? MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
                           : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
    }

    private static int atMost(final int width)
    {
        return width >= NO_LIMIT / 2 ? MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                                     : MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST);
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
    {
        findParts();
        final int mode = MeasureSpec.getMode(widthMeasureSpec);
        final int limit = mode == MeasureSpec.UNSPECIFIED ? NO_LIMIT : MeasureSpec.getSize(widthMeasureSpec);
        final int sides = 2 * side();
        final int insets = 2 * inset();
        final int count = getChildCount();
        final boolean known = mode == MeasureSpec.EXACTLY || edge != null;
        int width = limit;
        if (mode != MeasureSpec.EXACTLY && edge != null)
        {
            final int wanted = edge == frame ? frame.pictureWidth(Math.max(0, limit - insets)) + insets : limit;
            width = Math.min(limit, Math.max(wanted, dp(PICTURE_MIN_DP)));
        }
        else if (!known)
        {
            int widest = 0;
            for (int i = 0; i < count; i++)
            {
                final View child = getChildAt(i);
                if (child.getVisibility() != GONE)
                {
                    child.measure(atMost(Math.max(0, limit - sides)), heightSpec(child));
                    widest = Math.max(widest, child.getMeasuredWidth());
                }
            }
            width = Math.min(limit, widest + sides);
        }
        int height = 0;
        View above = null;
        for (int i = 0; i < count; i++)
        {
            final View child = getChildAt(i);
            if (child.getVisibility() == GONE)
            {
                continue;
            }
            final int inner = Math.max(0, width - (child == edge ? insets : sides));
            // What shows the width of the bubble takes it; a name or a note stays as wide as its words.
            final boolean stretched = child == edge || child == frame || child.getId() == R.id.chat_reply_quote_block;
            if (known || (stretched && child.getMeasuredWidth() != inner))
            {
                child.measure(MeasureSpec.makeMeasureSpec(inner, stretched ? MeasureSpec.EXACTLY : MeasureSpec.AT_MOST),
                              heightSpec(child));
            }
            height += over(child, above) + child.getMeasuredHeight();
            above = child;
        }
        if (above != null && above != edge)
        {
            height += vertical();
        }
        else if (endsWithEdge(above))
        {
            height += inset();
        }
        setMeasuredDimension(resolveSize(Math.max(width, getSuggestedMinimumWidth()), widthMeasureSpec),
                             resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
    {
        final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        final int width = r - l;
        int y = 0;
        View above = null;
        for (int i = 0; i < getChildCount(); i++)
        {
            final View child = getChildAt(i);
            if (child.getVisibility() == GONE)
            {
                continue;
            }
            y += over(child, above);
            final int start = child == edge ? inset() : side();
            final int childWidth = child.getMeasuredWidth();
            final int left = rtl ? width - start - childWidth : start;
            child.layout(left, y, left + childWidth, y + child.getMeasuredHeight());
            y += child.getMeasuredHeight();
            above = child;
        }
        groundBox.set(0, 0, width, b - t);
        if (kind == Kind.EMOJI && frame != null && frame.getVisibility() != GONE)
        {
            frame.bodyBox(groundBox);
            groundBox.offset(frame.getLeft(), frame.getTop());
        }
        ground.setBounds(groundBox);
        cornersShaped = false;
        remark();
    }

    // ---- drawing ----

    @Override
    public void onRtlPropertiesChanged(final int layoutDirection)
    {
        super.onRtlPropertiesChanged(layoutDirection);
        if (ground != null)
        {
            ground.setLayoutDirection(layoutDirection);
            cornersShaped = false;
        }
    }

    @Override
    protected boolean verifyDrawable(@NonNull final Drawable who)
    {
        return who == ground || super.verifyDrawable(who);
    }

    @Override
    protected void onDraw(final Canvas canvas)
    {
        ground.draw(canvas);
        super.onDraw(canvas);
    }

    @Override
    protected void dispatchDraw(final Canvas canvas)
    {
        if (!cutsCorners())
        {
            super.dispatchDraw(canvas);
            return;
        }
        shapeCorners();
        // The cut clears what the children drew only, in a saved layer of the bubble's bounds: the bubble's fill,
        // drawn before them, shows in it. In the bubble's hardware layer this is drawn once per content.
        final int saved = canvas.saveLayer(0, 0, getWidth(), getHeight(), null);
        super.dispatchDraw(canvas);
        canvas.drawPath(corners, cornerPaint);
        canvas.restoreToCount(saved);
    }

    /** What of the four corners of the picture or the map lies outside its round. */
    private void shapeCorners()
    {
        if (cornersShaped)
        {
            return;
        }
        cornersShaped = true;
        corners.reset();
        edgePictureBox(pictureBox);
        if (pictureBox.isEmpty())
        {
            return;
        }
        final float radius = Math.min(dp(PICTURE_RADIUS_DP), Math.min(pictureBox.width(), pictureBox.height()) / 2f);
        Arrays.fill(pictureRadii, radius);
        AirBubbleDrawable.addTips(corners, pictureBox.left, pictureBox.top, pictureBox.right, pictureBox.bottom,
                                  pictureRadii);
    }

    /** Where the picture of the edge's frame, or the map, stands in the bubble. */
    private void edgePictureBox(final Rect out)
    {
        if (edge == null)
        {
            out.setEmpty();
            return;
        }
        if (edge == frame)
        {
            frame.pictureBox(out);
            out.offset(frame.getLeft(), frame.getTop());
            return;
        }
        out.set(edge.getLeft(), edge.getTop(), edge.getRight(), edge.getBottom());
    }

    /** Where the picture or the map on the bubble's edge stands in it, as last laid out; empty without one. */
    Rect pictureBox()
    {
        final Rect box = new Rect();
        edgePictureBox(box);
        return box;
    }

    // ---- what the old bubbles gave their views ----

    @Override
    public void setPadding(final int left, final int top, final int right, final int bottom)
    {
        // The padding is the bubble's own.
    }

    @Override
    public void setPaddingRelative(final int start, final int top, final int end, final int bottom)
    {
        // The padding is the bubble's own.
    }

    @Override
    @SuppressWarnings("deprecation")
    public void setBackgroundDrawable(@Nullable final Drawable background)
    {
        // The ground is the bubble's own.
    }
}
