package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C06, New group; no mockup of its own): as Group settings, Who can join is the kit's option
 * row with its value and the arrow, under it what the value means, and no heading over it; the words over the name
 * are the field's label; the search over the contacts is the shared field. Invite keeps its heading, a section with
 * no mockup in the style of the cards. What is chosen and created stays as it was.
 */
public class NewGroupKitTest
{
    private static String screen() throws IOException
    {
        return new String(Files.readAllBytes(Paths.get("src/main/java/com/zoffcc/applications/trifa/AirNewGroupActivity.java")),
                          StandardCharsets.UTF_8).replaceAll("\\s+", "");
    }

    @Test
    public void who_can_join_is_an_option_row_and_the_name_has_a_label() throws IOException
    {
        final String s = screen();
        assertTrue(s.contains("privacyRow=newAirSettingRow(this,getString(R.string.air_new_group_privacy),true);"));
        assertTrue(s.contains("AirOptionChoice.show(this,R.string.air_new_group_privacy,choices,inviteOnly?0:1,"));
        assertTrue(s.contains("inviteOnly=which==0;updateChoice();"));
        assertTrue(s.contains("AirScreenKit.addSection(column,null,null,AirScreenKit.plateOf(this,privacyRow),privacyNote);"));
        assertTrue(s.contains("AirScreenKit.fieldLabel(this,getString(R.string.air_new_group_name),nameField);"));
        assertFalse(s.contains("choiceRow("));
        assertFalse(s.contains("AirScreenKit.heading("));
    }

    @Test
    public void the_search_is_the_shared_field() throws IOException
    {
        final String s = screen();
        assertTrue(s.contains("AirQueryField.inflate(this,R.string.air_invite_search);"));
        assertTrue(s.contains("searchRoot.setVisibility(candidates.size()<SEARCH_FROM?View.GONE:View.VISIBLE);"));
        assertTrue(s.contains("searchRoot.getVisibility()==View.VISIBLE?String.valueOf(searchField.getText()):\"\";"));
    }
}
