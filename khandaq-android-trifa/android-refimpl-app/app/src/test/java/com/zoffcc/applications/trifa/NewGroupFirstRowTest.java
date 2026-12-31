package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-01): New group with the keyboard up. The column of the screen ends at the bar with Create group, and
 * the bar cut the first contact to invite. The column moves up by what the bar cuts, if the name field, what the
 * keyboard came for, stays whole under the header; a row tapped comes whole into sight. The numbers are those of a
 * screen of 1080 x 2340 at 440 dpi with a keyboard of 836 px, read from its pixels: the header ends at 312, the name
 * field starts at 442, the first contact stands from 1158 to 1332, and the bar starts at 1241 while the line under
 * Create group says why it waits (an empty name), at 1309 without that line, and at 2076 with no keyboard.
 */
public class NewGroupFirstRowTest
{
    private static final int HEADER_BOTTOM = 312;
    private static final int FIELD_TOP = 442;
    private static final int ROW_BOTTOM = 1332;
    private static final int BAR_WITH_LINE = 1241;
    private static final int BAR_WITHOUT_LINE = 1309;
    private static final int BAR_WITHOUT_KEYBOARD = 2076;
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void with_the_line_under_the_button_the_first_contact_comes_up_by_what_the_bar_cuts()
    {
        assertEquals(91, lift(ROW_BOTTOM, FIELD_TOP, HEADER_BOTTOM, BAR_WITH_LINE));
        // Only the distances count: the same in a column scrolled by 40.
        assertEquals(91, lift(ROW_BOTTOM - 40, FIELD_TOP - 40, HEADER_BOTTOM - 40, BAR_WITH_LINE - 40));
    }

    @Test
    public void without_the_line_it_comes_up_by_less()
    {
        assertEquals(23, lift(ROW_BOTTOM, FIELD_TOP, HEADER_BOTTOM, BAR_WITHOUT_LINE));
        // The field may come up to the header itself: it is still whole.
        assertEquals(23, lift(ROW_BOTTOM, HEADER_BOTTOM + 23, HEADER_BOTTOM, BAR_WITHOUT_LINE));
    }

    @Test
    public void without_the_keyboard_nothing_moves()
    {
        assertEquals(0, lift(ROW_BOTTOM, FIELD_TOP, HEADER_BOTTOM, BAR_WITHOUT_KEYBOARD));
        // A row that ends where the bar starts is whole.
        assertEquals(0, lift(ROW_BOTTOM, FIELD_TOP, HEADER_BOTTOM, ROW_BOTTOM));
    }

    @Test
    public void a_keyboard_too_tall_for_both_leaves_the_name_field_where_it_is()
    {
        // The field has 130 px under the header: a cut of 250, or of one pixel more than 130, moves nothing.
        assertEquals(0, lift(ROW_BOTTOM, FIELD_TOP, HEADER_BOTTOM, ROW_BOTTOM - 250));
        assertEquals(0, lift(ROW_BOTTOM, FIELD_TOP, HEADER_BOTTOM, ROW_BOTTOM - 131));
    }

    @Test
    public void a_list_scrolled_under_the_header_stays()
    {
        // The person scrolled the column: the field is out of sight above, the first row cut at both ends; it stays.
        assertEquals(0, lift(HEADER_BOTTOM + 114, HEADER_BOTTOM - 700, HEADER_BOTTOM, HEADER_BOTTOM + 100));
    }

    /** The screen asks the rule each time its column changes height, and a row tapped asks to be in sight whole. */
    @Test
    public void the_screen_asks_the_rule_as_its_column_changes_height_and_a_tapped_row_comes_into_sight()
            throws IOException
    {
        final String screen = read("AirNewGroupActivity.java");
        final int listen = screen.indexOf("findViewById(R.id.air_screen_scroll).addOnLayoutChangeListener(");
        assertTrue("the column's listener", listen > 0);
        final String listener = screen.substring(listen, screen.indexOf("});", listen));
        assertTrue(listener, listener.contains("if (bottom - top != oldBottom - oldTop)"));
        assertTrue(listener, listener.contains("v.post(this::keepFirstRowWhole);"));
        final String keep = body(screen, "private void keepFirstRowWhole()");
        assertTrue(keep, keep.contains("final int lift = firstRowLift(row.bottom, field.top, shownTop, shownBottom);"));
        assertTrue(keep, keep.contains("scroll.scrollBy(0, lift);"));

        final String row = read("AirInviteRow.java");
        final int changed = row.indexOf("changed.run();");
        assertTrue("the tap of a row", changed > 0);
        assertTrue("a row tapped asks to be in sight", row.indexOf(
                "v.requestRectangleOnScreen(new Rect(0, 0, v.getWidth(), v.getHeight()), true);") > changed);
    }

    // ---- helpers ----

    private static int lift(final int rowBottom, final int fieldTop, final int shownTop, final int shownBottom)
    {
        return AirNewGroupActivity.firstRowLift(rowBottom, fieldTop, shownTop, shownBottom);
    }

    private static String read(final String name) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(JAVA + name)), StandardCharsets.UTF_8);
    }

    /** The text of a method from its signature to the brace that closes it, at four spaces. */
    private static String body(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }
}
