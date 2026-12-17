package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C02): the create sheet behind Compose is the kit's sheet (AirSheet): its title and a card of
 * rows, New contact, New group and (main, 17.12.2026, as iOS) Join a group with the scan glyph, with the chevron; each
 * closes the sheet, then opens its screen.
 */
public class CreateSheetKitTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_sheet_is_the_kits_with_three_rows()
    {
        final String create = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirFragment.java"),
                                                                  "private void showCreateSheet()"));
        assertTrue(create.contains("newAirSettingRow(sheet.context,getString(R.string.air_new_contact),true)"
                                   + ".icon(R.drawable.kq_ic_user_plus);"));
        assertTrue(create.contains("newAirSettingRow(sheet.context,getString(R.string.air_new_group_title),true)"
                                   + ".icon(R.drawable.kq_ic_users);"));
        assertTrue(create.contains("contact.setOnClickListener(v->sheet.dismissThen(()->activity.open_add_friend(null)));"));
        assertTrue(create.contains("group.setOnClickListener(v->sheet.dismissThen(()->activity.open_create_public_group()));"));
        assertTrue(create.contains("newAirSettingRow(sheet.context,getString(R.string.air_join_title),true)"
                                   + ".icon(R.drawable.kq_ic_scan);"));
        assertTrue(create.contains("join.setOnClickListener(v->sheet.dismissThen(()->AirJoinGroupActivity.open(activity,"
                                   + "null)));"));
        assertTrue(create.contains("sheet.add(AirScreenKit.plateOf(sheet.context,contact,group,join),"
                                   + "R.dimen.kq_space_12);"));
        assertFalse(new File("src/main/res/layout/air_create_sheet.xml").exists());
    }
}
