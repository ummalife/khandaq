package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.R;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C02; DIFFS.md W1, main's decisions 17.12.2026): the list's empty states as the kit's: the glyph
 * of the state on a badge of the soft accent (state-badge 72, its corners at avatar-corner of its side), the title, the
 * words under it and the main button in the accent; the same words and actions for every state. The Saved Messages
 * row no longer says "only on this device", which its own header says now; with nothing saved it says "no messages
 * yet". Views of the app need its resources, which unit tests lack, so the sources are read.
 */
public class ListEmptyKitTest
{
    private static final String RES = "src/main/res/";

    @Test
    public void the_empty_state_has_the_kits_badge_title_words_and_button()
    {
        final String layout = read(RES + "layout/air_empty.xml");
        final int badge = layout.indexOf("android:id=\"@+id/air_empty_badge\"");
        final int title = layout.indexOf("android:id=\"@+id/air_empty_title\"");
        final int words = layout.indexOf("android:id=\"@+id/air_empty_body\"");
        final int action = layout.indexOf("android:id=\"@+id/air_empty_action\"");
        assertTrue(badge > 0 && title > badge && words > title && action > words);
        assertTrue(layout.contains("android:layout_width=\"@dimen/kq_size_state_badge\""));
        assertTrue(layout.contains("android:tint=\"?attr/kqAccent\""));
        assertTrue(layout.contains("android:textAppearance=\"@style/TextAppearance.KQ.Display\""));
        assertTrue(layout.contains("android:textAppearance=\"@style/TextAppearance.KQ.Air.LabelRegular\""));
        assertTrue(layout.contains("style=\"@style/Widget.KQ.Air.Button.Accent\""));
        assertTrue(layout.contains("android:textColor=\"?attr/kqOnAccent\""));
        assertFalse("no number of its own", layout.contains("14dp"));

        final String adapter = java("AirAdapter.java");
        assertTrue(adapter.contains("ground.setColor(AirUi.color(context, R.color.kq_selected));"));
        assertTrue(adapter.contains("ground.setCornerRadius(res.getDimension(R.dimen.kq_size_state_badge) "
                                    + "* ResourcesCompat.getFloat(res, R.dimen.kq_ratio_avatar_corner));"));
        assertTrue(body(adapter, "void bind(final AirModel.EmptyState next, final AirModel.NetworkState ownNode)")
                           .contains("glyph.setImageResource(glyphOf(next));"));
    }

    @Test
    public void each_state_has_its_glyph()
    {
        assertEquals(R.drawable.kq_ic_messages_square, AirAdapter.glyphOf(AirModel.EmptyState.NOTHING_YET));
        assertEquals(R.drawable.kq_ic_search, AirAdapter.glyphOf(AirModel.EmptyState.NO_MATCH));
        assertEquals(R.drawable.kq_ic_user_plus, AirAdapter.glyphOf(AirModel.EmptyState.NO_REQUESTS));
        assertEquals(R.drawable.kq_ic_clock_3, AirAdapter.glyphOf(AirModel.EmptyState.NO_TRANSIT));
        assertEquals(R.drawable.kq_ic_heart, AirAdapter.glyphOf(AirModel.EmptyState.NO_FAVORITES));
        assertEquals(R.drawable.kq_ic_users, AirAdapter.glyphOf(AirModel.EmptyState.NO_ONLINE));
        assertEquals(R.drawable.kq_ic_network, AirAdapter.glyphOf(AirModel.EmptyState.PRESENCE_UNKNOWN));
        assertEquals(R.drawable.kq_ic_messages_square, AirAdapter.glyphOf(null));
    }

    @Test
    public void saved_messages_with_nothing_saved_says_no_messages_yet()
    {
        final String saved = body(java("AirRepository.java"), "private static AirModel.Entry savedEntry(");
        assertTrue(saved.contains("preview = context.getString(R.string.air_hint_no_messages); "
                                  + "style = AirModel.PreviewStyle.HINT;"));
        assertFalse(saved.contains("air_hint_saved"));
        // Its own header says where they are kept (C09).
        assertTrue(java("AirChatPanel.java").contains("activity.getString(R.string.air_hint_saved)"));
    }
}
