package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C04; W1): the emoji panel as the kit's: the categories at the bottom (the app's emoji_view.xml
 * in the library's place), 8 emoji across on a phone (the column of each width bucket), on the ground of the log with
 * the open category in the action colour. The emoji, their categories and the filters of the rules stay.
 */
public class EmojiPanelKitTest
{
    private static final String RES = "src/main/res/";

    @Test
    public void the_categories_stand_at_the_bottom()
    {
        final Element merge = PresenceInTitleTest.xml(RES + "layout/emoji_view.xml").getDocumentElement();
        final List<String> ids = new ArrayList<>();
        final NodeList children = merge.getChildNodes();
        for (int i = 0; i < children.getLength(); i++)
        {
            final Node child = children.item(i);
            if (child instanceof Element)
            {
                ids.add(((Element) child).getAttribute("android:id"));
            }
        }
        assertEquals(java.util.Arrays.asList("@+id/emojiViewPager", "@+id/emojiViewDivider", "@+id/emojiViewTab"), ids);
        assertEquals("1", PresenceInTitleTest.byId(merge, "emojiViewPager").getAttribute("android:layout_weight"));
        assertEquals("@dimen/kq_size_target_android",
                     PresenceInTitleTest.byId(merge, "emojiViewTab").getAttribute("android:layout_height"));
    }

    @Test
    public void a_phone_shows_eight_across_in_every_bucket()
    {
        // vanniktech's EmojiGridView: AUTO_FIT columns, its padding and spacing 6: (width - 6) / (column + 6).
        final String[][] buckets = {{"values", "360", "380"}, {"values-w380dp", "380", "400"},
                                    {"values-w400dp", "400", "420"}, {"values-w420dp", "420", "440"},
                                    {"values-w440dp", "440", "460"}, {"values-w460dp", "460", "480"}};
        for (final String[] bucket : buckets)
        {
            final String xml = ChatPinsTest.read(RES + bucket[0] + "/air_emoji_grid.xml");
            final int at = xml.indexOf("\"emoji_grid_view_column_width\">") + "\"emoji_grid_view_column_width\">".length();
            final double column = Double.parseDouble(xml.substring(at, xml.indexOf("dp<", at)));
            for (int width = Integer.parseInt(bucket[1]); width < Integer.parseInt(bucket[2]); width++)
            {
                assertEquals(bucket[0] + " at " + width, 8, (int) Math.floor((width - 6) / (column + 6)));
            }
        }
    }

    @Test
    public void the_panel_takes_the_kits_colours()
    {
        final String colours = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(
                "src/main/java/com/zoffcc/applications/trifa/AirUi.java"), "static com.vanniktech.emoji.EmojiPopup.Builder"
                                                                          + " emojiPanelColors("));
        assertTrue(colours.contains("setBackgroundColor(color(context,R.color.kq_bg))"));
        assertTrue(colours.contains("setIconColor(color(context,R.color.kq_ink_2))"));
        assertTrue(colours.contains("setSelectedIconColor(color(context,R.color.kq_accent))"));
    }
}
