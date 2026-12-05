package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 16, stage 2b, part 2, design/DESIGN.md "Themes on the clients"): the Theme row of Settings >
 * Appearance, six cards that scroll sideways. A card is its theme on the side in force: the theme's chat-ground with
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
     * The row of the six cards in the order of the tokens, {@code marked} ringed, each on {@code side}; it starts at
     * the side inset of the plate's rows and keeps the marked card in sight.
     */
    @NonNull
    static HorizontalScrollView row(@NonNull final Context context, @Nullable final String marked,
                                    @NonNull final String side, @NonNull final Listener listener)
    {
        final Resources res = context.getResources();
        final HorizontalScrollView scroller = new HorizontalScrollView(context);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setClipToPadding(false);
        // The ring stands 4 outside a card's conversation: the first conversation starts at the rows' 16.
        final int ring = ringRoom(res);
        final int side16 = res.getDimensionPixelSize(R.dimen.kq_space_16);
        scroller.setPaddingRelative(side16 - ring, res.getDimensionPixelSize(R.dimen.kq_space_12) - ring,
                                    side16 - ring, res.getDimensionPixelSize(R.dimen.kq_space_8));
        final LinearLayout cards = new LinearLayout(context);
        cards.setOrientation(LinearLayout.HORIZONTAL);
        View markedCard = null;
        for (final String theme : KqPaletteTokens.THEMES)
        {
            final boolean isMarked = theme.equals(marked);
            final View card = card(context, theme, side, isMarked, listener);
            cards.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                              ViewGroup.LayoutParams.WRAP_CONTENT));
            if (isMarked)
            {
                markedCard = card;
            }
        }
        scroller.addView(cards, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                           ViewGroup.LayoutParams.WRAP_CONTENT));
        if (markedCard != null)
        {
            final View shown = markedCard;
            scroller.post(() -> scroller.requestChildRectangleOnScreen(
                    shown, new Rect(0, 0, shown.getWidth(), shown.getHeight()), true));
        }
        return scroller;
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
        card.addView(label, new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT));

        card.setContentDescription(context.getString(R.string.air_theme_card_said, name));
        card.setSelected(marked);
        card.setFocusable(true);
        card.setClickable(true);
        AirUi.markAsButton(card);
        card.setTag(theme);
        card.setOnClickListener(v -> listener.onThemeTapped(theme));
        return card;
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
        final AirTextPreview.Line line = new AirTextPreview.Line(ours, SAMPLE, 10, 0, false);
        final Message m = AirTextPreview.message(ours ? 1 : 0, line);
        final MessageReplyHelper.ParsedMessage parsed = AirTextPreview.parsed(line);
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
