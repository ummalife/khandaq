package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 16, stage 2b, part 2, design/DESIGN.md "Themes on the clients"): the Theme cards of Settings >
 * Appearance. KHANDAQ (redesign v2, C11; DIFFS.md W1, main's decisions 17.12.2026): the six stand in the kit's grid,
 * three to a row on the phone (as many as fit, two on a narrow one), where they scrolled sideways in one row before.
 * A card is its theme on the side in force: the theme's chat-ground with
 * a bubble of theirs and one of ours with the seen mark, the entries of a conversation themselves (air_entry_text,
 * AirTranscript) made in a context of the theme's overlay, at the default text settings and drawn at three quarters of
 * their size, and the theme's name under it. The card marked (the theme in force, or the one previewed) has a ring of
 * the screen's ink and is said "selected"; each card is a button named "Theme: name".
 */
final class AirThemeCards
{
    /** The bubbles of a card are drawn at three quarters of their size ("The card, measured"). */
    static final float SCALE = 0.75f;
    /** The words of both bubbles: a sample of type, not translated. */
    static final String SAMPLE = "Aa";

    /**
     * KHANDAQ (19.12.2026, the RTL audit; iOS AirThemeCardArt.sample): the sample as the card of a right-to-left
     * interface runs it, a right-to-left mark before it, so its paragraph runs as the interface does and the card is the
     * mirror of a left-to-right one. A Latin "Aa" alone ran against the interface, and its meta takes a line of its own
     * then (AirEntryMetaLayout.fitsOnLastLine): our bubble grew a line and the card cut it, the mark under the words.
     */
    @NonNull
    static String sample(final boolean rightToLeft)
    {
        return rightToLeft ? "\u200F" + SAMPLE : SAMPLE;
    }

    /** A tap on the card of a theme. */
    interface Listener
    {
        void onThemeTapped(@NonNull String theme);
    }

    private AirThemeCards()
    {
    }

    /** The side of the palette a screen drawn by night or by day shows: light, dark, or black when asked for. */
    @NonNull
    static String sideOf(final boolean night, final boolean black)
    {
        return !night ? AppearanceDocument.VARIANT_LIGHT
                      : black ? AppearanceDocument.VARIANT_BLACK : AppearanceDocument.VARIANT_DARK;
    }

    /** The index of a theme in the tokens' order, or -1. */
    static int indexOf(@Nullable final String theme)
    {
        for (int i = 0; i < KqPaletteTokens.THEMES.length; i++)
        {
            if (KqPaletteTokens.THEMES[i].equals(theme))
            {
                return i;
            }
        }
        return -1;
    }

    /** The name of a theme in the language of the interface; Air's for a theme not known. */
    @NonNull
    static String name(@NonNull final Context context, @Nullable final String theme)
    {
        return context.getString(KqPaletteTokens.NAMES[Math.max(0, indexOf(theme))]);
    }

    /**
     * The six cards in the order of the tokens, {@code marked} ringed, each on {@code side}, in the kit's grid on the
     * page under their heading (Grid).
     */
    @NonNull
    static Grid grid(@NonNull final Context context, @Nullable final String marked, @NonNull final String side,
                     @NonNull final Listener listener)
    {
        final Grid grid = new Grid(context);
        for (final String theme : KqPaletteTokens.THEMES)
        {
            grid.addView(card(context, theme, side, theme.equals(marked), listener),
                         new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return grid;
    }

    /**
     * The kit's grid of the cards: as many to a row as fit 8 apart (three on the kit's phone, so six make 3 x 2, two on
     * a narrow one), the first at the start of the row and the last at its end, the spare width shared between them, a
     * shorter last row in the same columns; the rows 8 apart. Mirrored right to left. The cards keep their measures.
     * KHANDAQ (W9, 18.12.2026): as the kit's .id-themes, at most two to a row on a page narrower than 16 em (the body's
     * size, so at the large text sizes), and a card's name takes the room of its column there, whole where it fits.
     */
    static final class Grid extends ViewGroup
    {
        /** The kit's container query: two columns below this many em of the body's size. */
        static final int TWO_COLUMNS_BELOW_EM = 16;

        private final int gap;
        private final float em;
        /** The columns the last measure decided, for the layout after it. */
        private int columns = 1;

        Grid(@NonNull final Context context)
        {
            super(context);
            gap = context.getResources().getDimensionPixelSize(R.dimen.kq_space_8);
            em = context.getResources().getDimension(R.dimen.kq_text_body);
        }

        /** At most two to a row on a page narrower than 16 em (the kit's container query), else as many as fit. */
        static int columns(final int width, final int cell, final int gap, final int count, final float em)
        {
            final int fit = columns(width, cell, gap, count);
            return width < TWO_COLUMNS_BELOW_EM * em ? Math.min(2, fit) : fit;
        }

        /** How many cells of {@code cell} fit in {@code width}, {@code gap} apart, for {@code count} of them. */
        static int columns(final int width, final int cell, final int gap, final int count)
        {
            if (count <= 0 || cell <= 0)
            {
                return 1;
            }
            return Math.max(1, Math.min(count, (width + gap) / (cell + gap)));
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            final int count = getChildCount();
            final int any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            // The cell of a card is its own least width, its picture's: a name longer than it does not widen the grid.
            int cell = 0;
            for (int i = 0; i < count; i++)
            {
                cell = Math.max(cell, getChildAt(i).getMinimumWidth());
            }
            final int sides = getPaddingLeft() + getPaddingRight();
            final boolean unspecified = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED;
            final int width = unspecified ? sides + count * cell + Math.max(0, count - 1) * gap
                                          : MeasureSpec.getSize(widthMeasureSpec);
            columns = unspecified ? Math.max(1, count) : columns(width - sides, cell, gap, count, em);
            // Each card at most its column's share, so its name stands whole where that room holds it.
            final int share = Math.max(cell, (width - sides - Math.max(0, columns - 1) * gap) / Math.max(1, columns));
            int tallest = 0;
            for (int i = 0; i < count; i++)
            {
                final View child = getChildAt(i);
                child.measure(any, any);
                if (!unspecified && child.getMeasuredWidth() > share)
                {
                    child.measure(MeasureSpec.makeMeasureSpec(share, MeasureSpec.AT_MOST), any);
                }
                tallest = Math.max(tallest, child.getMeasuredHeight());
            }
            // The cards of a grid are one width, the widest's, so their pictures stand in line in each column.
            int widest = 0;
            for (int i = 0; i < count; i++)
            {
                widest = Math.max(widest, getChildAt(i).getMeasuredWidth());
            }
            for (int i = 0; i < count; i++)
            {
                final View child = getChildAt(i);
                if (child.getMeasuredWidth() != widest)
                {
                    child.measure(MeasureSpec.makeMeasureSpec(widest, MeasureSpec.EXACTLY), any);
                    tallest = Math.max(tallest, child.getMeasuredHeight());
                }
            }
            final int rows = (count + columns - 1) / columns;
            final int height = getPaddingTop() + getPaddingBottom() + rows * tallest + Math.max(0, rows - 1) * gap;
            setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec));
        }

        @Override
        protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
        {
            final int count = getChildCount();
            int cell = 0;
            int tallest = 0;
            for (int i = 0; i < count; i++)
            {
                cell = Math.max(cell, getChildAt(i).getMeasuredWidth());
                tallest = Math.max(tallest, getChildAt(i).getMeasuredHeight());
            }
            final int width = getWidth() - getPaddingLeft() - getPaddingRight();
            final int columns = Math.max(1, this.columns);
            final int step = cell + (columns > 1 ? Math.max(gap, (width - columns * cell) / (columns - 1)) : 0);
            final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            for (int i = 0; i < count; i++)
            {
                final View child = getChildAt(i);
                final int x = (i % columns) * step;
                final int left = rtl ? getPaddingLeft() + width - x - cell : getPaddingLeft() + x;
                final int top = getPaddingTop() + (i / columns) * (tallest + gap);
                child.layout(left, top, left + child.getMeasuredWidth(), top + child.getMeasuredHeight());
            }
        }
    }

    /** The room of the ring around a conversation: its gap and its stroke. */
    private static int ringRoom(@NonNull final Resources res)
    {
        return res.getDimensionPixelSize(R.dimen.kq_space_2) + res.getDimensionPixelSize(R.dimen.kq_stroke_focus);
    }

    /** One card: the conversation in its ring, the name under it; the whole is the button. */
    @NonNull
    static View card(@NonNull final Context context, @NonNull final String theme, @NonNull final String side,
                     final boolean marked, @NonNull final Listener listener)
    {
        final Resources res = context.getResources();
        final int width = res.getDimensionPixelSize(R.dimen.kq_size_theme_card);
        final int height = res.getDimensionPixelSize(R.dimen.kq_size_theme_card_height);
        final int ring = ringRoom(res);
        final float radius = res.getDimension(R.dimen.kq_radius_card);

        final LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        // Its least width, the picture in its ring: the grid's cell (Grid); a longer name may take its column's room.
        card.setMinimumWidth(width + 2 * ring);

        final FrameLayout frame = new FrameLayout(context);
        frame.setPadding(ring, ring, ring, ring);
        if (marked)
        {
            final GradientDrawable outline = new GradientDrawable();
            final int stroke = res.getDimensionPixelSize(R.dimen.kq_stroke_focus);
            outline.setCornerRadius(radius + ring - stroke / 2f);
            outline.setStroke(stroke, AirUi.color(context, R.color.kq_ink));
            frame.setBackground(outline);
        }
        frame.addView(conversation(context, theme, side, width, height, radius),
                      new FrameLayout.LayoutParams(width, height));
        card.addView(frame, new LinearLayout.LayoutParams(width + 2 * ring, height + 2 * ring));

        final String name = name(context, theme);
        final TextView label = AirScreenKit.text(context, marked ? R.style.TextAppearance_KQ_Air_LabelStrong
                                                                 : R.style.TextAppearance_KQ_Label,
                                                 marked ? R.color.kq_ink : R.color.kq_ink_2);
        label.setText(name);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER_HORIZONTAL);
        label.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        // As wide as its words, within the room the grid gives the card (W9: whole at the large text sizes, where the
        // kit's grid goes to two columns); cut at its end only where even that is too narrow.
        card.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                          ViewGroup.LayoutParams.WRAP_CONTENT));

        card.setContentDescription(context.getString(R.string.air_theme_card_said, name));
        card.setSelected(marked);
        card.setFocusable(true);
        card.setClickable(true);
        AirUi.markAsButton(card);
        card.setTag(theme);
        AirFocusKeep.mark(card, focusKey(theme));
        card.setOnClickListener(v -> listener.onThemeTapped(theme));
        return card;
    }

    /** KHANDAQ (accessibility A-22): the key of a theme's card (AirFocusKeep), the focus back on it after a remake. */
    @NonNull
    static String focusKey(@NonNull final String theme)
    {
        return "theme:" + theme;
    }

    /**
     * The conversation of a card: the ground of the theme, clipped to the card radius, and the two entries made in the
     * theme's overlay on {@code side}, drawn at {@link #SCALE} from the top corner, 8 from the edges.
     */
    @NonNull
    private static View conversation(@NonNull final Context context, @NonNull final String theme,
                                     @NonNull final String side, final int width, final int height, final float radius)
    {
        final Context themed = new ContextThemeWrapper(context, KqPalette.overlay(theme, side));
        final Resources res = context.getResources();
        final FrameLayout ground = new FrameLayout(themed);
        final GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(radius);
        fill.setColor(AirUi.color(themed, R.color.kq_chat_ground));
        ground.setBackground(fill);
        ground.setClipToOutline(true);
        ground.setClipChildren(true);
        ground.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        final LinearLayout inner = new LinearLayout(themed);
        inner.setOrientation(LinearLayout.VERTICAL);
        // 8 from the card's edges once drawn at SCALE; a bubble's row keeps its own margin at the sides.
        final int edge = Math.round(res.getDimensionPixelSize(R.dimen.kq_space_8) / SCALE);
        final int sides = Math.max(0, edge - res.getDimensionPixelSize(R.dimen.air_bubble_margin));
        inner.setPadding(sides, edge, sides, 0);
        final LayoutInflater inflater = LayoutInflater.from(themed);
        for (int i = 0; i < 2; i++)
        {
            final View entry = entry(inflater, inner, i == 1);
            final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
            params.topMargin = i == 0 ? 0 : Math.round(res.getDimensionPixelSize(R.dimen.kq_space_4) / SCALE);
            inner.addView(entry, params);
        }
        inner.setPivotX(0f);
        inner.setPivotY(0f);
        inner.setScaleX(SCALE);
        inner.setScaleY(SCALE);
        // Laid out at the full size and drawn at SCALE from the top left: it covers the card whatever the direction.
        ground.addView(inner, new FrameLayout.LayoutParams(Math.round(width / SCALE), Math.round(height / SCALE),
                                                           Gravity.TOP | Gravity.LEFT));
        return ground;
    }

    /**
     * An entry of a card: "Aa", ours with the seen mark and no time, theirs without either, bound as a conversation
     * binds it, then at the default text settings: Plex at 400, the body's size and line at M, apart from the
     * interface size and the system's text size.
     */
    @NonNull
    private static View entry(@NonNull final LayoutInflater inflater, @NonNull final ViewGroup parent,
                              final boolean ours)
    {
        final View entry = inflater.inflate(R.layout.air_entry_text, parent, false);
        entry.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        final EmojiTextViewLinks text = entry.findViewById(R.id.m_text);
        if (text == null)
        {
            return entry;
        }
        AirTranscript.prepare(entry, text);
        // The words are the card's sample, given here: the line holds no string of the interface; they run the way the
        // interface does.
        final boolean rightToLeft = inflater.getContext().getResources().getConfiguration().getLayoutDirection()
                                    == View.LAYOUT_DIRECTION_RTL;
        final String words = sample(rightToLeft);
        final AirTextPreview.Line line = new AirTextPreview.Line(ours, 0, 10, 0, false);
        final Message m = AirTextPreview.message(ours ? 1 : 0, line, words);
        final MessageReplyHelper.ParsedMessage parsed = AirTextPreview.parsed(line, words);
        AirTranscript.beforeText(text, m, parsed);
        text.setAutoLinkText(parsed.bodyText);
        AirTranscript.bindText(entry, m, parsed, false);
        AirBubbles.placeAlone(entry);
        entry.setClickable(false);
        entry.setLongClickable(false);

        text.setTypeface(KqType.face(text.getContext(), KqType.REGULAR));
        AirTranscript.bodyAtDefault(text);
        final View time = entry.findViewById(R.id.date_time);
        if (time != null)
        {
            time.setVisibility(View.GONE);
        }
        final ImageView mark = entry.findViewById(R.id.m_icon);
        if (mark != null)
        {
            if (ours)
            {
                AirTranscript.setMarkIcon(mark, AirConversationModel.EntryStatus.SEEN, AirBubbleFill.OWN);
                mark.setAlpha(1f);
                mark.setVisibility(View.VISIBLE);
            }
            else
            {
                mark.setVisibility(View.GONE);
            }
        }
        return entry;
    }
}
