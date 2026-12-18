package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (tester #232, Khandaq Testers, 18.12.2026; the kit's profile, .id-center and .id-edit): on My profile the
 * name (20 at 600) with its pencil right after it, the state of your node in its colour under it, and the status line
 * with its pencil under that stand as one tight centred group. They stood 48 high each, 8 apart, and the placeholder of
 * the status kept its field the whole width, the pencil at the screen's edge.
 */
public class YouIdentityGroupTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_name_the_state_and_the_status_stand_close()
    {
        final String screen = ChatPinsTest.read(JAVA + "AirYouScreen.java");
        final String bare = ChatPinsTest.bare(screen);
        assertTrue(bare.contains("TextViewCompat.setTextAppearance(nameField,R.style.TextAppearance_KQ_Air_YouName);"));
        assertTrue(bare.contains("tighten(who,nameError,presencePlace,statusRow);"));
        assertTrue(bare.contains("cardParams.topMargin=res.getDimensionPixelSize(R.dimen.kq_space_12);"));
        final String field = ChatPinsTest.bare(ChatPinsTest.body(screen, "private EditText field("));
        assertTrue(field.contains("input.setMinHeight(0);"));
        assertTrue(field.contains("finalCharSequencewant=s.length()==0?placeholderWords:null;"));
        final String glyph = ChatPinsTest.bare(ChatPinsTest.body(screen, "private ImageView editGlyph("));
        assertTrue(glyph.contains("finalinttarget=res.getDimensionPixelSize(R.dimen.air_you_edit_target);"));
        final String dimens = ChatPinsTest.read("src/main/res/values/air_dimens.xml");
        assertTrue(dimens.contains("<dimen name=\"air_you_name_text\">20sp</dimen>"));
        assertTrue(dimens.contains("<dimen name=\"air_you_edit_target\">32dp</dimen>"));
        final String type = ChatPinsTest.read("src/main/res/values/air_type.xml");
        assertTrue(type.contains("<style name=\"TextAppearance.KQ.Air.YouName\" parent=\"TextAppearance.KQ.Display\">"));
        // Its weight is the display's, 600.
        assertTrue(ChatPinsTest.read("src/main/res/values/kq_type.xml").contains("@font/ibm_plex_sans_semibold"));
        assertEquals(-1, field.indexOf("R.dimen.kq_size_target_android"));
    }
}
