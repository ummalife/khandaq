package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.text.Layout;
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
        setPaddingRelative(basePaddingStart + (glyph == null ? 0 : glyphSize + glyphGap), getPaddingTop(),
                           getPaddingEnd(), getPaddingBottom());
        invalidate();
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
        if (glyph == null || layout == null || layout.getLineCount() == 0)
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
