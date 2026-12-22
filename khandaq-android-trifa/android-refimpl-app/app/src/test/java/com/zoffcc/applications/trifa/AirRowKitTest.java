package com.zoffcc.applications.trifa;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.view.View;

import androidx.core.graphics.ColorUtils;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import com.zoffcc.applications.trifa.AirModel.Entry;
import com.zoffcc.applications.trifa.AirModel.EntryKind;
import com.zoffcc.applications.trifa.AirModel.NetworkState;
import com.zoffcc.applications.trifa.AirModel.PreviewStyle;
import com.zoffcc.applications.trifa.AirModel.Reach;

/**
 * KHANDAQ (redesign v2, 16.12.2026): the row of the chat list as the kit draws it. The online dot of a person on the
 * tile (docs/DESIGN-online-badge.md section 3, PRS-01) and no words of the reach in the row (decision O1); the time at
 * the end of the name's line; the counter on the accent; In transit as the kit's clock and count; the faces of the
 * kit: corners at 34 % of the side and the soft ground of a tone under initials that keep 4.5:1 on it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w360dp-h740dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirRowKitTest
{
    private static final String RES = "src/main/res/";

    // ---- the dot ----

    @Test
    public void the_dot_shows_on_a_person_whose_link_is_up_and_on_nothing_else()
    {
        assertTrue(entry(EntryKind.DIRECT, Reach.DIRECT).presenceDot());
        assertTrue("through a relay is online too", entry(EntryKind.DIRECT, Reach.RELAY).presenceDot());
        assertTrue("a contact without a conversation", entry(EntryKind.CONTACT, Reach.DIRECT).presenceDot());
        assertTrue(entry(EntryKind.CONTACT, Reach.RELAY).presenceDot());

        assertFalse("away", entry(EntryKind.DIRECT, Reach.away(300)).presenceDot());
        assertFalse("our request not answered", entry(EntryKind.CONTACT, Reach.PENDING).presenceDot());
        assertFalse("still being linked", entry(EntryKind.DIRECT, Reach.CONNECTING).presenceDot());
        assertFalse("a group with members online", entry(EntryKind.GROUP, Reach.group(5)).presenceDot());
        assertFalse("Saved Messages", entry(EntryKind.SAVED, Reach.LOCAL).presenceDot());
    }

    @Test
    public void no_dot_while_our_own_node_is_not_online()
    {
        for (final NetworkState own : new NetworkState[]{NetworkState.CONNECTING, NetworkState.RESTRICTED,
                                                          NetworkState.OFFLINE})
        {
            assertFalse(own.name(), entry(EntryKind.DIRECT, Reach.DIRECT).known(own).presenceDot());
            assertFalse(own.name(), entry(EntryKind.CONTACT, Reach.RELAY).known(own).presenceDot());
        }
        assertTrue(entry(EntryKind.DIRECT, Reach.DIRECT).known(NetworkState.RELAY).presenceDot());
    }

    @Test
    public void the_dot_is_drawn_on_the_bottom_end_corner_and_mirrored_right_to_left() throws Exception
    {
        final Context context = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);
        final int live = BubbleTokens.color("kq_live_dot", false);
        final int surface = BubbleTokens.color("kq_surface", false);
        final AirTileView tile = new AirTileView(context);
        tile.bind(AirTileView.Kind.PERSON, "Aisha Rahman", 2);
        // The test's resources give the tokens' numbers as they are (BubbleTokens.context): the row's tile of 48 with
        // its dot of 12 and the ring of 2 (kq_stroke_focus) inside the square, its centre 8 from the bottom and the end.
        final float dot = context.getResources().getDimension(R.dimen.kq_size_presence_dot);
        final float ringWidth = context.getResources().getDimension(R.dimen.kq_stroke_focus);
        final int side = Math.round(context.getResources().getDimension(R.dimen.kq_size_tile_phone));
        assertEquals(48, side);
        tile.measure(View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY));
        tile.layout(0, 0, side, side);
        final int centre = Math.round(dot / 2f + ringWidth);
        assertEquals(8, centre);
        final int x = side - centre;
        final int y = side - centre;
        assertFalse("no dot before setPresence", near(drawn(tile).getPixel(x, y), live));

        tile.setPresence(true, surface, false);
        final Bitmap on = drawn(tile);
        assertTrue("the dot " + Integer.toHexString(on.getPixel(x, y)), near(on.getPixel(x, y), live));
        // The ring between the dot and the tile's ground is the ground the row stands on.
        assertTrue("the ring", near(on.getPixel(x + Math.round(dot / 2f + ringWidth / 2f), y), surface));
        // The other bottom corner has none.
        assertFalse(near(on.getPixel(centre, y), live));
        tile.setPresence(false, surface, false);
        assertFalse("gone again", near(drawn(tile).getPixel(x, y), live));

        // Right to left it stands on the other corner. The test's application has no right-to-left support, so a
        // tile resolves left to right here: the mirror is read in the code.
        final String code = BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/AirTileView.java");
        final String draw = code.substring(code.indexOf("private void drawPresence("));
        assertTrue(draw.contains("final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;"));
        assertTrue(draw.contains("final float cx = rtl ? outer : getWidth() - outer;"));
    }

    // ---- the faces ----

    @Test
    public void the_initials_keep_four_and_a_half_to_one_on_the_soft_ground_of_their_tone()
    {
        for (final boolean dark : new boolean[]{false, true})
        {
            final int surface = BubbleTokens.color("kq_surface", dark);
            for (int tone = 1; tone <= 6; tone++)
            {
                final int ink = BubbleTokens.color("kq_tone_" + tone, dark);
                final int ground = ColorUtils.blendARGB(surface, ink, AirTileView.TONE_GROUND);
                final double ratio = ColorUtils.calculateContrast(ink, ground);
                assertTrue((dark ? "dark" : "light") + " tone " + tone + ": " + ratio, ratio >= 4.5);
            }
            // Ours: on-accent on the accent; Saved Messages: the accent bookmark on the selected tint.
            assertTrue(ColorUtils.calculateContrast(BubbleTokens.color("kq_on_accent", dark),
                                                    BubbleTokens.color("kq_accent", dark)) >= 4.5);
            assertTrue(ColorUtils.calculateContrast(BubbleTokens.color("kq_accent", dark),
                                                    BubbleTokens.color("kq_selected", dark)) >= 3);
        }
    }

    @Test
    public void the_tile_takes_the_kits_corners_and_initials()
    {
        assertEquals("0.34", BubbleTokens.ratios().get("kq_ratio_avatar_corner"));
        final String tile = BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/AirTileView.java");
        assertTrue(tile.contains("cornerRatio = ResourcesCompat.getFloat(res, R.dimen.kq_ratio_avatar_corner);"));
        assertTrue(tile.contains("radius = side * cornerRatio;"));
        assertEquals(0.365f, AirTileView.INITIALS_PART, 0f);
    }

    /** KHANDAQ (redesign v2, X3 of the shots of W1): a group's tile is single, as the kit's, no tile behind it. */
    @Test
    public void a_group_tile_is_single()
    {
        final String tile = BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/AirTileView.java");
        final String draw = tile.substring(tile.indexOf("protected void onDraw(final Canvas canvas)"),
                                           tile.indexOf("protected void dispatchDraw("));
        assertFalse(draw.contains("Kind.GROUP"));
        assertFalse(draw.contains("canvas.translate("));
        assertFalse(tile.contains("air_back_tile_offset"));
    }

    // ---- the row ----

    @Test
    public void the_row_has_no_words_of_the_reach_and_the_time_ends_the_names_line()
    {
        final String row = BubbleTokens.read(RES + "layout/air_row.xml");
        assertFalse(row.contains("air_row_reach"));
        final int name = row.indexOf("android:id=\"@+id/air_row_name\"");
        final int time = row.indexOf("android:id=\"@+id/air_row_time\"");
        final int delivery = row.indexOf("android:id=\"@+id/air_row_delivery\"");
        final int secondLine = row.indexOf("<LinearLayout", name);
        assertTrue(name > 0 && time > name && time < secondLine && delivery > secondLine);
        final String adapter = BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/AirAdapter.java");
        assertTrue(adapter.contains("time.setTextColor(AirUi.color(context, fresh ? R.color.kq_accent : R.color.kq_ink_2));"));
        assertTrue(adapter.contains("tile.setPresence(next.presenceDot(), rowGround(context, false), sameChat);"));
        // TalkBack still hears the reach (the sentence of the row).
        assertTrue(BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/AirUi.java")
                              .contains("append(text, reachText(context, entry.reach), join);"));
    }

    @Test
    public void the_counter_is_on_the_accent_and_in_transit_is_the_clock_of_the_kit()
    {
        final String row = BubbleTokens.read(RES + "layout/air_row.xml");
        final String unread = row.substring(row.indexOf("android:id=\"@+id/air_row_unread\""));
        assertTrue(unread.contains("android:backgroundTint=\"?attr/kqAccent\""));
        assertTrue(unread.contains("android:textColor=\"?attr/kqOnAccent\""));
        final String transit = row.substring(row.indexOf("android:id=\"@+id/air_row_transit\""),
                                             row.indexOf("android:id=\"@+id/air_row_transit_text\""));
        assertFalse("no plate under it", transit.contains("android:background="));
        assertTrue(transit.contains("@drawable/kq_ic_clock_3"));
        assertTrue(transit.contains("?attr/kqTransit"));
    }

    @Test
    public void the_filter_shown_is_in_the_accent_with_its_line()
    {
        final String pill = BubbleTokens.read(RES + "layout/air_pill.xml");
        assertTrue(pill.contains("android:minHeight=\"@dimen/kq_size_target_android\""));
        assertTrue(pill.contains("android:minWidth=\"@dimen/kq_size_target_android\""));
        assertTrue(pill.contains("android:background=\"@drawable/air_bg_tab_line\""));
        final String words = BubbleTokens.read(RES + "color/air_pill_text.xml");
        assertTrue(words.contains("<item android:color=\"?attr/kqAccent\" android:state_selected=\"true\" />"));
        assertTrue(words.contains("<item android:color=\"?attr/kqInk2\" />"));
        final String line = BubbleTokens.read(RES + "drawable/air_bg_tab_line.xml");
        assertTrue(line.contains("android:state_selected=\"true\""));
        assertTrue(line.contains("?attr/kqAccent"));
    }

    // ---- helpers ----

    private static Entry entry(final EntryKind kind, final Reach reach)
    {
        return new Entry("f:A", kind, "Aisha", reach, "", PreviewStyle.MESSAGE, null, "", 0L, 0, 0, false, null,
                         AirModel.Tone.index("f:A"));
    }

    private static Bitmap drawn(final View view)
    {
        final Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        view.draw(canvas);
        return bitmap;
    }

    private static boolean near(final int pixel, final int colour)
    {
        return Math.abs(Color.red(pixel) - Color.red(colour)) <= 8
               && Math.abs(Color.green(pixel) - Color.green(colour)) <= 8
               && Math.abs(Color.blue(pixel) - Color.blue(colour)) <= 8;
    }
}
