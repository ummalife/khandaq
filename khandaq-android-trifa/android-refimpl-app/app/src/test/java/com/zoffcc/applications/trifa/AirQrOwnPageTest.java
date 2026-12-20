package com.zoffcc.applications.trifa;

import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.TextPaint;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (QA 20.12.2026, main): our own QR page on a phone of 1080 x 2400 (411 x 914 dp), in Russian. Copy ID and
 * Copy link stood under the bar of Share, out of sight, and Copy link took two lines (reg-m36/A-qr). As in the kit's
 * "My QR code" and on iOS: the code at most qr-page, the page 16 in from the sides, and the pair with the kit's
 * smaller words and narrower sides (.id-actions .id-act), so Copy link takes one line.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirQrOwnPageTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    /** A phone of 1080 x 2400 at 420 dpi. */
    private static final int PHONE_DP = 411;

    private static File fonts()
    {
        final File here = new File(RES + "font");
        return here.isDirectory() ? here : new File("app/" + RES + "font");
    }

    private static String string(final String folder, final String file, final String name)
    {
        final Matcher found = Pattern.compile("<string name=\"" + name + "\"[^>]*>([^<]*)</string>").matcher(
                read(RES + folder + "/" + file));
        assertTrue(folder + " " + name, found.find());
        return found.group(1);
    }

    @Test
    public void the_pair_holds_copy_link_on_one_line_on_a_phone_411_wide_in_russian()
    {
        final String link = string("values-ru", "strings_links.xml", "link_copy");
        final String id = string("values-ru", "strings_air.xml", "air_you_copy");
        assertEquals("Скопировать ссылку", link);
        // A half of the row: the page 16 in from each side, the row's gap; in it the pair's sides, the glyph, its gap.
        final float space8 = BubbleTokens.dimension("kq_space_8");
        final float half = (PHONE_DP - 2 * BubbleTokens.dimension("kq_space_16") - space8) / 2f;
        final int words = (int) (half - 2 * space8 - BubbleTokens.dimension("kq_size_icon") - space8);
        final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(Typeface.createFromFile(new File(fonts(), "ibm_plex_sans_medium.ttf")));
        paint.setTextSize(BubbleTokens.dimension("kq_text_caption"));
        assertTrue(link + " in " + words, AirYouScreen.labelFits(link, paint, words, 1));
        assertTrue(id + " in " + words, AirYouScreen.labelFits(id, paint, words, 1));
    }

    /** What the measuring above takes from the page, in its sources. */
    @Test
    public void our_own_page_takes_the_kit_s_code_sides_and_pair()
    {
        final String page = read(JAVA + "AirQrFullScreen.java");
        final String show = bare(body(page, "private static Dialog show(final Activity activity, final String link, "
                                            + "@StringRes final int titleText"));
        // 16 in from the sides on our own page (iOS: KQSpace.x16), 24 as before for a code alone; 24 over and under.
        assertTrue(show.contains("finalintinset=(ownId==null)?margin:res.getDimensionPixelSize(R.dimen.kq_space_16);"));
        assertTrue(show.contains("column.setPadding(inset,margin,inset,margin);"));
        // Our own code at most qr-page (the kit's .id-qr-frame.big, iOS's KQSize.qrPage), a code alone up to qr-max;
        // the room inside 24 on either side, as iOS's.
        assertTrue(show.contains("finalintroom=Math.min(metrics.widthPixels,metrics.heightPixels)-2*margin;"));
        assertTrue(show.contains("finalintmost=(ownId==null)?room:Math.min(room,res.getDimensionPixelSize("
                                 + "R.dimen.kq_size_qr_page));code.setSide(side(code.moduleCount(),most,"));
        // Copy ID and Copy link as the kit's pair, side by side in the row of two lines at most.
        assertTrue(show.contains("pair(copyId);pair(copyLink);column.addView(AirScreenKit.buttonRowOfTwoLines("
                                 + "activity,copyId,copyLink),rowParams);"));
        final String pair = bare(body(page, "private static void pair(final View button)"));
        assertTrue(pair.contains("finalintside=res.getDimensionPixelSize(R.dimen.kq_space_8);"));
        assertTrue(pair.contains("button.setPaddingRelative(side,button.getPaddingTop(),side,"
                                 + "button.getPaddingBottom());"));
        assertTrue(pair.contains("TextViewCompat.setTextAppearance((TextView)child,"
                                 + "R.style.TextAppearance_KQ_Air_CaptionMedium);"));
        // That style is what the measuring takes: caption's size at the label's weight, Plex Medium.
        final String air = read(RES + "values/air_type.xml").replaceAll("\\s+", "");
        assertTrue(air.contains("<stylename=\"TextAppearance.KQ.Air.CaptionMedium\""
                                + "parent=\"TextAppearance.KQ.Caption\"><itemname=\"android:fontFamily\">"
                                + "@font/ibm_plex_sans_medium</item>"));
        final String kq = read(RES + "values/kq_type.xml").replaceAll("\\s+", "");
        assertTrue(kq.contains("<stylename=\"TextAppearance.KQ.Caption\"parent=\"\"><itemname=\"android:textSize\">"
                               + "@dimen/kq_text_caption</item>"));
        // The soft button and the row the measuring counts: the glyph and the gap before the words, the row's gap.
        final String kit = bare(read(JAVA + "AirScreenKit.java"));
        final String soft = bare(body(read(JAVA + "AirScreenKit.java"), "static LinearLayout softButton("));
        assertTrue(soft.contains("finalintsize=res.getDimensionPixelSize(R.dimen.kq_size_icon);"));
        assertTrue(soft.contains("textParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));"));
        assertTrue(kit.contains("gap=context.getResources().getDimensionPixelSize(R.dimen.kq_space_8);"));
    }
}
