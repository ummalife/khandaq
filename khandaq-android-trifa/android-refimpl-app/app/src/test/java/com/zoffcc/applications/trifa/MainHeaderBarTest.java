package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2): the header over Settings and My profile is the kit's top bar, as every page's
 * (AirScreenActivity): 64 high, its buttons a target of 48 in its middle, the title in the kit's one size (22).
 */
public class MainHeaderBarTest
{
    @Test
    public void the_header_is_the_kits_bar()
    {
        final String layout = ChatPinsTest.read("src/main/res/layout/activity_main.xml");
        final int at = layout.indexOf("android:id=\"@+id/toolbar\"");
        final String bar = layout.substring(at, layout.indexOf("/>", at));
        assertTrue(bar.contains("android:minHeight=\"@dimen/kq_size_bar_android\""));
        assertTrue(bar.contains("android:layout_height=\"wrap_content\""));
        assertTrue(bar.contains("app:buttonGravity=\"center_vertical\""));
        assertTrue(bar.contains("app:maxButtonHeight=\"@dimen/kq_size_target_android\""));
        assertFalse(bar.contains("?attr/actionBarSize"));
        assertTrue(ChatPinsTest.read("src/main/res/layout/main_toolbar_branding.xml")
                               .contains("android:textAppearance=\"@style/TextAppearance.KQ.Air.BarTitle\""));
        assertTrue(BubbleTokens.read("src/main/res/values/kq_dimens.xml")
                               .contains("<dimen name=\"kq_size_bar_android\">64dp</dimen>"));
    }
}
