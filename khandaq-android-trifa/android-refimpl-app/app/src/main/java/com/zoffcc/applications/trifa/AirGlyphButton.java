package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.util.AttributeSet;
import android.view.Gravity;
import android.widget.TextView;

import androidx.annotation.ColorRes;
import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;
import androidx.annotation.StyleRes;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2): a button whose words may have a glyph before them, the two centred together as the kit's
 * buttons draw them ("Add the first person" with its person, "Block" with its sign). A compound drawable would stay
 * at the button's edge while the words stand in the middle; here the words are centred in the room after the glyph's
 * width, and the glyph is drawn just before the start of the words, in either direction. It is a TextView, as the
 * buttons of AirScreenKit are, so its callers keep setText, setEnabled and their accessibility as they are; TalkBack
 * reads the words only, the glyph is decoration in the words' colour.
 */
@SuppressLint({"ViewConstructor", "AppCompatCustomView"})
final class AirGlyphButton extends TextView
{
    @Nullable
    private Drawable glyph;
    private final int glyphSize;
    private final int glyphGap;
    private final int basePaddingStart;
    /** KHANDAQ (redesign v2, C08): whether the glyph gives its room to the words where a word would not fit beside it. */
    private boolean yieldsGlyph;
    /** False while the glyph gave its room to the words (yieldsGlyph). */
    private boolean glyphShown = true;

    AirGlyphButton(final Context context, @StyleRes final int style, @ColorRes final int words)
    {
        super(context, null, 0, style);
        setTextColor(words(context, words));
        setGravity(Gravity.CENTER);
        glyphSize = getResources().getDimensionPixelSize(R.dimen.kq_size_icon);
        glyphGap = getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        basePaddingStart = getPaddingStart();
    }

    /**
     * KHANDAQ (redesign v2, C08): from a layout (the answers of the request card), with the style and the words' colour
     * the layout gives it.
     */
    public AirGlyphButton(final Context context, final AttributeSet attrs)
    {
        super(context, attrs);
        glyphSize = getResources().getDimensionPixelSize(R.dimen.kq_size_icon);
        glyphGap = getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        basePaddingStart = getPaddingStart();
    }

    /**
     * The words' colours: the role given (kq_on_accent, kq_accent...), read through the palette in force, or the
     * quiet ink while the button waits (disabled).
     */
    static ColorStateList words(final Context context, @ColorRes final int role)
    {
        return new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                                  new int[]{AirUi.color(context, R.color.kq_ink_3), AirUi.color(context, role)});
    }

    /** The glyph before the words, tinted with the words' colour; 0 takes it away. */
    AirGlyphButton setGlyph(@DrawableRes final int drawable)
    {
        final Drawable loaded = drawable == 0 ? null : ContextCompat.getDrawable(getContext(), drawable);
        glyph = loaded == null ? null : DrawableCompat.wrap(loaded.mutate());
        if (glyph != null)
        {
            DrawableCompat.setTintList(glyph, getTextColors());
            glyph.setState(getDrawableState());
        }
        // The words are centred in the room after the glyph, so the two stand centred together.
        glyphShown = true;
        setPaddingRelative(basePaddingStart + (glyph == null ? 0 : glyphSize + glyphGap), getPaddingTop(),
                           getPaddingEnd(), getPaddingBottom());
        invalidate();
        return this;
    }

    /**
     * KHANDAQ (redesign v2, C08): the glyph gives its room to the words while a word of theirs would not fit beside it
     * (a long answer of the request card on a narrow phone, "Join" in Ukrainian at 360dp), and comes back once it does,
     * so no word breaks inside itself; off, the glyph always shows.
     */
    AirGlyphButton yieldGlyphToWords()
    {
        yieldsGlyph = true;
        requestLayout();
        return this;
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
    {
        if (glyph != null && yieldsGlyph && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED)
        {
            final int room = MeasureSpec.getSize(widthMeasureSpec) - basePaddingStart - getPaddingEnd() - glyphSize
                             - glyphGap;
            final boolean shown = fitsBeside(getText(), getPaint(), room);
            if (shown != glyphShown)
            {
                glyphShown = shown;
                setPaddingRelative(basePaddingStart + (shown ? glyphSize + glyphGap : 0), getPaddingTop(),
                                   getPaddingEnd(), getPaddingBottom());
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    /** Whether every word of {@code words} in {@code paint} fits the {@code room} beside the glyph, in pixels. */
    static boolean fitsBeside(final CharSequence words, final Paint paint, final int room)
    {
        for (final String word : words.toString().split("\\s+"))
        {
            if (paint.measureText(word) > room)
            {
                return false;
            }
        }
        return true;
    }

    /** Whether the glyph shows before the words now (it may give its room to them, yieldGlyphToWords). */
    boolean showsGlyph()
    {
        return glyph != null && glyphShown;
    }

    /**
     * KHANDAQ (redesign v2, C08): the glyph before the words in a colour of its own, as the kit's soft button draws it
     * (.id-act: the glyph in the action colour, the words in ink); the quiet ink while the button waits.
     */
    AirGlyphButton setGlyph(@DrawableRes final int drawable, @ColorRes final int role)
    {
        setGlyph(drawable);
        if (glyph != null)
        {
            DrawableCompat.setTintList(glyph, words(getContext(), role));
            glyph.setState(getDrawableState());
        }
        return this;
    }

    @Override
    protected void drawableStateChanged()
    {
        super.drawableStateChanged();
        if (glyph != null && glyph.isStateful() && glyph.setState(getDrawableState()))
        {
            invalidate();
        }
    }

    @Override
    protected void onDraw(final Canvas canvas)
    {
        super.onDraw(canvas);
        final Layout layout = getLayout();
        if (glyph == null || !glyphShown || layout == null || layout.getLineCount() == 0)
        {
            return;
        }
        final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        float wordsStart = rtl ? Float.NEGATIVE_INFINITY : Float.POSITIVE_INFINITY;
        for (int i = 0; i < layout.getLineCount(); i++)
        {
            wordsStart = rtl ? Math.max(wordsStart, layout.getLineRight(i))
                             : Math.min(wordsStart, layout.getLineLeft(i));
        }
        final float textLeft = getCompoundPaddingLeft();
        final int left = rtl ? Math.round(textLeft + wordsStart + glyphGap)
                             : Math.round(textLeft + wordsStart - glyphGap - glyphSize);
        final int room = getHeight() - getExtendedPaddingTop() - getExtendedPaddingBottom();
        final int top = getExtendedPaddingTop() + Math.max(0, (room - layout.getHeight()) / 2)
                        + (layout.getHeight() - glyphSize) / 2;
        glyph.setBounds(left, top, left + glyphSize, top + glyphSize);
        glyph.draw(canvas);
    }
}
