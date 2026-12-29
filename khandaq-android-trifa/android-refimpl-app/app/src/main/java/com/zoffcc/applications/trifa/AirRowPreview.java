package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ReplacementSpan;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.graphics.drawable.DrawableCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2, C02): the second line of a chat's row as the kit's list draws it. A group's message reads
 * "Zaid · Take me!": the sender strong in the line's colour, a middle dot, the words; a photo, a video or a voice note
 * has its glyph before its word (the microphone, then "Voice message"), in the muted colour of the kit's glyphs.
 * TalkBack hears the row's own sentence (AirUi.rowDescription), which says the sender as "Zaid: Take me!".
 */
final class AirRowPreview
{
    /** Between the sender and the words, as the kit writes it in every language. */
    static final String AUTHOR_DOT = " \u00B7 ";
    /** The character a glyph stands on in the line. */
    static final char GLYPH_SLOT = '\uFFFC';

    private AirRowPreview()
    {
    }

    /** The line of {@code entry}'s preview, its sender and its glyph drawn. */
    static CharSequence line(final Context context, final AirModel.Entry entry)
    {
        final SpannableStringBuilder line = new SpannableStringBuilder();
        if (!entry.previewAuthor.isEmpty())
        {
            // docs/NAMES.md §6.2: the name isolated, so the dot and the words stand where the line's direction puts
            // them; strong in the line's colour, as the kit's <b>.
            line.append(NameRules.isolate(entry.previewAuthor));
            line.setSpan(new AirAdapter.FaceSpan(KqType.faceFor(context, KqType.SEMIBOLD, entry.previewAuthor)),
                         0, line.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            line.append(AUTHOR_DOT);
        }
        final int glyph = glyphOf(entry.previewMedia);
        if (glyph != 0)
        {
            final Drawable drawn = AppCompatResources.getDrawable(context, glyph);
            if (drawn != null)
            {
                final int at = line.length();
                line.append(GLYPH_SLOT);
                // The kit's glyph of a line in the muted colour, whatever the colour of the words.
                final int size = context.getResources().getDimensionPixelSize(R.dimen.kq_size_icon_small);
                line.setSpan(new GlyphSpan(drawn, size, AirUi.color(context, R.color.kq_ink_2)), at, at + 1,
                             Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                line.append(' ');
            }
        }
        line.append(AirAdapter.peopleWords(context, entry.preview, KqType.REGULAR));
        return line;
    }

    /**
     * What TalkBack hears of the preview: "Sender: words" for a group's message, else the words. KHANDAQ (inbox
     * #256, docs/CHATLIST-LINE.md rule 12): the caption of a picture or of an album after its kind, as a label and
     * what it labels (docs/SPOKEN.md section 1): "Photo: The sea this morning".
     */
    static String spoken(final Context context, final AirModel.Entry entry)
    {
        final String words = (entry.previewKind.isEmpty() || entry.preview.isEmpty())
                             ? entry.preview : entry.previewKind + SpokenJoin.of(context).label + entry.preview;
        if (entry.previewAuthor.isEmpty() || words.isEmpty())
        {
            return words;
        }
        return context.getString(R.string.chat_list_preview_sender, NameRules.isolate(entry.previewAuthor), words);
    }

    /** The kit's glyph of a kind of media; 0 for none. */
    @DrawableRes
    static int glyphOf(@Nullable final AirModel.PreviewMedia media)
    {
        if (media == null)
        {
            return 0;
        }
        switch (media)
        {
            case PHOTO:
                return R.drawable.kq_ic_image;
            case VIDEO:
                return R.drawable.kq_ic_video;
            case VOICE:
                return R.drawable.kq_ic_mic;
            case ALBUM:
                // KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 9): an album's own, whatever it holds.
                return R.drawable.kq_ic_images;
            case NONE:
            default:
                return 0;
        }
    }

    /** A glyph in a line of text, as wide as it is high, centred on the text's letters. */
    static final class GlyphSpan extends ReplacementSpan
    {
        private final Drawable glyph;
        private final int size;

        GlyphSpan(final Drawable drawable, final int size, final int tint)
        {
            this.glyph = DrawableCompat.wrap(drawable.mutate());
            DrawableCompat.setTint(this.glyph, tint);
            this.size = size;
            this.glyph.setBounds(0, 0, size, size);
        }

        @Override
        public int getSize(@NonNull final Paint paint, final CharSequence text, final int start, final int end,
                           @Nullable final Paint.FontMetricsInt metrics)
        {
            if (metrics != null)
            {
                // The line keeps the height of its letters: the glyph is no taller than they are.
                paint.getFontMetricsInt(metrics);
            }
            return size;
        }

        @Override
        public void draw(@NonNull final Canvas canvas, final CharSequence text, final int start, final int end,
                         final float x, final int top, final int y, final int bottom, @NonNull final Paint paint)
        {
            final Paint.FontMetricsInt letters = paint.getFontMetricsInt();
            final float middle = y + (letters.ascent + letters.descent) / 2f;
            canvas.save();
            canvas.translate(x, middle - size / 2f);
            glyph.draw(canvas);
            canvas.restore();
        }

        int size()
        {
            return size;
        }
    }
}
