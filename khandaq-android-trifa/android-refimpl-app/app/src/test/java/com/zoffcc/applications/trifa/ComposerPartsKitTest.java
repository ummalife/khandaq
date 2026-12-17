package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C04): the parts of a composer with no mockup of their own take the kit's roles: the members "@"
 * offers are the kit's member rows (a tile of 44, the row's 10 by 14, the name at 500, the handle in ink-2, the row's
 * press, hairlines between them); the buttons of a circle's recording are the kit's icon buttons (the veil a press
 * draws, the button's ink that dims while it waits).
 */
public class ComposerPartsKitTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_members_at_offers_are_the_kits_rows()
    {
        final String row = ChatPinsTest.read("src/main/res/layout/group_mention_picker_row.xml");
        assertTrue(row.contains("android:background=\"@drawable/air_bg_row\""));
        assertTrue(row.contains("android:layout_width=\"@dimen/kq_size_tile_row\""));
        assertTrue(row.contains("android:paddingStart=\"@dimen/kq_spacing_row_inline\""));
        assertTrue(row.contains("android:paddingTop=\"@dimen/kq_spacing_row_block\""));
        assertTrue(row.contains("android:textAppearance=\"@style/TextAppearance.KQ.Air.BodyMedium\""));
        assertTrue(row.contains("android:textColor=\"?attr/kqInk2\""));
        assertTrue(ChatPinsTest.read("src/main/res/values/air_dimens.xml")
                               .contains("<dimen name=\"group_mention_row_height\">64dp</dimen>"));
        assertTrue(ChatPinsTest.read(JAVA + "GroupMentionInputController.java")
                               .contains("mentionList.addItemDecoration(new AirRowHairline(activity));"));
    }

    @Test
    public void a_circles_buttons_are_the_kits_icon_buttons()
    {
        final String button = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "CircleOverlay.java"),
                                                                  "private ImageButton button("));
        assertTrue(button.contains("finalImageButtonb=newImageButton(context,null,0,R.style.Widget_KQ_Air_IconButton);"));
    }
}
