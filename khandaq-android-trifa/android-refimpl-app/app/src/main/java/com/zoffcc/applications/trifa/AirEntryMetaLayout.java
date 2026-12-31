package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.text.Layout;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (owner, 28.11.2026; #102, 01.12.2026): the meta of a bubble, the "edited" word, the time and the mark of our
 * own, at the end edge of the bubble's bottom (design/DESIGN.md, "Bubbles: the conversation on every client"). It ends
 * the last line of the text, on its baseline, when that line leaves {@link #GAP_TO_TEXT_DP} and the meta free within
 * the widest bubble: a bubble narrower than that grows for it. Otherwise it takes a line of its own right under the
 * text, at the same edge. The line is the text's own laid-out one (android.text.Layout), never a count of characters; a
 * last paragraph that runs against the interface ends at the far edge, so its meta always takes the next line. Read
 * more and Retry stand under the text at the start edge, and the meta shares their line when the same room is left.
 *
 * <p>Measured with a limit it is as wide as the text and the meta need: the text is broken in the limit, once, and
 * what it leaves empty beside its widest line is cut off, so nothing is laid out again when the bubble takes a width of
 * its own. Only paragraphs of both directions in one text (each stands at its own side) are laid out again for it.
 *
 * <p>A body that is no text (a file, a voice note, a call row) has the meta beside it, level with its bottom, or under
 * it when it leaves less than the gap; it never runs under the meta. A file may name a line of its own the meta ends
 * instead ({@link #setMetaAnchor}, redesign v2): by the rule of the text, else beside or under it as before. Under a
 * picture the actions of a file (Save to phone, Cancel) are its last line, and the meta ends it on their baseline when
 * their words leave it the gap, else it takes the line under them (inbox #228). Over a picture with nothing under it
 * the meta
 * stands on a plate of its own ({@link Place#OVER}), under a large emoji too ({@link Place#UNDER}).
 *
 * <p>The children are the body, then the meta pieces, found by id: {@code air_entry_edited}, {@code date_time},
 * {@code m_icon}; the row of Read more and Retry ({@code air_entry_meta}) and the length of a video
 * ({@code air_media_length}) when the layout has them. The body is the text itself, or a view whose last line may be a
 * text of the entry ({@link #setTailText}, the caption of a photo). It extends LinearLayout only so that its children
 * keep the LinearLayout.LayoutParams the row holders cast to; it measures and places them itself. The sizes are the
 * design's tokens in dp (AirBubbleTokensTest).
 */
public class AirEntryMetaLayout extends LinearLayout
{
    /** Between the end of the text, or the body, and the meta. */
    static final int GAP_TO_TEXT_DP = 8;
    /** Between the pieces of the meta: the edited word, the time and the mark. */
    static final int GAP_IN_META_DP = 4;
    /** The padding of a bubble, which what stands under its picture keeps (redesign v2: 12 by 9). */
    static final int UNDER_PICTURE_SIDE_DP = 12;
    static final int UNDER_PICTURE_BOTTOM_DP = 9;
    /**
     * Under a picture its bubble sets in (AirBubbleLayout.PICTURE_INSET_DP), the side of a caption, a file's state and
     * the meta from the bubble's edge: the kit's padding 4 of the picture and 6 of its caption (redesign v2, owner's
     * choice through main, 16.12.2026).
     */
    static final int INSET_PICTURE_SIDE_DP = 10;
    /** The plate of the meta over a picture: from the picture's bottom and end edge, and its padding. */
    static final int MEDIA_PLATE_INSET_DP = 6;
    static final int MEDIA_PLATE_SIDE_DP = 6;
    static final int MEDIA_PLATE_VERTICAL_DP = 2;
    /** The service plate of the meta under a large emoji: from the emoji, its padding and its radius. */
    static final int SERVICE_PLATE_GAP_DP = 2;
    static final int SERVICE_PLATE_SIDE_DP = 10;
    static final int SERVICE_PLATE_VERTICAL_DP = 4;
    static final int SERVICE_PLATE_RADIUS_DP = 16;
    /**
     * KHANDAQ (inbox #134): the widest an elastic body (a voice note) gets, as on iOS (ChatVoiceMessageView.widest):
     * as wide as a photo at most, so its wave is no longer than the thumb goes. A tablet's bubble of 520 stretched it.
     */
    static final int ELASTIC_WIDEST_DP = 240;

    /** Wider than any screen, for a measure without a limit. */
    private static final int NO_LIMIT = 1 << 24;

    /**
     * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): a picture that keeps what it draws clear of the plate of the meta
     * over it, as the grid of an album keeps its cells' marks clear of the time.
     */
    interface PlateOverPicture
    {
        /** The plate of the meta over the picture, in the picture's own space; null while the meta stands elsewhere. */
        void plateOver(@Nullable Rect plate);
    }

    /** Where the meta goes. */
    enum Place
    {
        /** By the body: the last line of a text, beside everything else. */
        BY_BODY,
        /** Over the picture the body is, on a plate at its bottom end corner. */
        OVER,
        /** Under the large emoji the body is, on a plate at its end edge. */
        UNDER
    }

    @Nullable
    private TextView tailText;
    @Nullable
    private TextView tailMark;
    private boolean textBody = true;
    private Place place = Place.BY_BODY;
    /** The body takes all the width it can get, up to {@link #ELASTIC_WIDEST_DP} (a voice note): the meta its room. */
    private boolean elastic;
    /** A picture from edge to edge at the start of the body, and the size it wants; null for none. */
    @Nullable
    private View picture;
    private int pictureWidth;
    private int pictureHeight;
    /** The state and the actions of a file inside the body: under its picture they keep the padding of the bubble. */
    @Nullable
    private View row;
    /** A large emoji of ours stands at the end edge of what it and its meta take. */
    private boolean bodyAtEnd;
    /** How far this frame of a picture stands in from the sides of its bubble (AirBubbleLayout, redesign v2). */
    private int inset;
    /** A line inside a body that is no text whose end the meta takes when it fits there (a file's size line). */
    @Nullable
    private TextView metaAnchor;

    private final Paint platePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadePaint = new Paint();
    private final RectF plate = new RectF();
    private final Rect shownPicture = new Rect();
    private int shadeColor = Color.TRANSPARENT;
    private float shade;

    // What the last measure decided, for the layout pass after it.
    private View body;
    private TextView edited;
    private TextView time;
    private View mark;
    private View actions;
    private View length;
    /** KHANDAQ (redesign v2, C03): the bubble's reactions while they stand here, the first piece of the meta. */
    @Nullable
    private AirReactionsLayout reactions;
    private final View[] pieces = new View[4];
    /** The reactions of the bubble this meta is in (adoptReactions), and where its row holds them under the bubble. */
    @Nullable
    private AirReactionsLayout adopted;
    @Nullable
    private ViewGroup reactionsHome;
    private int reactionsHomeIndex;
    @Nullable
    private ViewGroup.LayoutParams reactionsHomeParams;
    /** A photo or a video with no caption under it keeps its reactions under the bubble whatever the place. */
    private boolean reactionsUnder;
    @Nullable
    private TextView measuredTail;
    private boolean metaOnLastLine;
    private boolean metaOnOwnLine;
    private boolean metaBesideActions;
    private boolean metaOnAnchor;
    /** KHANDAQ (inbox #228): the meta at the end of the line of the file's actions under its picture. */
    private boolean metaOnRowActions;
    /** The actions of the file under its picture, its last line, as the last measure found them. */
    @Nullable
    private ViewGroup rowWords;
    private int metaWidth;
    private int metaAbove;
    private int metaBelow;
    private int topShift;
    private int contentWidth;
    private int contentHeight;

    // The lines of the text as last laid out, kept by the layout they were read from.
    @Nullable
    private Layout readLayout;
    private boolean readRtl;
    private int widestLine;
    private int lastLine;
    /** Every line starts at one side, so the text keeps its breaks whatever width the bubble takes. */
    private boolean oneSided;
    private boolean startsRight;
    private boolean lastAgainst;
    // The limit the text was broken in, and the layout that came of it.
    private int brokenIn = -1;
    @Nullable
    private Layout brokenLayout;
    /** The measure before this one, in the widest the bubble may be, measured the text and read its lines. */
    private boolean justRead;

    public AirEntryMetaLayout(final Context context)
    {
        super(context);
        init();
    }

    public AirEntryMetaLayout(final Context context, @Nullable final AttributeSet attrs)
    {
        super(context, attrs);
        init();
    }

    public AirEntryMetaLayout(final Context context, @Nullable final AttributeSet attrs, final int defStyleAttr)
    {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init()
    {
        setOrientation(VERTICAL);
        platePaint.setColor(Color.TRANSPARENT);
        shadePaint.setColor(Color.TRANSPARENT);
        // The plate of the meta is drawn between the children.
        setWillNotDraw(true);
    }

    /**
     * A text inside the body whose last line is the bottom of the body (the caption under a photo): while it shows,
     * the meta follows its last line as it follows the text of a text entry, and the body keeps the whole width.
     */
    void setTailText(@Nullable final TextView text)
    {
        if (tailText != text)
        {
            tailText = text;
            requestLayout();
        }
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): a line under the tail text, the bottom of the body
     * while it shows with it (the mark of a caption of ours that did not go with its file): the meta follows its line
     * in place of the tail text's last line. Null for none.
     */
    void setTailMark(@Nullable final TextView mark)
    {
        if (tailMark != mark)
        {
            tailMark = mark;
            requestLayout();
        }
    }

    /**
     * Whether a body that is a TextView reads as a text, the meta following its last line (the default), or as a
     * block the meta stands beside, as a file card: the call row, whose words are the label of the call.
     */
    void setTextBody(final boolean text)
    {
        if (textBody != text)
        {
            textBody = text;
            requestLayout();
        }
    }

    /** Where the meta goes; the body at its end edge for a large emoji of ours. */
    void setPlace(final Place place, final boolean bodyAtEnd)
    {
        if (this.place != place || this.bodyAtEnd != bodyAtEnd)
        {
            this.place = place;
            this.bodyAtEnd = bodyAtEnd;
            requestLayout();
        }
        homeReactions();
    }

    /**
     * KHANDAQ (redesign v2, C03; design/DESIGN.md, Reactions): the reactions of the bubble this meta is in, its row's
     * reactions_row. On the phones they stand here, the first piece of the meta, before the edited word, the time and
     * our mark, while the meta stands by the body ({@link Place#BY_BODY}); under a large emoji ({@link Place#UNDER}),
     * over a picture ({@link Place#OVER}) and with a photo or a video without a caption ({@link #setReactionsUnder}),
     * whose meta stands on a plate with no room for them, they go back under the bubble, where the row holds them. Null
     * for none.
     */
    void adoptReactions(@Nullable final AirReactionsLayout chips)
    {
        if (adopted != chips)
        {
            adopted = chips;
            reactionsHome = null;
            if (chips != null && chips.getParent() instanceof ViewGroup && chips.getParent() != this)
            {
                reactionsHome = (ViewGroup) chips.getParent();
                reactionsHomeIndex = reactionsHome.indexOfChild(chips);
                reactionsHomeParams = chips.getLayoutParams();
            }
        }
        homeReactions();
    }

    /**
     * A photo, a video, a circle or an album with no caption: its reactions stay under the bubble, as on the desktop,
     * also while the meta stands on the line of the file's actions under the picture.
     */
    void setReactionsUnder(final boolean under)
    {
        reactionsUnder = under;
        homeReactions();
    }

    /** Whether the reactions stand here, in the meta, rather than under the bubble. */
    boolean reactionsInside()
    {
        return place == Place.BY_BODY && !reactionsUnder;
    }

    /** The adopted reactions where the place of the meta says: here before the meta, or back under the bubble. */
    private void homeReactions()
    {
        final AirReactionsLayout chips = adopted;
        if (chips == null || reactionsHome == null)
        {
            return;
        }
        final boolean here = reactionsInside();
        final ViewParent parent = chips.getParent();
        if (here && parent != this)
        {
            if (parent instanceof ViewGroup)
            {
                ((ViewGroup) parent).removeView(chips);
            }
            // After the body, so the words come first to TalkBack, then the chips, then the rest of the meta.
            addView(chips, Math.min(1, getChildCount()), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        else if (!here && parent != reactionsHome)
        {
            if (parent instanceof ViewGroup)
            {
                ((ViewGroup) parent).removeView(chips);
            }
            reactionsHome.addView(chips, Math.min(reactionsHomeIndex, reactionsHome.getChildCount()),
                                  reactionsHomeParams);
        }
        chips.setInside(here);
    }

    /** A body that takes all the width it can get, up to {@link #ELASTIC_WIDEST_DP}, leaves the meta its room. */
    void setElastic(final boolean elastic)
    {
        if (this.elastic != elastic)
        {
            this.elastic = elastic;
            requestLayout();
        }
    }

    /** The state and the actions of a file, inside the body. */
    void setRow(@Nullable final View row)
    {
        if (this.row != row)
        {
            this.row = row;
            requestLayout();
        }
    }

    /**
     * KHANDAQ (redesign v2, for dsg-media): a line inside a body that is no text which the meta ends, as it ends the
     * last line of a text: on its last baseline at its end edge, when that line leaves {@link #GAP_TO_TEXT_DP} and the
     * meta free (the body grows for it within the widest bubble). When it does not, or the line is not shown, the
     * meta stands beside or under the body as without one. Not for a text, a caption, a voice note (elastic) or the
     * row under a picture, which have their own places; null for none.
     */
    void setMetaAnchor(@Nullable final TextView line)
    {
        if (metaAnchor != line)
        {
            metaAnchor = line;
            requestLayout();
        }
    }

    /**
     * KHANDAQ (0.2.115 regression pass, 19.12.2026): puts {@code words} on a line the meta may end
     * ({@link #setMetaAnchor}), and asks for a layout when they are not the words it put there last. The line is as
     * wide as its row: new words of the same height take its place with no layout of their own (TextView makes its
     * text layout again in place), and the meta kept the end the old words left it, over longer ones (the size of a
     * file that changed on the way). The same words ask for nothing, as a file under way is drawn each second; null
     * is no words, as the empty text is.
     */
    static void setAnchorWords(final TextView line, @Nullable final CharSequence words)
    {
        final String now = (words == null) ? "" : words.toString();
        line.setText(words);
        if (!now.equals(line.getTag(R.id.air_entry_anchor_words)))
        {
            line.setTag(R.id.air_entry_anchor_words, now);
            line.requestLayout();
        }
    }

    /**
     * The picture the body starts with, from edge to edge, and the size it wants; null for none. A narrower bubble
     * takes it down in proportion; {@code height} of a picture that has its own for each width is not positive.
     */
    void setPicture(@Nullable final View picture, final int width, final int height)
    {
        if (this.picture != picture || pictureWidth != width || pictureHeight != height)
        {
            this.picture = picture;
            pictureWidth = width;
            pictureHeight = height;
            if (picture != null)
            {
                picture.requestLayout();
            }
            requestLayout();
        }
    }

    /**
     * How far the bubble sets this frame of a picture in from its sides (AirBubbleLayout.PICTURE_INSET_DP; 0 for any
     * other frame): what stands under the picture keeps the bubble's padding from the bubble's edge. Set while the
     * bubble measures, before it measures this frame, so it asks for no layout of its own.
     */
    void setInset(final int px)
    {
        if (inset != px)
        {
            inset = px;
            forceLayout();
        }
    }

    /** Where the picture stands in this frame, as last laid out; the body when the frame knows none. */
    void pictureBox(final Rect out)
    {
        out.set(shownPicture);
    }

    /** The body starts with a picture that fills its frame from edge to edge. */
    boolean isPictured()
    {
        return picture != null;
    }

    /** How wide the picture is in a bubble at most {@code limit} wide. */
    int pictureWidth(final int limit)
    {
        return Math.min(limit, pictureWidth);
    }

    /** The plate of the meta, for {@link Place#OVER} and {@link Place#UNDER}. */
    void setPlateColor(final int color)
    {
        if (platePaint.getColor() != color)
        {
            platePaint.setColor(color);
            invalidate();
        }
    }

    /** Over the picture, under its meta: how much of {@code color} shows, while the message is chosen or lit. */
    void setShade(final int color, final float amount)
    {
        if (shadeColor != color || shade != amount)
        {
            shadeColor = color;
            shade = amount;
            shadePaint.setColor(ColorUtils.setAlphaComponent(color, Math.round(Color.alpha(color) * amount)));
            invalidate();
        }
    }

    /** Whether the meta stands on a plate over the picture: the picture is all there is. */
    boolean isMetaOver()
    {
        return place == Place.OVER;
    }

    /** Whether the last layout pass put the meta on the last line of the text (for tests and the screenshots). */
    boolean isMetaOnLastLine()
    {
        return metaOnLastLine;
    }

    /** Whether the meta stands on a line of its own under a text or a body. */
    boolean isMetaOnOwnLine()
    {
        return metaOnOwnLine;
    }

    /** Whether the meta shares the line of Read more and Retry. */
    boolean isMetaBesideActions()
    {
        return metaBesideActions;
    }

    /** Whether the last layout pass put the meta at the end of the anchor line ({@link #setMetaAnchor}). */
    boolean isMetaOnAnchor()
    {
        return metaOnAnchor;
    }

    /** KHANDAQ (inbox #228): whether the meta ends the line of a file's actions under its picture. */
    boolean isMetaOnRowActions()
    {
        return metaOnRowActions;
    }

    // ---- the rule ----

    /**
     * Whether a meta {@code metaWidth} wide fits on the last line of {@code layout} with the gap before it: the
     * room between the line and the trailing edge of the text's box ({@code boxWidth} wide, the layout starting
     * {@code layoutLeft} into it), the right edge in a left-to-right screen and the left one in a right-to-left one.
     */
    static boolean fitsOnLastLine(@Nullable final Layout layout, final int layoutLeft, final int boxWidth,
                                  final boolean rtlScreen, final int metaWidth, final int gap)
    {
        if (layout == null || layout.getLineCount() == 0)
        {
            return false;
        }
        final int last = layout.getLineCount() - 1;
        if (layout.getParagraphDirection(last) != (rtlScreen ? Layout.DIR_RIGHT_TO_LEFT : Layout.DIR_LEFT_TO_RIGHT))
        {
            // It ends at the far edge, however short it is.
            return false;
        }
        final float room = rtlScreen ? layoutLeft + layout.getLineLeft(last)
                                     : boxWidth - (layoutLeft + layout.getLineRight(last));
        return room >= gap + metaWidth;
    }

    // ---- measuring ----

    private void findChildren()
    {
        body = null;
        edited = null;
        time = null;
        mark = null;
        actions = null;
        length = null;
        reactions = null;
        for (int i = 0; i < getChildCount(); i++)
        {
            final View child = getChildAt(i);
            final int id = child.getId();
            if (id == R.id.air_entry_edited && child instanceof TextView)
            {
                edited = (TextView) child;
            }
            else if (id == R.id.date_time && child instanceof TextView)
            {
                time = (TextView) child;
            }
            else if (id == R.id.m_icon)
            {
                mark = child;
            }
            else if (id == R.id.air_entry_meta)
            {
                actions = child;
            }
            else if (id == R.id.air_media_length)
            {
                length = child;
            }
            else if (id == R.id.reactions_row && child instanceof AirReactionsLayout)
            {
                reactions = (AirReactionsLayout) child;
            }
            else if (body == null)
            {
                body = child;
            }
        }
        pieces[0] = reactions;
        pieces[1] = edited;
        pieces[2] = time;
        pieces[3] = mark;
    }

    private static boolean shown(@Nullable final View view)
    {
        return view != null && view.getVisibility() != GONE;
    }

    private boolean metaShown()
    {
        return shown(reactions) || shown(edited) || shown(time) || shown(mark);
    }

    /** The text the meta follows: the body when it is one, else the tail text while it shows inside the body. */
    @Nullable
    private TextView tail()
    {
        if (!shown(body))
        {
            return null;
        }
        if (body instanceof TextView)
        {
            return textBody ? (TextView) body : null;
        }
        if (!shownInBody(tailText))
        {
            return null;
        }
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): the mark under the tail text, while both show.
        return shownInBody(tailMark) ? tailMark : tailText;
    }

    /** {@code view} is inside the body and shows, every view between them shown. */
    private boolean shownInBody(@Nullable final View view)
    {
        if (view == null || view.getVisibility() != VISIBLE)
        {
            return false;
        }
        ViewParent parent = view.getParent();
        while (parent instanceof View)
        {
            if (parent == body)
            {
                return true;
            }
            if (((View) parent).getVisibility() != VISIBLE)
            {
                return false;
            }
            parent = parent.getParent();
        }
        return false;
    }

    private int dp(final int dp)
    {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private static int unspecified()
    {
        return MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
    }

    private static int width(final int limit, final boolean exact)
    {
        return limit >= NO_LIMIT ? unspecified()
                                 : MeasureSpec.makeMeasureSpec(limit, exact ? MeasureSpec.EXACTLY
                                                                            : MeasureSpec.AT_MOST);
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
    {
        findChildren();
        if (body == null)
        {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }
        final int mode = MeasureSpec.getMode(widthMeasureSpec);
        final boolean exact = mode == MeasureSpec.EXACTLY;
        final int sides = getPaddingLeft() + getPaddingRight();
        final int limit = mode == MeasureSpec.UNSPECIFIED ? NO_LIMIT
                                                          : Math.max(0, MeasureSpec.getSize(widthMeasureSpec) - sides);

        // The meta: the pieces in a row, 4 apart, and how far it reaches above and below the time's baseline.
        metaWidth = 0;
        int count = 0;
        for (final View piece : pieces)
        {
            if (shown(piece))
            {
                // As the layout sizes them: the words as wide as they are, the mark at its own size.
                measureChild(piece, widthMeasureSpec, unspecified());
                metaWidth += piece.getMeasuredWidth();
                count++;
            }
        }
        if (count > 1)
        {
            metaWidth += (count - 1) * dp(GAP_IN_META_DP);
        }
        // KHANDAQ (redesign v2, C03): chips that leave the rest of the meta no room on one line wrap, 4 apart, in the
        // room left before it.
        if (shown(reactions) && limit < NO_LIMIT && metaWidth > limit)
        {
            final int rest = metaWidth - reactions.getMeasuredWidth();
            reactions.measure(MeasureSpec.makeMeasureSpec(Math.max(0, limit - rest), MeasureSpec.AT_MOST),
                              unspecified());
            metaWidth = rest + reactions.getMeasuredWidth();
        }
        measureExtents();
        if (shown(actions))
        {
            actions.measure(width(limit, false), unspecified());
        }
        if (shown(length))
        {
            measureChild(length, widthMeasureSpec, unspecified());
        }

        fitPicture(limit);
        measuredTail = null;
        metaOnLastLine = false;
        metaOnOwnLine = false;
        metaBesideActions = false;
        metaOnAnchor = false;
        metaOnRowActions = false;
        rowWords = null;
        topShift = 0;
        if (!shown(body))
        {
            contentWidth = metaWidth;
            contentHeight = count > 0 ? metaAbove + metaBelow : 0;
        }
        else if (place == Place.OVER)
        {
            body.measure(width(limit, exact), unspecified());
            contentWidth = body.getMeasuredWidth();
            contentHeight = body.getMeasuredHeight();
        }
        else if (place == Place.UNDER)
        {
            measureUnder(limit, count > 0);
        }
        else
        {
            measuredTail = tail();
            if (measuredTail != null && measuredTail == body)
            {
                measureText(measuredTail, limit, exact, count > 0);
            }
            else if (measuredTail != null)
            {
                measureTail(measuredTail, limit, exact, count > 0);
            }
            else if (picture != null && shown(row))
            {
                measureRowUnderPicture(row, limit, exact, count > 0);
            }
            else if (count == 0 || elastic || shown(actions) || !shownInBody(metaAnchor)
                     || !measureAnchored(metaAnchor, limit, exact))
            {
                measureBeside(limit, exact, count > 0);
            }
        }
        final int width = contentWidth + sides;
        final int height = contentHeight + getPaddingTop() + getPaddingBottom();
        setMeasuredDimension(resolveSize(Math.max(width, getSuggestedMinimumWidth()), widthMeasureSpec),
                             resolveSize(Math.max(height, getSuggestedMinimumHeight()), heightMeasureSpec));
    }

    /** The picture in the width its bubble has, changed in place: this is the pass that measures it. */
    private void fitPicture(final int limit)
    {
        final ViewGroup.LayoutParams params = picture == null ? null : picture.getLayoutParams();
        if (params == null || pictureWidth <= 0)
        {
            return;
        }
        final int width = pictureWidth(limit);
        // KHANDAQ (docs/MEDIA-BOX.md section 2, rule 4): a half up from the numbers themselves; by the ratio as a float
        // the height missed the half of some (a box of 300 by 225 where 158 is left stood 118 high, not 119).
        final int height = pictureHeight <= 0 ? params.height
                                              : Math.max(1, MediaBox.halfUp((long) pictureHeight * width,
                                                                            pictureWidth));
        if (params.width != width || params.height != height)
        {
            params.width = width;
            params.height = height;
            forceLayoutUpFrom(picture);
        }
    }

    /**
     * The side of what stands under a picture, in this frame: the bubble's padding, or under a picture the bubble sets
     * in {@link #INSET_PICTURE_SIDE_DP} from the bubble's edge, less what the frame stands in from it.
     */
    private int underPictureSide()
    {
        return inset > 0 ? Math.max(0, dp(INSET_PICTURE_SIDE_DP) - inset) : dp(UNDER_PICTURE_SIDE_DP);
    }

    /** What stands beside the edge of a picture, as the padding of the bubble does; 0 without one. */
    private void rowMargins(final int start, final int end)
    {
        if (row == null || !(row.getLayoutParams() instanceof MarginLayoutParams))
        {
            return;
        }
        final MarginLayoutParams params = (MarginLayoutParams) row.getLayoutParams();
        final int left = isRtl() ? end : start;
        final int right = isRtl() ? start : end;
        if (params.leftMargin != left || params.rightMargin != right)
        {
            params.leftMargin = left;
            params.rightMargin = right;
            forceLayoutUpFrom(row);
        }
    }

    /** The next measure of the views from {@code view} up to this one is not answered from what they kept. */
    private void forceLayoutUpFrom(final View view)
    {
        View at = view;
        while (at != null && at != this)
        {
            at.forceLayout();
            final ViewParent parent = at.getParent();
            at = parent instanceof View ? (View) parent : null;
        }
    }

    // ---- a text ----

    private void measureText(final TextView text, final int limit, final boolean exact, final boolean metaShown)
    {
        final int gap = dp(GAP_TO_TEXT_DP);
        final int textPaddings = text.getCompoundPaddingLeft() + text.getCompoundPaddingRight();
        // A span that comes or goes changes the lines inside the layout a text has, and the text only asks for a pass.
        // It asks until the pass is over, so the second measure of a bubble goes by what the first one has just read.
        final boolean asRead = (exact && justRead) || !text.isLayoutRequested();
        // Broken in a wider limit, it has the same lines in this one while the widest of them has room.
        final boolean kept = exact && asRead && brokenLayout != null && text.getLayout() == brokenLayout
                             && brokenIn >= limit && widestLine + textPaddings <= limit;
        if (!kept)
        {
            text.measure(width(limit, false), unspecified());
            brokenIn = limit;
            brokenLayout = text.getLayout();
        }
        readLines(text, asRead);
        justRead = !exact;
        final int widest = widestLine + textPaddings;
        final boolean act = shown(actions);
        final int actWidth = act ? actions.getMeasuredWidth() : 0;
        int wanted = Math.max(widest, actWidth);
        if (metaShown)
        {
            if (act)
            {
                metaBesideActions = metaOnOneLine() && actWidth + gap + metaWidth <= limit;
                wanted = Math.max(wanted, metaBesideActions ? actWidth + gap + metaWidth : metaWidth);
            }
            else
            {
                metaOnLastLine = !lastAgainst && metaOnOneLine() && lastLine + textPaddings + gap + metaWidth <= limit;
                wanted = Math.max(wanted, metaOnLastLine ? lastLine + textPaddings + gap + metaWidth : metaWidth);
            }
        }
        contentWidth = exact ? limit : Math.min(wanted, limit);
        if (!oneSided && (text.getMeasuredWidth() != contentWidth || text.getLayout() == null
                          || text.getLayout().getWidth() != contentWidth - textPaddings))
        {
            // Paragraphs of both directions, or centred words: each stands at its own place in the width the bubble
            // takes, so the text is laid out in exactly it, and the last line is read again.
            text.measure(width(contentWidth, true), unspecified());
            brokenIn = contentWidth;
            brokenLayout = text.getLayout();
            readLines(text, asRead);
            metaOnLastLine = metaOnLastLine && !lastAgainst
                             && lastLine + textPaddings + gap + metaWidth <= contentWidth;
        }
        final int textHeight = text.getMeasuredHeight();
        final int actHeight = act ? actions.getMeasuredHeight() : 0;
        if (metaOnLastLine)
        {
            // The text's last line ends the body: the baseline is this far above the body's bottom.
            final int baselineY = textHeight - belowLastBaseline(text);
            topShift = Math.max(0, metaAbove - baselineY);
            contentHeight = Math.max(textHeight, baselineY + metaBelow) + topShift;
        }
        else
        {
            metaOnOwnLine = metaShown && !metaBesideActions;
            contentHeight = textHeight + (metaBesideActions ? Math.max(actHeight, metaAbove + metaBelow) : actHeight)
                            + (metaOnOwnLine ? metaAbove + metaBelow : 0);
        }
    }

    /** What the lines of the text take, kept while the text keeps its layout and its lines in it ({@code asRead}). */
    private void readLines(final TextView text, final boolean asRead)
    {
        final Layout layout = text.getLayout();
        final boolean rtl = isRtl();
        if (asRead && layout != null && layout == readLayout && rtl == readRtl)
        {
            return;
        }
        readLayout = layout;
        readRtl = rtl;
        widestLine = 0;
        lastLine = 0;
        oneSided = true;
        startsRight = rtl;
        lastAgainst = false;
        final int lines = layout == null ? 0 : layout.getLineCount();
        if (lines == 0)
        {
            return;
        }
        final int first = layout.getParagraphDirection(0);
        for (int i = 0; i < lines; i++)
        {
            final int wide = (int) Math.ceil(layout.getLineMax(i));
            widestLine = Math.max(widestLine, wide);
            lastLine = wide;
            oneSided &= layout.getParagraphDirection(i) == first;
        }
        if (text.getTextAlignment() == TEXT_ALIGNMENT_CENTER)
        {
            oneSided = false;
        }
        startsRight = first == Layout.DIR_RIGHT_TO_LEFT;
        lastAgainst = layout.getParagraphDirection(lines - 1) != (rtl ? Layout.DIR_RIGHT_TO_LEFT
                                                                      : Layout.DIR_LEFT_TO_RIGHT);
    }

    // ---- everything else ----

    /** A caption under a picture, the bottom of the body: the meta ends it by the rule of the text. */
    private void measureTail(final TextView tail, final int limit, final boolean exact, final boolean metaShown)
    {
        final int gap = dp(GAP_TO_TEXT_DP);
        final int side = picture != null ? underPictureSide() : 0;
        rowMargins(side, side);
        body.measure(width(limit, exact), unspecified());
        contentWidth = Math.max(body.getMeasuredWidth(), metaWidth);
        contentHeight = body.getMeasuredHeight();
        metaOnLastLine = metaShown && metaOnOneLine() && fitsOnLastLine(tail.getLayout(), tail.getCompoundPaddingLeft(),
                                                     tail.getMeasuredWidth(), isRtl(), metaWidth, gap);
        metaOnOwnLine = metaShown && !metaOnLastLine;
        if (metaOnLastLine)
        {
            contentHeight = Math.max(contentHeight, contentHeight - belowLastBaseline(tail) + metaBelow);
        }
        else if (metaOnOwnLine)
        {
            contentHeight += metaAbove + metaBelow;
        }
        if (picture != null)
        {
            contentHeight += dp(UNDER_PICTURE_BOTTOM_DP);
        }
    }

    /** The state and the actions under a picture, with the bubble's padding: the meta beside them, or under them. */
    private void measureRowUnderPicture(final View under, final int limit, final boolean exact, final boolean metaShown)
    {
        final int side = underPictureSide();
        final int room = metaWidth + dp(GAP_TO_TEXT_DP);
        final int inner = Math.max(0, limit - 2 * side);
        under.measure(width(inner, false), unspecified());
        // KHANDAQ (inbox #228): the meta ends the line of the actions (Save to phone, Cancel) when their words leave
        // it and the gap, on their baseline, as on the last line of a text; else beside the whole row, or under it.
        final ViewGroup words = lastWords(under);
        metaOnRowActions = metaShown && words != null && wordsWidth(words) + room <= inner;
        rowWords = metaOnRowActions ? words : null;
        final boolean beside = metaShown && !metaOnRowActions && under.getMeasuredWidth() + room <= inner;
        metaOnOwnLine = metaShown && !beside && !metaOnRowActions;
        rowMargins(side, side + (beside ? room : 0));
        body.measure(width(limit, exact), unspecified());
        contentWidth = body.getMeasuredWidth();
        contentHeight = body.getMeasuredHeight() + (metaOnOwnLine ? metaAbove + metaBelow : 0)
                        + dp(UNDER_PICTURE_BOTTOM_DP);
    }

    /**
     * The meta at the end of the anchor line when it leaves the gap and the meta free; the body as wide as it wants,
     * or as wide as the line and the meta need while the limit has that room. False, and nothing decided, when it
     * does not fit.
     */
    private boolean measureAnchored(final TextView line, final int limit, final boolean exact)
    {
        if (!metaOnOneLine())
        {
            return false;
        }
        final int gap = dp(GAP_TO_TEXT_DP);
        rowMargins(0, 0);
        body.measure(width(limit, exact), unspecified());
        if (!exact)
        {
            // In the width it wants, so the line has the box that width gives it: measured at most, a row with weights
            // may give its weighted child the room of the limit while it says it wants less.
            body.measure(width(body.getMeasuredWidth(), true), unspecified());
        }
        if (!exact && !anchorFits(line, gap))
        {
            // Grown by what the line lacks, as a bubble narrower than the widest grows for the meta of a text.
            final Layout layout = line.getLayout();
            if (layout == null || layout.getLineCount() == 0)
            {
                return false;
            }
            final int last = layout.getLineCount() - 1;
            final int needs = line.getCompoundPaddingLeft() + line.getCompoundPaddingRight()
                              + (int) Math.ceil(layout.getLineWidth(last)) + gap + metaWidth;
            final int wanted = body.getMeasuredWidth() + Math.max(0, needs - line.getMeasuredWidth());
            if (wanted > limit)
            {
                return false;
            }
            body.measure(width(wanted, true), unspecified());
        }
        if (!anchorFits(line, gap))
        {
            return false;
        }
        metaOnAnchor = true;
        contentWidth = body.getMeasuredWidth();
        contentHeight = body.getMeasuredHeight();
        return true;
    }

    private boolean anchorFits(final TextView line, final int gap)
    {
        return fitsOnLastLine(line.getLayout(), line.getCompoundPaddingLeft(), line.getMeasuredWidth(), isRtl(),
                              metaWidth, gap);
    }

    /** The actions of a file when they are the last line of its row ({@code air_file_actions}); null otherwise. */
    @Nullable
    private static ViewGroup lastWords(final View under)
    {
        if (!(under instanceof ViewGroup))
        {
            return null;
        }
        final ViewGroup row = (ViewGroup) under;
        for (int i = row.getChildCount() - 1; i >= 0; i--)
        {
            final View child = row.getChildAt(i);
            if (!shown(child))
            {
                continue;
            }
            return child.getId() == R.id.air_file_actions && child instanceof ViewGroup ? (ViewGroup) child : null;
        }
        return null;
    }

    /** How wide the shown words of the actions are, without the room the last one keeps after itself. */
    private static int wordsWidth(final ViewGroup words)
    {
        int width = words.getPaddingLeft() + words.getPaddingRight();
        View last = null;
        for (int i = 0; i < words.getChildCount(); i++)
        {
            final View word = words.getChildAt(i);
            if (!shown(word))
            {
                continue;
            }
            width += word.getMeasuredWidth();
            if (word.getLayoutParams() instanceof MarginLayoutParams)
            {
                final MarginLayoutParams margins = (MarginLayoutParams) word.getLayoutParams();
                width += margins.leftMargin + margins.rightMargin;
            }
            last = word;
        }
        return last == null ? Integer.MAX_VALUE / 2 : width - last.getPaddingEnd();
    }

    /** A body that is no text never runs under the meta: beside it, level with its bottom, or under it. */
    private void measureBeside(final int limit, final boolean exact, final boolean metaShown)
    {
        final int room = metaShown ? metaWidth + dp(GAP_TO_TEXT_DP) : 0;
        boolean beside = true;
        rowMargins(0, 0);
        if (elastic)
        {
            body.measure(width(Math.min(dp(ELASTIC_WIDEST_DP), Math.max(0, limit - room)), true), unspecified());
        }
        else
        {
            body.measure(width(limit, false), unspecified());
            beside = body.getMeasuredWidth() + room <= limit;
            if (exact)
            {
                body.measure(width(Math.max(0, limit - (beside ? room : 0)), true), unspecified());
            }
        }
        metaOnOwnLine = metaShown && !beside;
        contentWidth = beside ? body.getMeasuredWidth() + room : Math.max(body.getMeasuredWidth(), metaWidth);
        contentHeight = beside ? Math.max(body.getMeasuredHeight(), metaShown ? metaAbove + metaBelow : 0)
                               : body.getMeasuredHeight() + (metaShown ? metaAbove + metaBelow : 0);
    }

    /** A large emoji and, 2 under it, the plate of its meta. */
    private void measureUnder(final int limit, final boolean metaShown)
    {
        body.measure(width(limit, false), unspecified());
        contentWidth = body.getMeasuredWidth();
        contentHeight = body.getMeasuredHeight();
        if (metaShown)
        {
            contentWidth = Math.max(contentWidth, metaWidth + 2 * dp(SERVICE_PLATE_SIDE_DP));
            contentHeight += dp(SERVICE_PLATE_GAP_DP) + metaAbove + metaBelow + 2 * dp(SERVICE_PLATE_VERTICAL_DP);
        }
    }

    /** From the baseline of the text's last line down to the bottom of its view. */
    private static int belowLastBaseline(final TextView text)
    {
        final Layout layout = text.getLayout();
        if (layout == null || layout.getLineCount() == 0)
        {
            return 0;
        }
        final int baseline = text.getTotalPaddingTop() + layout.getLineBaseline(layout.getLineCount() - 1);
        return Math.max(0, text.getMeasuredHeight() - baseline);
    }

    /**
     * How far the meta reaches above and below the baseline of its time: the words stand on the baseline, the mark
     * is centred on the line of the time. Without words the mark stands on the baseline.
     */
    private void measureExtents()
    {
        int top = 0;
        int bottom = 0;
        boolean any = false;
        for (int i = 0; i < 2; i++)
        {
            final TextView words = i == 0 ? edited : time;
            if (shown(words))
            {
                final int pieceTop = -baselineOf(words);
                top = any ? Math.min(top, pieceTop) : pieceTop;
                bottom = any ? Math.max(bottom, pieceTop + words.getMeasuredHeight())
                             : pieceTop + words.getMeasuredHeight();
                any = true;
            }
        }
        if (shown(mark))
        {
            final int markTop = markTop(0);
            top = any ? Math.min(top, markTop) : markTop;
            bottom = any ? Math.max(bottom, markTop + mark.getMeasuredHeight()) : markTop + mark.getMeasuredHeight();
            any = true;
        }
        if (shown(reactions))
        {
            final int chipsTop = reactionsTop(0);
            top = any ? Math.min(top, chipsTop) : chipsTop;
            bottom = any ? Math.max(bottom, chipsTop + reactions.getMeasuredHeight())
                         : chipsTop + reactions.getMeasuredHeight();
        }
        metaAbove = Math.max(0, -top);
        metaBelow = Math.max(0, bottom);
    }

    private static int baselineOf(final TextView words)
    {
        final int baseline = words.getBaseline();
        return baseline >= 0 ? baseline : words.getMeasuredHeight();
    }

    /** The top of the mark for a baseline at {@code baselineY}: centred on the time's line, else on the baseline. */
    private int markTop(final int baselineY)
    {
        if (shown(time))
        {
            final int timeTop = baselineY - baselineOf(time);
            return timeTop + (time.getMeasuredHeight() - mark.getMeasuredHeight()) / 2;
        }
        return baselineY - mark.getMeasuredHeight();
    }

    /**
     * KHANDAQ (redesign v2, C03): the meta takes one line, its chips too. Chips wrapped over more lines would climb
     * into the line above, so such a meta never shares a line with words: it takes a line of its own.
     */
    private boolean metaOnOneLine()
    {
        return !shown(reactions) || reactions.lastLineHeight() <= 0
               || reactions.getMeasuredHeight() <= reactions.lastLineHeight();
    }

    /**
     * KHANDAQ (redesign v2, C03): the top of the chips for a baseline at {@code baselineY}: their last line centred on
     * the line of the time (of the edited word without one, else on the baseline), the lines over it going up.
     */
    private int reactionsTop(final int baselineY)
    {
        final int line = reactions.lastLineHeight() > 0 ? reactions.lastLineHeight() : reactions.getMeasuredHeight();
        final TextView words = shown(time) ? time : (shown(edited) ? edited : null);
        final int centre = words != null ? baselineY - baselineOf(words) + words.getMeasuredHeight() / 2
                                         : baselineY - line / 2;
        return centre + line / 2 - reactions.getMeasuredHeight();
    }

    private boolean isRtl()
    {
        return getLayoutDirection() == LAYOUT_DIRECTION_RTL;
    }

    // ---- placing ----

    @Override
    protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
    {
        placeAll(changed, l, t, r, b);
        tellPicture();
    }

    /** KHANDAQ (task 14): the picture is told where the plate of the meta stands over it, once both are placed. */
    private void tellPicture()
    {
        if (!(picture instanceof PlateOverPicture))
        {
            return;
        }
        Rect over = null;
        if (place == Place.OVER && !plate.isEmpty())
        {
            final int left = leftIn(picture);
            final int top = topIn(picture);
            over = new Rect(Math.round(plate.left) - left, Math.round(plate.top) - top, Math.round(plate.right) - left,
                            Math.round(plate.bottom) - top);
            if (!Rect.intersects(over, new Rect(0, 0, picture.getWidth(), picture.getHeight())))
            {
                over = null;
            }
        }
        ((PlateOverPicture) picture).plateOver(over);
    }

    private void placeAll(final boolean changed, final int l, final int t, final int r, final int b)
    {
        justRead = false;
        plate.setEmpty();
        if (body == null)
        {
            super.onLayout(changed, l, t, r, b);
            return;
        }
        final boolean rtl = isRtl();
        final int innerLeft = getPaddingLeft();
        final int innerRight = r - l - getPaddingRight();
        final int innerTop = getPaddingTop() + topShift;
        if (shown(body))
        {
            final int bodyWidth = body.getMeasuredWidth();
            final boolean atRight = place == Place.UNDER ? bodyAtEnd != rtl
                                                         : (measuredTail == body && measuredTail != null
                                                            && textHasSide()) ? startsRight : rtl;
            final int bodyLeft = atRight ? innerRight - bodyWidth : innerLeft;
            body.layout(bodyLeft, innerTop, bodyLeft + bodyWidth, innerTop + body.getMeasuredHeight());
        }
        final int bodyBottom = shown(body) ? body.getBottom() : innerTop;
        pictureBox(innerLeft, innerRight, innerTop, bodyBottom);
        if (shown(length))
        {
            final int inset = dp(MEDIA_PLATE_INSET_DP);
            final int lengthLeft = rtl ? shownPicture.right - inset - length.getMeasuredWidth()
                                       : shownPicture.left + inset;
            length.layout(lengthLeft, shownPicture.top + inset, lengthLeft + length.getMeasuredWidth(),
                          shownPicture.top + inset + length.getMeasuredHeight());
        }
        if (shown(actions))
        {
            final int actionsLeft = rtl ? innerRight - actions.getMeasuredWidth() : innerLeft;
            actions.layout(actionsLeft, bodyBottom, actionsLeft + actions.getMeasuredWidth(),
                           bodyBottom + actions.getMeasuredHeight());
        }
        if (!metaShown())
        {
            return;
        }
        if (place == Place.OVER && shown(body))
        {
            final int inset = dp(MEDIA_PLATE_INSET_DP);
            placeOnPlate(rtl, rtl ? shownPicture.left + inset : shownPicture.right - inset, shownPicture.bottom - inset,
                         dp(MEDIA_PLATE_SIDE_DP), dp(MEDIA_PLATE_VERTICAL_DP));
        }
        else if (place == Place.UNDER && shown(body))
        {
            // At the end edge of what the emoji and the plate take: it is the emoji's own end edge for the wider one.
            final int from = bodyAtEnd != rtl ? innerRight - contentWidth : innerLeft;
            final int bottom = bodyBottom + dp(SERVICE_PLATE_GAP_DP) + metaAbove + metaBelow
                               + 2 * dp(SERVICE_PLATE_VERTICAL_DP);
            placeOnPlate(rtl, rtl ? from : from + contentWidth, bottom, dp(SERVICE_PLATE_SIDE_DP),
                         dp(SERVICE_PLATE_VERTICAL_DP));
        }
        else
        {
            placeMeta(rtl, edgeOf(rtl, innerLeft, innerRight), baselineY(innerTop, bodyBottom));
        }
    }

    /** Where the picture stands, the body when the frame knows none. */
    private void pictureBox(final int innerLeft, final int innerRight, final int top, final int bottom)
    {
        if (picture == null)
        {
            shownPicture.set(innerLeft, top, innerRight, bottom);
            return;
        }
        final int left = leftIn(picture);
        final int pictureTop = topIn(picture);
        shownPicture.set(left, pictureTop, left + picture.getWidth(), pictureTop + picture.getHeight());
    }

    /** Where the body stands in this layout, for the ground of a large emoji. */
    void bodyBox(final Rect box)
    {
        if (shown(body))
        {
            box.set(body.getLeft(), body.getTop(), body.getRight(), body.getBottom());
        }
        else
        {
            box.setEmpty();
        }
    }

    /** The text of one side stands at it, as wide as it was broken: what it leaves empty falls outside the bubble. */
    private boolean textHasSide()
    {
        return oneSided;
    }

    /**
     * The end edge the meta stands at: the anchor line's or the caption's own, the padding under a picture, else the
     * frame's.
     */
    private int edgeOf(final boolean rtl, final int innerLeft, final int innerRight)
    {
        if (metaOnAnchor)
        {
            final int anchorLeft = leftIn(metaAnchor);
            return rtl ? anchorLeft : anchorLeft + metaAnchor.getWidth();
        }
        final TextView tail = measuredTail;
        if (tail != null && tail != body && shown(body))
        {
            final int tailLeft = leftIn(tail);
            return rtl ? tailLeft : tailLeft + tail.getWidth();
        }
        final int inset = picture != null && place == Place.BY_BODY ? underPictureSide() : 0;
        return rtl ? innerLeft + inset : innerRight - inset;
    }

    private int baselineY(final int innerTop, final int bodyBottom)
    {
        final Layout anchorLayout = metaOnAnchor ? metaAnchor.getLayout() : null;
        if (anchorLayout != null && anchorLayout.getLineCount() > 0)
        {
            return topIn(metaAnchor) + metaAnchor.getTotalPaddingTop()
                   + anchorLayout.getLineBaseline(anchorLayout.getLineCount() - 1);
        }
        final TextView tail = measuredTail;
        if (tail != null && shown(body) && metaOnLastLine)
        {
            final Layout layout = tail.getLayout();
            if (layout != null && layout.getLineCount() > 0)
            {
                return topIn(tail) + tail.getTotalPaddingTop() + layout.getLineBaseline(layout.getLineCount() - 1);
            }
        }
        if (metaBesideActions)
        {
            // On the line of Read more and Retry: on their baseline.
            final int words = wordsBaseline(actions);
            return actions.getTop() + (words >= 0 ? words : (actions.getHeight() + metaAbove - metaBelow) / 2);
        }
        if (metaOnRowActions && rowWords != null)
        {
            // KHANDAQ (inbox #228): at the end of the line of a file's actions, on the baseline of their words.
            final int words = wordsBaseline(rowWords);
            return topIn(rowWords) + (words >= 0 ? words : (rowWords.getHeight() + metaAbove - metaBelow) / 2);
        }
        if (metaOnOwnLine)
        {
            // A line of its own, as tall as the meta, right under the text, its actions or the body.
            return (shown(actions) ? actions.getBottom() : bodyBottom) + metaAbove;
        }
        // Level with the bottom of the body, or of the meta when it is the taller.
        return Math.max(bodyBottom, innerTop + metaAbove + metaBelow) - metaBelow;
    }

    /** The baseline of the first word of a row of actions (Read more and Retry, a file's) from its top; -1: none. */
    private static int wordsBaseline(final View row)
    {
        if (!(row instanceof ViewGroup))
        {
            return row.getBaseline();
        }
        final ViewGroup words = (ViewGroup) row;
        for (int i = 0; i < words.getChildCount(); i++)
        {
            final View word = words.getChildAt(i);
            if (shown(word) && word.getBaseline() >= 0)
            {
                return word.getTop() + word.getBaseline();
            }
        }
        return -1;
    }

    /** The meta on its plate, whose end edge and bottom are given. */
    private void placeOnPlate(final boolean rtl, final int edge, final int bottom, final int side, final int vertical)
    {
        final int plateWidth = metaWidth + 2 * side;
        final int plateTop = bottom - (metaAbove + metaBelow + 2 * vertical);
        final int plateLeft = rtl ? edge : edge - plateWidth;
        plate.set(plateLeft, plateTop, plateLeft + plateWidth, bottom);
        placeMeta(rtl, rtl ? edge + side : edge - side, bottom - vertical - metaBelow);
    }

    /**
     * The pieces in reading order from the end edge inwards: the mark at the edge, then the time, then edited, then the
     * reactions (C03).
     */
    private void placeMeta(final boolean rtl, final int edge, final int baselineY)
    {
        final int gap = dp(GAP_IN_META_DP);
        int x = edge;
        boolean first = true;
        for (int i = pieces.length - 1; i >= 0; i--)
        {
            final View piece = pieces[i];
            if (!shown(piece))
            {
                continue;
            }
            if (!first)
            {
                x = rtl ? x + gap : x - gap;
            }
            first = false;
            final int pieceWidth = piece.getMeasuredWidth();
            final int top = piece == mark ? markTop(baselineY)
                                          : piece == reactions ? reactionsTop(baselineY)
                                                               : baselineY - baselineOf((TextView) piece);
            final int left = rtl ? x : x - pieceWidth;
            piece.layout(left, top, left + pieceWidth, top + piece.getMeasuredHeight());
            x = rtl ? x + pieceWidth : x - pieceWidth;
        }
    }

    /** The top of {@code view} in this layout's coordinates, through the views between them. */
    private int topIn(final View view)
    {
        int top = 0;
        View at = view;
        while (at != null && at != this)
        {
            top += at.getTop();
            final ViewParent parent = at.getParent();
            at = parent instanceof View ? (View) parent : null;
        }
        return top;
    }

    /** The left of {@code view} in this layout's coordinates, through the views between them. */
    private int leftIn(final View view)
    {
        int left = 0;
        View at = view;
        while (at != null && at != this)
        {
            left += at.getLeft();
            final ViewParent parent = at.getParent();
            at = parent instanceof View ? (View) parent : null;
        }
        return left;
    }

    // ---- drawing ----

    /** The plate of the meta, for the tests; empty when it has none. */
    RectF plate()
    {
        return new RectF(plate);
    }

    @Override
    protected boolean drawChild(final Canvas canvas, final View child, final long drawingTime)
    {
        if (!plate.isEmpty() && Color.alpha(platePaint.getColor()) != 0 && child == firstPiece())
        {
            final float radius = place == Place.UNDER ? Math.min(dp(SERVICE_PLATE_RADIUS_DP), plate.height() / 2f)
                                                      : plate.height() / 2f;
            canvas.drawRoundRect(plate, radius, radius, platePaint);
        }
        final boolean more = super.drawChild(canvas, child, drawingTime);
        if (child == body && shade > 0f && place == Place.OVER)
        {
            canvas.drawRect(shownPicture, shadePaint);
        }
        return more;
    }

    /** The piece of the meta drawn first: the plate goes under it. */
    @Nullable
    private View firstPiece()
    {
        for (final View piece : pieces)
        {
            if (shown(piece))
            {
                return piece;
            }
        }
        return null;
    }
}
