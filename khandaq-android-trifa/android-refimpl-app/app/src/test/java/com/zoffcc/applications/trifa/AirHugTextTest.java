package com.zoffcc.applications.trifa;

import android.content.Context;
import android.util.TypedValue;
import android.view.View;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (19.12.2026, main: at 200 % Copy link on two lines, in Russian, stood at the start of its button, Copy ID
 * on one in the middle): a label that wraps is as wide as its widest line (AirScreenKit.HugText), so its button
 * and a profile tile one a row put the glyph and the words in the middle; its lines break where they did.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirHugTextTest
{
    private static TextView measured(final TextView text, final int width)
    {
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, 40f);
        text.setText("Скопировать ссылку");
        text.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
                     View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        text.layout(0, 0, text.getMeasuredWidth(), text.getMeasuredHeight());
        return text;
    }

    @Test
    public void two_lines_are_as_wide_as_the_widest_and_break_where_they_did()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final TextView plain = new TextView(context);
        final TextView hug = new AirScreenKit.HugText(context);
        // Narrower than the two words on one line, a little wider than the longer of them.
        plain.setTextSize(TypedValue.COMPLEX_UNIT_PX, 40f);
        final float word = Math.max(plain.getPaint().measureText("Скопировать"), plain.getPaint().measureText("ссылку"));
        final int width = (int) Math.ceil(word * 1.4f);
        assertTrue(width < plain.getPaint().measureText("Скопировать ссылку"));
        measured(plain, width);
        measured(hug, width);
        assertEquals(2, plain.getLayout().getLineCount());
        assertEquals("a text that wraps takes the width it is given", width, plain.getMeasuredWidth());
        assertEquals(2, hug.getLayout().getLineCount());
        assertEquals(AirScreenKit.HugText.hugWidth(hug.getLayout(), 0), hug.getMeasuredWidth());
        assertTrue(hug.getMeasuredWidth() < width);
        assertEquals("Скопировать ", hug.getText().subSequence(hug.getLayout().getLineStart(0),
                                                                hug.getLayout().getLineEnd(0)).toString());
    }

    @Test
    public void one_line_keeps_its_own_width()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final TextView plain = measured(new TextView(context), 5000);
        final TextView hug = measured(new AirScreenKit.HugText(context), 5000);
        assertEquals(1, hug.getLayout().getLineCount());
        assertEquals(plain.getMeasuredWidth(), hug.getMeasuredWidth());
    }

    /** The soft button (My QR code's Copy ID and Copy link) and a profile tile one a row use it, in the middle. */
    @Test
    public void the_button_and_the_tile_put_two_lines_in_the_middle()
    {
        final String java = "src/main/java/com/zoffcc/applications/trifa/";
        final String kit = ChatPinsTest.bare(ChatPinsTest.read(java + "AirScreenKit.java"));
        final String soft = ChatPinsTest.body(kit, "staticLinearLayoutsoftButton(");
        assertTrue(soft, soft.contains("finalTextViewtext=newHugText(context,null,0,R.style.Widget_KQ_Air_ButtonRowText);"));
        assertTrue(soft.contains("text.setGravity(Gravity.CENTER);"));
        final String you = ChatPinsTest.bare(ChatPinsTest.read(java + "AirYouScreen.java"));
        assertTrue(you.contains("label=newAirScreenKit.HugText(context);"));
        final String wide = ChatPinsTest.body(you, "voidsetWide(finalbooleanoneRow)");
        assertTrue(wide, wide.contains("setGravity(Gravity.CENTER);"));
        assertTrue(wide.contains("params.width=ViewGroup.LayoutParams.WRAP_CONTENT;params.weight=0f;"));
        assertTrue(wide.contains("label.setGravity(Gravity.CENTER);label.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);"));
    }
}
