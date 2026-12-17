package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C06): the group's dossier as the kit's members (.km-find, .km-person) and, where the kit has no
 * mockup, in the style of its cards: the search is the shared field with the same filter, a member's tile is the tile
 * of a row (44) with 14 at the sides, and Your role, What is this group? and the key stand on padded cards under their
 * headings, the key's card going when nothing on it shows.
 */
public class GroupDossierKitTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String dossier() throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(JAVA + "AirGroupDossierActivity.java")), StandardCharsets.UTF_8)
                .replaceAll("\\s+", "");
    }

    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int next = source.indexOf("/**", start + signature.length());
        return source.substring(start, next < 0 ? source.length() : next);
    }

    @Test
    public void the_search_is_the_shared_field_with_the_same_filter() throws IOException
    {
        final String s = dossier();
        final String field = method(s, "privateViewsearchField()");
        assertTrue(field.contains("AirQueryField.inflate(this,R.string.air_group_search_members);"));
        assertTrue(field.contains("field.root.setVisibility(View.GONE);"));
        assertTrue(field.contains("query=s.toString().trim();showMembers();"));
        assertFalse("no field of its own", s.contains("newEditText("));
    }

    @Test
    public void a_member_row_has_the_tile_of_a_row() throws IOException
    {
        final String row = method(dossier(), "privateViewmemberRow(");
        assertTrue(row.contains("getDimensionPixelSize(R.dimen.kq_size_tile_row);"));
        assertTrue(row.contains("finalintside=res.getDimensionPixelSize(R.dimen.kq_space_14);"));
        assertFalse(row.contains("kq_size_tile_phone"));
    }

    @Test
    public void a_member_row_says_the_presence_under_the_name_and_the_role_at_its_end() throws IOException
    {
        // The kit's km-person: the second line the presence only, the role (km-role) at the end; W4: then the kit's
        // chevron (.km-person .i-chevron-right) on a member who opens something.
        final String row = method(dossier(), "privateViewmemberRow(");
        assertTrue(row.contains("finalStringpresence=AirGroupPanel.presenceLine(this,member,now);"));
        assertTrue(row.contains("statusView.setText(presence);"));
        assertTrue(row.contains("AirGroupModel.isKnownRole(member.role)?AirGroupPanel.roleName(this,member.role)"
                                + ":\"\";"));
        assertTrue(row.contains("AirScreenKit.text(this,R.style.TextAppearance_KQ_Air_CaptionMedium,"
                                + "R.color.kq_ink_2);"));
        assertTrue(row.indexOf("row.addView(texts,textsParams);") < row.indexOf("row.addView(roleView,roleParams);"));
        assertTrue(row.indexOf("row.addView(roleView,roleParams);") < row.indexOf("row.addView(chevron,chevronParams);"));
        assertTrue(row.contains("if(opens){//KHANDAQ(redesignv2,W4):thekit'schevronattheendofamemberwhoopens"
                                + "something.finalImageViewchevron=newImageView(this);"
                                + "chevron.setImageResource(R.drawable.kq_ic_chevron_down);"));
        // TalkBack still hears the role and the presence, in the words the line said them before.
        assertTrue(row.contains("finalStringstatus=AirGroupPanel.statusLine(this,member,now);"));
        assertTrue(row.contains("+\",\"+status);"));
        final String panel = new String(Files.readAllBytes(Paths.get(JAVA + "AirGroupPanel.java")),
                                        StandardCharsets.UTF_8);
        assertTrue(panel.contains("final String presence = presenceLine(context, member, nowMs);"));
    }

    @Test
    public void the_group_tile_is_single_and_nothing_makes_room_above_it() throws IOException
    {
        final String s = dossier();
        assertFalse(s.contains("air_back_tile_offset"));
        assertFalse(s.contains("head.setClipChildren(false);"));
        assertFalse(new java.io.File("src/main/res/values/air_dimens.xml").exists()
                    && new String(Files.readAllBytes(Paths.get("src/main/res/values/air_dimens.xml")),
                                  StandardCharsets.UTF_8).contains("air_back_tile_offset"));
    }

    @Test
    public void the_sections_without_a_mockup_stand_on_cards() throws IOException
    {
        final String s = dossier();
        assertTrue(s.contains("getString(R.string.air_community_hint_title),null,card(communityWords));"));
        assertTrue(s.contains("getString(R.string.air_group_your_role),null,card(roleText));"));
        assertTrue(s.contains("card(keyLines,privacyNote,AirScreenKit.buttonRow(this,copy,invite),qrLine);"));
        assertTrue(method(s, "privateLinearLayoutcard(").contains("AirScreenKit.card(this,true);"));
        assertTrue(s.contains("showKeyCard();if(s.left)"));
    }
}
