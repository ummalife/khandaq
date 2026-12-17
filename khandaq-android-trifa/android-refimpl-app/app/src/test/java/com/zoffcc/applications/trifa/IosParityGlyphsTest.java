package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, 17.12.2026; main's reverse check against iOS): what iOS drew in the kit's pieces and Android had
 * not. The screen of our node's state has the hero of Settings > Network, its glyph in the colour of the state; a new
 * recovery key stands on the kit's card under the tile of a secret; Erase everything is the kit's question card with
 * the bin in the danger colour, its hold kept; the password's row has the key; the wallpaper's row of a dossier has the
 * image, as Appearance and Your photo have it.
 */
public class IosParityGlyphsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String code(final String name)
    {
        return ChatPinsTest.bare(ChatPinsTest.read(JAVA + name));
    }

    @Test
    public void the_state_of_our_node_stands_under_the_network_s_disc_in_its_colour()
    {
        final String screen = code("AirNetworkActivity.java");
        ChatPinsTest.assertInOrder(screen, "finalViewhero=AirScreenKit.heroDisc(this,R.drawable.kq_ic_network);",
                                   "glyph=glyphIn(hero);", "title=AirScreenKit.pageTitle(this,\"\");",
                                   "meaning=AirScreenKit.pageBody(this,\"\");",
                                   "AirScreenKit.addSection(column,null,null,hero,title,meaning);");
        assertTrue(screen.contains("ImageViewCompat.setImageTintList(glyph,ColorStateList.valueOf(AirUi.color(this,"
                                   + "alarm?R.color.kq_danger:(live?R.color.kq_live:R.color.kq_ink_3))));"));
        assertFalse("no dot any more", screen.contains("R.drawable.air_bg_dot"));
    }

    @Test
    public void a_new_recovery_key_stands_on_the_kit_s_card_under_the_tile_of_a_secret()
    {
        final String key = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "PinActivity.java"),
                                                               "private void showKey("));
        ChatPinsTest.assertInOrder(key, "AirScreenKit.heroTile(this,R.drawable.kq_ic_key_round,R.color.kq_sunken,"
                                        + "R.color.kq_accent)",
                                   "column.addView(hero,column.indexOfChild(titleView),AirScreenKit.matchWidth());",
                                   "AirScreenKit.text(this,R.style.TextAppearance_KQ_MonoEntry,R.color.kq_ink);",
                                   "text.setText(LockVault.recoveryText(key));",
                                   "finalLinearLayoutcard=AirScreenKit.card(this,true);", "card.addView(text,",
                                   "R.string.air_lock_recovery_kept");
    }

    @Test
    public void erase_everything_is_the_kit_s_question_card_and_still_waits_for_the_hold()
    {
        final String question = code("LockEraseQuestion.java");
        ChatPinsTest.assertInOrder(question, "AirScreenKit.heroDisc(activity,R.drawable.kq_ic_trash_2,R.color.kq_sunken,"
                                             + "R.color.kq_danger,R.dimen.air_hero_disc_glyph);",
                                   "AirSheet.card(activity,hero,activity.getString(R.string.air_lock_erase_everything),"
                                   + "words);",
                                   "sheet.fillVerb(activity.getString(R.string.air_lock_erase_everything),"
                                   + "R.drawable.kq_ic_trash_2,true,v->{",
                                   "v.postDelayed(holdDone,HOLD_SECONDS*1000L);", "sheet.cancelLink();");
        // The filled verb leaves the closing to its listener, so a press without the hold asks once more.
        final String sheet = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirSheet.java"),
                                                                 "TextView fillVerb("));
        assertTrue(sheet.contains("button.setOnClickListener(onClick);"));
        assertFalse(sheet.contains("dismissThen"));
    }

    @Test
    public void the_password_s_row_has_the_key_and_the_dossier_s_wallpaper_the_image()
    {
        assertTrue(code("ProfileDetailsActivity.java").contains(
                "R.string.air_first_password_set),true).icon(R.drawable.kq_ic_key_round);"));
        final String dossier = ChatPinsTest.read("src/main/res/layout/air_dossier.xml");
        final int row = dossier.indexOf("android:id=\"@+id/air_dossier_wallpaper_row\"");
        assertTrue(row > 0);
        final int glyph = dossier.indexOf("android:src=", row);
        assertTrue(dossier.startsWith("android:src=\"@drawable/kq_ic_image\"", glyph));
    }
}
