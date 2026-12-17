package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Element;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C04, the kit's attachments; W1): the attach sheet on the surface with the phone's sheet
 * radius, "Attachments" with a close at the end of its title, the options on a round plate of the tint with the kit's
 * glyph in the action colour, and no question for the photos as it opens. The options, their order and what each does
 * stay (AttachMenuVectorsTest, AttachSheetInReachTest).
 */
public class AttachSheetLookTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void the_sheet_is_the_kits_attachments_with_a_close()
    {
        final Element sheet = PresenceInTitleTest.xml(RES + "layout/bottomsheet_attach.xml").getDocumentElement();
        final Element title = PresenceInTitleTest.byId(sheet, "attach_sheet_title");
        assertEquals("@string/air_dossier_files", title.getAttribute("android:text"));
        assertEquals("@style/TextAppearance.KQ.Heading", title.getAttribute("android:textAppearance"));
        assertEquals("true", title.getAttribute("android:accessibilityHeading"));
        final Element close = PresenceInTitleTest.byId(sheet, "attach_sheet_close");
        assertEquals("@drawable/kq_ic_x", close.getAttribute("android:src"));
        assertEquals("@string/cancel", close.getAttribute("android:contentDescription"));
        assertEquals("@dimen/kq_size_target_android", close.getAttribute("android:layout_width"));
        assertEquals(close.getParentNode(), title.getParentNode());

        final String ground = ChatPinsTest.read(RES + "drawable/bg_attach_sheet.xml");
        assertTrue(ground.contains("android:topLeftRadius=\"@dimen/kq_radius_sheet_phone\""));
        assertTrue(ground.contains("android:topRightRadius=\"@dimen/kq_radius_sheet_phone\""));
        assertEquals(24f, BubbleTokens.dimension("kq_radius_sheet_phone"), 0f);

        for (final String option : new String[]{"gallery", "camera", "video", "file", "location"})
        {
            final Element plate = PresenceInTitleTest.byId(sheet, "attach_chip_" + option + "_icon");
            assertEquals(option, "@dimen/kq_size_target_android", plate.getAttribute("android:layout_width"));
            assertEquals(option, "@drawable/bg_attach_chip_circle", plate.getAttribute("android:background"));
            assertEquals(option, "center", plate.getAttribute("android:scaleType"));
        }
        final String style = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AttachSheet.java"),
                                                                 "static void styleOptions("));
        ChatPinsTest.assertInOrder(style, "R.drawable.kq_ic_images", "R.drawable.kq_ic_camera", "R.drawable.kq_ic_video",
                                   "R.drawable.kq_ic_file_text", "R.drawable.kq_ic_map_pin");
        assertTrue(style.contains("ColorStateList.valueOf(AirUi.color(context,R.color.kq_accent));"));
        assertTrue(style.contains("close.setOnClickListener(v->sheet.dismiss());"));
    }

    @Test
    public void nothing_asks_for_the_photos_as_the_sheet_opens()
    {
        for (final String screen : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            final String attach = ChatPinsTest.body(ChatPinsTest.read(JAVA + screen), "public void send_attatchment(");
            assertTrue(screen, attach.contains("AttachSheet.styleOptions(this, content, sheet);"));
            assertFalse(screen, attach.contains("requestPermissions("));
            assertFalse(screen, attach.contains("READ_MEDIA_IMAGES"));
        }
    }
}
