package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.os.Build;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.text.style.MetricAffectingSpan;
import android.text.style.StyleSpan;
import android.text.style.UpdateAppearance;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

import java.util.List;

/**
 * KHANDAQ (X-6, docs/TEXT-FORMATTING.md sections 4 and 5, MSG-32): what TextFormat finds, drawn on the words of a
 * bubble (EmojiTextViewLinks): a span of each style over its run, the quote lines in the bubble's meta colour, and the
 * marks Hide the marks leaves out taken out of the words. The words get these before their links (a link keeps its
 * colour and its underline over a quote line), and lose the hidden units after them, so every span moves with them.
 */
public final class TextFormatOnWords
{
    /** The colours of the bubble the words are in, asked when they are drawn: they may come after the words. */
    public interface Inks
    {
        /** The bubble's ink: the words of code. */
        int formatInk();

        /** The bubble's meta colour: a quote line; 0 for the words' own colour. */
        int formatMeta();

        /** The plate cut into the bubble: the ground of code; 0 for none. */
        int formatPlate();
    }

    /** The system's bold and italic, as StyleSpan makes them: a face's own style where it has one, else faked. */
    private static final StyleSpan BOLD_STYLE = new StyleSpan(Typeface.BOLD);
    private static final StyleSpan ITALIC_STYLE = new StyleSpan(Typeface.ITALIC);

    private static final Object FACES_LOCK = new Object();
    private static Typeface mono;
    private static Typeface monoMedium;

    private TextFormatOnWords()
    {
    }

    /**
     * The words to set, as the choice of Settings > Chats draws them: {@code scripted} (the words, with the spans of
     * their faces) and the spans of the formatting, the units to leave out marked. Null when nothing of them is
     * formatted, hidden or a quote line: the words are set as before.
     */
    @Nullable
    public static SpannableStringBuilder styled(final Context context, final CharSequence scripted, final String text,
                                                @Nullable final List<int[]> links, @Nullable final List<int[]> mentions,
                                                final Inks inks)
    {
        if (text == null || scripted == null || scripted.length() != text.length())
        {
            return null;
        }
        final TextFormat.Shown shown = TextFormat.shown(text, links, mentions, ChatWordsLook.textFormatting());
        if (!shown.any())
        {
            return null;
        }
        final SpannableStringBuilder out = new SpannableStringBuilder(scripted);
        final int n = text.length();
        // The quote lines first: a link, a mention and code over them keep their own colours.
        for (int at = 0; at < n; )
        {
            if (!shown.quote[at])
            {
                at++;
                continue;
            }
            int end = at;
            while (end < n && shown.quote[end])
            {
                end++;
            }
            out.setSpan(new QuoteLine(inks), at, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            at = end;
        }
        for (int at = 0; at < n; )
        {
            final int styles = shown.styles[at];
            int end = at + 1;
            while (end < n && shown.styles[end] == styles)
            {
                end++;
            }
            if (styles != 0)
            {
                out.setSpan(new Styled(context, styles, inks), at, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            at = end;
        }
        for (int at = 0; at < n; )
        {
            if (!shown.hidden[at])
            {
                at++;
                continue;
            }
            int end = at;
            while (end < n && shown.hidden[end])
            {
                end++;
            }
            out.setSpan(new Hidden(), at, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            at = end;
        }
        return out;
    }

    /** Takes out the units {@link #styled} marked to leave out, last first; the other spans move with the words. */
    public static void dropHidden(final SpannableStringBuilder words)
    {
        final Hidden[] hidden = words.getSpans(0, words.length(), Hidden.class);
        java.util.Arrays.sort(hidden, (a, b) -> Integer.compare(words.getSpanStart(b), words.getSpanStart(a)));
        for (final Hidden h : hidden)
        {
            final int start = words.getSpanStart(h);
            final int end = words.getSpanEnd(h);
            words.removeSpan(h);
            if (start >= 0 && end > start)
            {
                words.delete(start, end);
            }
        }
    }

    /** Whether {@code words} hold a span of the formatting (a test and the menu ask it). */
    public static boolean isFormatted(@Nullable final CharSequence words)
    {
        if (!(words instanceof Spanned))
        {
            return false;
        }
        final Spanned spanned = (Spanned) words;
        return spanned.getSpans(0, spanned.length(), Styled.class).length > 0
               || spanned.getSpans(0, spanned.length(), QuoteLine.class).length > 0;
    }

    /** The styles of the run at {@code index} of {@code words}, 0 for none (TextFormat.BOLD and the others). */
    static int stylesAt(final Spanned words, final int index)
    {
        int styles = 0;
        for (final Styled span : words.getSpans(index, index + 1, Styled.class))
        {
            styles |= span.styles;
        }
        return styles;
    }

    /** Whether the unit at {@code index} of {@code words} is of a quote line. */
    static boolean quoteAt(final Spanned words, final int index)
    {
        return words.getSpans(index, index + 1, QuoteLine.class).length > 0;
    }

    /** A unit to leave out (Hide the marks), until {@link #dropHidden}. */
    static final class Hidden
    {
    }

    /** A quote line: the bubble's meta colour. */
    static final class QuoteLine extends CharacterStyle implements UpdateAppearance
    {
        private final Inks inks;

        QuoteLine(final Inks inks)
        {
            this.inks = inks;
        }

        @Override
        public void updateDrawState(final TextPaint paint)
        {
            final int meta = inks.formatMeta();
            if (meta != 0)
            {
                paint.setColor(meta);
            }
        }
    }

    /**
     * A run of one set of styles (section 5): bold at weight 600, italic in the face's italic or slanted, underline and
     * strike in the colour of the words, code in IBM Plex Mono on the bubble's plate in its ink.
     */
    static final class Styled extends MetricAffectingSpan
    {
        final int styles;
        private final Inks inks;
        @Nullable
        private final Typeface face;

        Styled(final Context context, final int styles, final Inks inks)
        {
            this.styles = styles;
            this.inks = inks;
            if ((styles & TextFormat.CODE) != 0)
            {
                face = monoFace(context, (styles & TextFormat.BOLD) != 0);
            }
            else if ((styles & TextFormat.BOLD) != 0)
            {
                face = KqType.messageFace(context, KqType.SEMIBOLD);
            }
            else
            {
                face = null;
            }
        }

        @Override
        public void updateMeasureState(@NonNull final TextPaint paint)
        {
            applyFace(paint);
        }

        @Override
        public void updateDrawState(final TextPaint paint)
        {
            applyFace(paint);
            if ((styles & TextFormat.UNDERLINE) != 0)
            {
                paint.setUnderlineText(true);
            }
            if ((styles & TextFormat.STRIKE) != 0)
            {
                paint.setStrikeThruText(true);
            }
            if ((styles & TextFormat.CODE) != 0)
            {
                final int ink = inks.formatInk();
                if (ink != 0)
                {
                    paint.setColor(ink);
                }
                final int plate = inks.formatPlate();
                if (plate != 0)
                {
                    paint.bgColor = plate;
                }
            }
        }

        private void applyFace(final TextPaint paint)
        {
            if (face != null)
            {
                paint.setTypeface(face);
            }
            else if ((styles & TextFormat.BOLD) != 0)
            {
                // The system's Latin: its bold.
                BOLD_STYLE.updateMeasureState(paint);
            }
            if ((styles & TextFormat.ITALIC) != 0)
            {
                // The face's italic, or slanted where it has none (Plex comes without one).
                ITALIC_STYLE.updateMeasureState(paint);
            }
        }
    }

    /**
     * IBM Plex Mono, regular or medium for bold code; on Android 10 and later with Plex Sans Arabic after it, for the
     * script Plex Mono lacks (section 5). Null when the fonts cannot be read: the words keep their face.
     */
    @Nullable
    static Typeface monoFace(final Context context, final boolean medium)
    {
        synchronized (FACES_LOCK)
        {
            final Typeface known = medium ? monoMedium : mono;
            if (known != null)
            {
                return known;
            }
            Typeface built = null;
            try
            {
                final int monoFont = medium ? R.font.ibm_plex_mono_medium : R.font.ibm_plex_mono_regular;
                final int arabicFont = medium ? R.font.ibm_plex_sans_arabic_medium : R.font.ibm_plex_sans_arabic_regular;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                {
                    final Resources res = context.getResources();
                    built = new Typeface.CustomFallbackBuilder(
                            new FontFamily.Builder(new Font.Builder(res, monoFont).build()).build())
                            .addCustomFallback(new FontFamily.Builder(new Font.Builder(res, arabicFont).build()).build())
                            .setSystemFallback("monospace")
                            .build();
                }
                else
                {
                    built = KqType.fontResource(context, monoFont);
                }
            }
            catch (Throwable e)
            {
                built = null;
            }
            if (medium)
            {
                monoMedium = built;
            }
            else
            {
                mono = built;
            }
            return built;
        }
    }
}
