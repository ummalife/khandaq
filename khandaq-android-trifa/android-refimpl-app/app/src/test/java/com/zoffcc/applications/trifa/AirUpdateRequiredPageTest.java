package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C01): "Update Khandaq to continue" drawn with the kit's parts, its ways unchanged: Update on
 * the bar above the keyboard, off while busy with the reason under it, Continue for now only after a failure, Back
 * leaves the app. Unit tests run without the app's resources, so the wiring is checked in the source.
 */
public class AirUpdateRequiredPageTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_page_has_the_closed_bar_with_its_title_and_the_glyph_over_the_reason()
    {
        final String page = BubbleTokens.read(JAVA + "AirUpdateRequiredActivity.java");
        assertFalse(page.contains("headerRule()"));
        assertTrue(page.contains("bar.setTitle(words.title);"));
        final int hero = page.indexOf("AirScreenKit.heroTile(this, R.drawable.kq_ic_download, R.color.kq_sunken,");
        final int reason = page.indexOf("column.addView(AirScreenKit.pageBody(this, words.reason), reasonParams);");
        assertTrue(hero > 0 && reason > hero);
        assertTrue(page.contains("final TextView more = AirScreenKit.linkButton(this,"
                                 + " getString(R.string.air_update_more), 0);"));
        assertTrue(page.contains("more.setOnClickListener(v -> StorePage.openWeb(this, url));"));
    }

    @Test
    public void update_and_continue_for_now_keep_their_ways()
    {
        final String page = BubbleTokens.read(JAVA + "AirUpdateRequiredActivity.java");
        assertTrue(page.contains("update = AirScreenKit.accentButton(this, getString(R.string.air_update_update),"
                                 + " R.drawable.kq_ic_download);"));
        assertTrue(page.contains("update.setOnClickListener(v -> pressUpdate());"));
        assertTrue(page.contains("carryOn = AirScreenKit.linkButton(this, getString(R.string.air_update_continue),"
                                 + " 0);"));
        assertTrue(page.contains("UpdateFlow.continueForNow();\n            finish();"));
        assertTrue("Continue for now only after a failure", page.contains("carryOn.setVisibility(View.GONE);"));
        assertTrue(page.contains("update.setEnabled(!busy);"));
        assertTrue("Back leaves the app", page.contains("moveTaskToBack(true);"));
    }
}
