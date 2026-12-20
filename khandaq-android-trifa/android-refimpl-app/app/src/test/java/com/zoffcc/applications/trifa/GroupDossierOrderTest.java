package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #184, 21.12.2026): on the group's dossier Attachments and the group settings stand above the members,
 * as in Telegram and WhatsApp: one plate right under your role holds Attachments, Group settings and Members, in that
 * order, before the key; the history keeps its service messages and clearing it, and each row stands once.
 */
public class GroupDossierOrderTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String build()
    {
        return ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java"),
                                                   "private void build(final State s)"));
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            n++;
        }
        return n;
    }

    @Test
    public void attachments_settings_and_members_share_one_plate_in_that_order()
    {
        final String b = build();
        final String plate = "AirScreenKit.addSection(column,null,null,AirScreenKit.plateOf(this,files,settings,members));";
        assertEquals(1, count(b, plate));
        final int files = b.indexOf("finalAirSettingRowfiles=newAirSettingRow(this,getString(R.string.air_dossier_files),"
                                    + "true).icon(R.drawable.kq_ic_files);");
        final int settings = b.indexOf("finalAirSettingRowsettings=newAirSettingRow(this,"
                                       + "getString(R.string.air_group_settings),true).icon(R.drawable.kq_ic_settings)"
                                       + ".detail(getString(AirGroupSettingsModel.topicWords(groupId).settingsDetail));");
        final int members = b.indexOf("finalAirSettingRowmembers=newAirSettingRow(this,"
                                      + "getString(R.string.air_group_members),true).icon(R.drawable.kq_ic_users);");
        assertTrue(files > 0 && settings > files && members > settings && b.indexOf(plate) > members);
        assertTrue(b.contains("files.setOnClickListener(v->finishWith(ACTION_FILES));"));
        assertTrue(b.contains("settings.setOnClickListener(v->openSettings());"));
        assertTrue(b.contains("files.setId(R.id.air_group_files_row);"));
        assertTrue(b.contains("settings.setId(R.id.air_group_settings_row);"));
    }

    @Test
    public void the_plate_stands_under_your_role_and_before_the_key()
    {
        final String b = build();
        final int role = b.indexOf("roleSection=AirScreenKit.addSection(column,getString(R.string.air_group_your_role),"
                                   + "null,card(roleText));");
        final int plate = b.indexOf("AirScreenKit.plateOf(this,files,settings,members)");
        final int key = b.indexOf("finalStringkey=s.group.groupId.toUpperCase(Locale.ROOT);");
        final int notifications = b.indexOf("notificationsSection=AirScreenKit.addSection(");
        final int history = b.indexOf("historyPlate=AirScreenKit.plate(this);");
        final int leave = b.indexOf("leaveSection=AirScreenKit.addSection(");
        assertTrue(role > 0 && plate > role && key > plate && notifications > key && history > notifications
                   && leave > history);
    }

    @Test
    public void each_row_stands_once_and_the_history_keeps_the_rest()
    {
        final String s = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java"));
        assertEquals(1, count(s, "getString(R.string.air_dossier_files)"));
        assertEquals(1, count(s, "newAirSettingRow(this,getString(R.string.air_group_settings),true)"));
        assertEquals(1, count(s, "newAirSettingRow(this,getString(R.string.air_group_members),true)"));
        final String history = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA
                                                                                      + "AirGroupDossierActivity.java"),
                                                                    "private void fillHistory(final int systemCount)"));
        assertFalse(history.contains("air_dossier_files"));
        assertFalse(history.contains("ACTION_FILES"));
        final int system = history.indexOf("R.string.air_group_remove_system_format");
        final int clear = history.indexOf("R.string.air_group_clear_history");
        assertTrue(system > 0 && clear > system);
    }
}
