package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C06): the rows of people in a group take the kit's sizes from the tokens: a member's name in
 * the dossier at 500 (person-name, the kit's .km-name), a contact offered for a new group on the tile of a row, 44
 * (tile-row, the kit's contact to invite). Views of the app need its resources, which unit tests lack, so the
 * sources are read.
 */
public class RowTokensTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_members_name_is_at_500_and_a_contacts_tile_is_the_tile_of_a_row()
    {
        final String member = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirMemberRows.java"));
        assertTrue(member.contains("privatefinalTextViewname=AirScreenKit.text(context,"
                                   + "R.style.TextAppearance_KQ_Air_BodyMedium,R.color.kq_ink);"));
        final String contact = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirInviteRow.java"));
        assertTrue(contact.contains("tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);"
                                    + "finalinttileSize=res.getDimensionPixelSize(R.dimen.kq_size_tile_row);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirNewGroupActivity.java"))
                               .contains("newAirInviteRow(this,shown.get(i),chosen,this::updateButton);"));
        assertEquals(44f, BubbleTokens.dimension("kq_size_tile_row"), 0f);
    }
}
