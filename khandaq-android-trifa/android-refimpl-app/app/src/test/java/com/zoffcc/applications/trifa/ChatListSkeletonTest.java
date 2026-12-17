package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C02): until the database has answered, the list shows the kit's still rows (its loading state,
 * .skeleton): five rows of a tile of 48 at the corner of 16 and two bars of 12 at the corner of 6, the first 57 % of
 * the room, on the line colour; nothing moves, TalkBack is not told of them, and they go once the list is read.
 */
public class ChatListSkeletonTest
{
    private static final String RES = "src/main/res/";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void five_still_rows_of_the_kits_shapes()
    {
        final String skeleton = ChatPinsTest.read(RES + "layout/air_list_skeleton.xml");
        assertEquals(5, skeleton.split("<include layout=\"@layout/air_skeleton_row\" />", -1).length - 1);
        assertTrue(skeleton.contains("android:importantForAccessibility=\"noHideDescendants\""));
        assertTrue(skeleton.contains("android:visibility=\"gone\""));
        final String row = ChatPinsTest.read(RES + "layout/air_skeleton_row.xml");
        assertTrue(row.contains("android:layout_width=\"@dimen/kq_size_tile_phone\""));
        assertTrue(row.contains("android:layout_weight=\"57\""));
        assertTrue(row.contains("android:weightSum=\"100\""));
        assertTrue(row.contains("android:layout_marginStart=\"@dimen/kq_space_14\""));
        assertTrue(ChatPinsTest.read(RES + "drawable/air_bg_skeleton_tile.xml").contains("<corners android:radius=\"@dimen/kq_space_16\" />"));
        assertTrue(ChatPinsTest.read(RES + "drawable/air_bg_skeleton_bar.xml").contains("<corners android:radius=\"@dimen/kq_space_6\" />"));
        assertTrue(ChatPinsTest.read(RES + "drawable/air_bg_skeleton_bar.xml").contains("?attr/kqLine"));
        // Over the list, which stays where it is.
        final String list = ChatPinsTest.read(RES + "layout/fragment_air.xml");
        assertTrue(list.indexOf("@layout/air_list_skeleton") < list.indexOf("android:id=\"@+id/air_list\""));
    }

    @Test
    public void they_stand_until_the_database_answers()
    {
        final String air = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirFragment.java"));
        assertTrue(air.contains("skeleton.setVisibility(data.loaded?View.GONE:View.VISIBLE);"));
        assertTrue(air.contains("if(skeleton!=null){skeleton.setVisibility(current.loaded?View.GONE:View.VISIBLE);}"
                                + "if(!current.loaded)"));
    }
}
