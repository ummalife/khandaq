package com.zoffcc.applications.trifa;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.widget.ImageViewCompat;
import androidx.core.widget.TextViewCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign): the square tile at the start of a row. A person shows initials or a photo, a
 * group its initials or its photo on a single tile (redesign v2, X3 of the shots of W1: the kit's group tile has no
 * second tile behind it), a contact who has not answered yet is a dashed outline, saved messages carry a bookmark,
 * and our own tile is filled with the accent.
 *
 * <p>KHANDAQ (redesign v2, the kit's faces, 16.12.2026): a rounded square whose corners are 34 % of its side
 * (tokens.json ratio.avatar-corner), the initials at 36.5 % of it in their tone on a soft ground of the same tone,
 * no border but the dashed one of a contact not answered yet and the line of a tile that stands for no member; the
 * online dot of a person on its bottom end corner (docs/DESIGN-online-badge.md section 3, {@link #setPresence}).
 */
final class AirTileView extends FrameLayout
{
    enum Kind
    {
        PERSON,
        GROUP,
        PENDING,
        /** A group not joined yet, as the command line's "Join the group with this key": dashed, with the group glyph. */
        PENDING_GROUP,
        ME,
        SAVED,
        /**
         * KHANDAQ (testers' ideas, 0.2.67): the place of our photo where it may stay empty (the first launch): a
         * plus on the sunken ground in place of the initials, as the desktop draws it.
         */
        ADD_PHOTO,
        /**
         * KHANDAQ (tester 21.11, 8255): the author of a group entry nobody confirmed (one the history brought
         * without a signature over it, or one the group could not attribute): the plain tile, with neither initials
         * nor a tone, so it stands for no member.
         */
        UNCONFIRMED,
        /**
         * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5): a topic of a group, or General, in the list of its topics:
         * its glyph (its emoji, else the first letter of its title; General's "#") in the tone of its id, on the
         * sunken ground; never a photo.
         */
        TOPIC
    }

    private final ImageView photo;
    private final TextView initials;
    private final ImageView icon;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float radius;
    /** tokens.json ratio.avatar-corner: the corners of the tile as a part of its side, until a caller sets its own. */
    private final float cornerRatio;
    private boolean cornerSet;
    /** A caller sized the initials for a big tile (setLargeInitials); otherwise they follow the side. */
    private boolean initialsSet;
    private final float hairline;
    private final DashPathEffect dash;
    private final float presenceDot;
    private final float presenceRing;
    private Kind kind = Kind.PERSON;
    private int tone;
    private boolean photoShown;
    /** KHANDAQ (PRS-01): whether the online dot shows, how much of it (it fades), and the ground it is cut into. */
    private boolean presence;
    private float presenceAlpha;
    @ColorInt
    private int presenceGround;
    /** KHANDAQ (task 56, level 4): the dot's colour on a person's bar; null for live-dot of the palette in force. */
    @Nullable
    private Integer presenceInk;
    private ValueAnimator presenceFade;
    /**
     * KHANDAQ (task 56, level 5): your tile on a person's bar without a photo, its ground and its initials (the bar's
     * accent and the bar); null for the accent and on-accent of the palette in force.
     */
    @Nullable
    private Integer ownGround;
    @Nullable
    private Integer ownInk;

    public AirTileView(final Context context)
    {
        this(context, null);
    }

    public AirTileView(final Context context, final AttributeSet attrs)
    {
        super(context, attrs);
        setWillNotDraw(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        final Resources res = context.getResources();
        radius = res.getDimension(R.dimen.kq_radius_control);
        cornerRatio = ResourcesCompat.getFloat(res, R.dimen.kq_ratio_avatar_corner);
        hairline = res.getDimension(R.dimen.kq_stroke_hairline);
        presenceDot = res.getDimension(R.dimen.kq_size_presence_dot);
        presenceRing = res.getDimension(R.dimen.kq_stroke_focus);
        presenceGround = AirUi.color(context, R.color.kq_surface);
        dash = new DashPathEffect(new float[]{res.getDimension(R.dimen.air_dash_on),
                                              res.getDimension(R.dimen.air_dash_off)}, 0f);
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(hairline);

        photo = new ImageView(context);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        photo.setOutlineProvider(new ViewOutlineProvider()
        {
            @Override
            public void getOutline(final View view, final Outline outline)
            {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        photo.setClipToOutline(true);
        photo.setVisibility(View.GONE);
        addView(photo, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        initials = new TextView(context);
        TextViewCompat.setTextAppearance(initials, R.style.TextAppearance_KQ_Air_CaptionStrong);
        initials.setGravity(Gravity.CENTER);
        initials.setMaxLines(1);
        initials.setIncludeFontPadding(false);
        final int pad = res.getDimensionPixelSize(R.dimen.kq_space_2);
        initials.setPadding(pad, pad, pad, pad);
        final float caption = initials.getTextSize();
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(initials, Math.max(1, Math.round(caption * 0.7f)),
                                                                   Math.max(2, Math.round(caption)), 1,
                                                                   TypedValue.COMPLEX_UNIT_PX);
        addView(initials, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        icon = new ImageView(context);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        final int iconSize = res.getDimensionPixelSize(R.dimen.kq_size_icon_small);
        addView(icon, new LayoutParams(iconSize, iconSize, Gravity.CENTER));

        bind(Kind.PERSON, "", 0);
    }

    /** KHANDAQ (task 20): the corners of a tile larger than a row's, as your photo at the head of My profile. */
    void setCornerRadius(final float cornerRadius)
    {
        cornerSet = true;
        radius = cornerRadius;
        photo.invalidateOutline();
        invalidate();
    }

    @Override
    protected void onSizeChanged(final int width, final int height, final int oldWidth, final int oldHeight)
    {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        final int side = Math.min(width, height);
        if (side <= 0)
        {
            return;
        }
        if (!cornerSet)
        {
            radius = side * cornerRatio;
            photo.invalidateOutline();
        }
        if (!initialsSet)
        {
            // The kit's initials: 36.5 % of the side, down to 70 % of that for three letters or a wide script.
            final float most = side * INITIALS_PART;
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(initials, Math.max(1, Math.round(most * 0.7f)),
                                                                       Math.max(2, Math.round(most)), 1,
                                                                       TypedValue.COMPLEX_UNIT_PX);
        }
    }

    /** The kit's initials, as a part of the tile's side. */
    static final float INITIALS_PART = 0.365f;
    /** How much of its tone the soft ground of a tile with initials takes over the surface (tone text keeps 4.5:1). */
    static final float TONE_GROUND = 0.14f;
    /** The online dot as a part of the side on a tile smaller than a row's (10 on a 40 tile, 12 on the row's 48). */
    static final float PRESENCE_PART = 0.25f;

    /**
     * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 3, redesign v2): the online dot of a person, a disc of
     * live-dot on the tile's bottom end corner with a ring of {@code ground}, the colour the tile stands on, so it holds on
     * a photo; inside the tile's square, mirrored right to left. It comes and goes with a fade of the tap time when
     * {@code animate}, at once with reduced motion. Status dots never pulse.
     */
    void setPresence(final boolean shown, @ColorInt final int ground, final boolean animate)
    {
        presenceInk = null;
        showPresence(shown, ground, animate);
    }

    /**
     * KHANDAQ (task 56, level 4): {@link #setPresence(boolean, int, boolean)} on a person's bar: the ring of the bar
     * ({@code ground}) and the dot in {@code dot}, the bar's online (AirBars.LIVE).
     */
    void setPresence(final boolean shown, @ColorInt final int ground, @ColorInt final int dot, final boolean animate)
    {
        presenceInk = dot;
        showPresence(shown, ground, animate);
    }

    /**
     * KHANDAQ (task 56, PARITY APP-15, Android level 5, design/DESIGN.md "Colours of the whole app"): your tile on a
     * person's bar (AirBars.you): without a photo its ground {@code ground} and its initials {@code ink}, in place of
     * the accent and on-accent, which can be the colour of the bar; they stay as the tile is bound again. Only a tile
     * of {@link Kind#ME} takes them.
     */
    void setOwnColours(@ColorInt final int ground, @ColorInt final int ink)
    {
        ownGround = ground;
        ownInk = ink;
        if (kind == Kind.ME)
        {
            initials.setTextColor(ink);
        }
        invalidate();
    }

    @ColorInt
    int presenceDotColour()
    {
        return presenceInk != null ? presenceInk : AirUi.color(getContext(), R.color.kq_live_dot);
    }

    @ColorInt
    int presenceGround()
    {
        return presenceGround;
    }

    private void showPresence(final boolean shown, @ColorInt final int ground, final boolean animate)
    {
        presenceGround = ground;
        if (shown == presence)
        {
            invalidate();
            return;
        }
        presence = shown;
        if (presenceFade != null)
        {
            presenceFade.cancel();
            presenceFade = null;
        }
        final float target = shown ? 1f : 0f;
        if (!animate || AirUi.reducedMotion() || !isAttachedToWindow())
        {
            presenceAlpha = target;
            invalidate();
            return;
        }
        presenceFade = ValueAnimator.ofFloat(presenceAlpha, target);
        presenceFade.setDuration(AirUi.duration(getContext(), R.integer.kq_dur_tap));
        presenceFade.addUpdateListener(animation -> {
            presenceAlpha = (float) animation.getAnimatedValue();
            invalidate();
        });
        presenceFade.start();
    }

    boolean presenceShown()
    {
        return presence;
    }

    @Override
    protected void onDetachedFromWindow()
    {
        if (presenceFade != null)
        {
            presenceFade.cancel();
            presenceFade = null;
            presenceAlpha = presence ? 1f : 0f;
        }
        super.onDetachedFromWindow();
    }

    /** Sets what the tile stands for. A photo, if any, is loaded into {@link #photoView()} afterwards. */
    void bind(final Kind next, final String title, final int tone)
    {
        kind = next;
        this.tone = tone;
        showPhoto(false);
        final Context context = getContext();
        switch (next)
        {
            case PENDING:
            case PENDING_GROUP:
                initials.setVisibility(View.GONE);
                icon.setVisibility(View.VISIBLE);
                icon.setImageResource(next == Kind.PENDING_GROUP ? R.drawable.kq_ic_users : R.drawable.kq_ic_user_plus);
                ImageViewCompat.setImageTintList(icon, android.content.res.ColorStateList.valueOf(
                        AirUi.color(context, R.color.kq_ink_3)));
                break;
            case SAVED:
                initials.setVisibility(View.GONE);
                icon.setVisibility(View.VISIBLE);
                icon.setImageResource(R.drawable.kq_ic_bookmark);
                ImageViewCompat.setImageTintList(icon, android.content.res.ColorStateList.valueOf(
                        AirUi.color(context, R.color.kq_accent)));
                break;
            case ADD_PHOTO:
                initials.setVisibility(View.GONE);
                icon.setVisibility(View.VISIBLE);
                icon.setImageResource(R.drawable.kq_ic_plus);
                ImageViewCompat.setImageTintList(icon, android.content.res.ColorStateList.valueOf(
                        AirUi.color(context, R.color.kq_ink_2)));
                break;
            case UNCONFIRMED:
                initials.setVisibility(View.GONE);
                icon.setVisibility(View.GONE);
                break;
            case TOPIC:
                // The glyph itself is the title given.
                icon.setVisibility(View.GONE);
                initials.setVisibility(View.VISIBLE);
                initials.setText(title);
                initials.setTextColor(AirUi.toneColor(context, tone));
                break;
            case ME:
                icon.setVisibility(View.GONE);
                initials.setVisibility(View.VISIBLE);
                initials.setText(AirModel.Initials.from(title));
                initials.setTextColor(ownInk != null ? ownInk : AirUi.color(context, R.color.kq_on_accent));
                break;
            case GROUP:
            case PERSON:
            default:
                icon.setVisibility(View.GONE);
                initials.setVisibility(View.VISIBLE);
                initials.setText(AirModel.Initials.from(title));
                initials.setTextColor(AirUi.toneColor(context, tone));
                break;
        }
        invalidate();
    }

    ImageView photoView()
    {
        return photo;
    }

    /**
     * KHANDAQ (calls stage, 26.11): initials in proportion to a big tile (the person of an audio call, 112 or 128
     * dp) instead of the caption size of the tiles in the lists. Up to maxPx, down to 70 % of it.
     */
    void setLargeInitials(final float maxPx)
    {
        initialsSet = true;
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(initials, Math.max(1, Math.round(maxPx * 0.7f)),
                                                                   Math.max(2, Math.round(maxPx)), 1,
                                                                   TypedValue.COMPLEX_UNIT_PX);
    }

    /**
     * KHANDAQ (0.2.60): Khandaq Community's tile is the app's icon (the owner's rule, 2026-11-18), on every screen
     * that shows the group, in place of its initials, as a photo is. Called after {@link #bind}.
     */
    void showCommunityLogo()
    {
        photo.setImageResource(R.drawable.kq_community_tile);
        showPhoto(true);
    }

    /** A loaded photo covers the initials; without one the initials come back. */
    void showPhoto(final boolean shown)
    {
        photoShown = shown && !glyphOnly();
        photo.setVisibility(photoShown ? View.VISIBLE : View.GONE);
        if (!glyphOnly())
        {
            initials.setVisibility(photoShown ? View.GONE : View.VISIBLE);
        }
        invalidate();
    }

    Kind kind()
    {
        return kind;
    }

    /** Someone or something not answered yet: a dashed outline and no fill. */
    private boolean pending()
    {
        return kind == Kind.PENDING || kind == Kind.PENDING_GROUP;
    }

    /** A tile that shows its glyph, or nothing at all, never a photo or initials. */
    private boolean glyphOnly()
    {
        return pending() || kind == Kind.SAVED || kind == Kind.ADD_PHOTO || kind == Kind.UNCONFIRMED
               || kind == Kind.TOPIC;
    }

    @Override
    protected void onDraw(final Canvas canvas)
    {
        super.onDraw(canvas);
        final Context context = getContext();
        final float inset = hairline / 2f;
        rect.set(inset, inset, getWidth() - inset, getHeight() - inset);

        if (pending())
        {
            return;
        }
        fill.setColor(kind == Kind.ME && ownGround != null ? ownGround : ground(context, kind, tone));
        canvas.drawRoundRect(rect, radius, radius, fill);
    }

    /**
     * The ground of a tile (redesign v2, the kit's faces): ours in the accent (on a person's bar the ground of
     * {@link #setOwnColours}); a person and a group in the soft ground of their tone, under the initials in that tone;
     * Saved Messages on the selected tint under its accent bookmark; a tile that stands for no member and the plus of a
     * photo to add on the sunken ground. A photo covers it.
     */
    @ColorInt
    static int ground(final Context context, final Kind kind, final int tone)
    {
        switch (kind)
        {
            case ME:
                return AirUi.color(context, R.color.kq_accent);
            case PERSON:
            case GROUP:
                return toneGround(context, tone);
            case SAVED:
                return AirUi.color(context, R.color.kq_selected);
            default:
                return AirUi.color(context, R.color.kq_sunken);
        }
    }

    /** The soft ground of a tone: {@link #TONE_GROUND} of it over the surface of the palette in force. */
    @ColorInt
    static int toneGround(final Context context, final int tone)
    {
        return ColorUtils.blendARGB(AirUi.color(context, R.color.kq_surface), AirUi.toneColor(context, tone),
                                    TONE_GROUND);
    }

    @Override
    protected void dispatchDraw(final Canvas canvas)
    {
        super.dispatchDraw(canvas);
        final Context context = getContext();
        // The kit's faces have no border: only a contact not answered yet keeps its dashed outline, and the plain tile
        // of an author nobody confirmed its line, so that it stands apart from the ground with neither tone nor initials.
        if (pending() || kind == Kind.UNCONFIRMED)
        {
            stroke.setPathEffect(pending() ? dash : null);
            stroke.setColor(AirUi.color(context, pending() ? R.color.kq_line_strong : R.color.kq_line));
            canvas.drawRoundRect(rect, radius, radius, stroke);
        }
        if (presenceAlpha > 0f)
        {
            drawPresence(canvas);
        }
    }

    private void drawPresence(final Canvas canvas)
    {
        final float side = Math.min(getWidth(), getHeight());
        final float dot = Math.min(presenceDot, side * PRESENCE_PART);
        final float outer = dot / 2f + presenceRing;
        final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        final float cx = rtl ? outer : getWidth() - outer;
        final float cy = getHeight() - outer;
        final int alpha = Math.round(255 * presenceAlpha);
        fill.setColor(presenceGround);
        fill.setAlpha(Math.round(Color.alpha(presenceGround) * presenceAlpha));
        canvas.drawCircle(cx, cy, outer, fill);
        fill.setColor(presenceDotColour());
        fill.setAlpha(alpha);
        canvas.drawCircle(cx, cy, dot / 2f, fill);
        fill.setAlpha(255);
    }
}
