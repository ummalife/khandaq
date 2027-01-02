package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C06, Hidden members; no mockup of its own): the members hidden in groups stand as the members'
 * rows of a group's dossier, on one card: the tile of a row (44) at the start, the name, the group, the key and Show
 * their messages beside it; Show does what it did.
 */
public class HiddenMembersRowsTest
{
    @Test
    public void a_hidden_member_is_a_member_row_on_one_card() throws IOException
    {
        final String s = new String(Files.readAllBytes(
                Paths.get("src/main/java/com/zoffcc/applications/trifa/AirHiddenMembersActivity.java")),
                                    StandardCharsets.UTF_8).replaceAll("\\s+", "");
        assertTrue(s.contains("AirScreenKit.addSection(column,null,null,AirScreenKit.cardOf(this,rows));"));
        assertTrue(s.contains("res.getDimensionPixelSize(R.dimen.kq_size_tile_row);"));
        assertTrue(s.contains("AirModel.Tone.index(shown.entry.memberKey)"));
        assertTrue(s.contains("AirScreenKit.keyText(this,shown.entry.memberKey)"));
        assertTrue(s.contains("GroupHiddenMembers.setHiddenByThePerson(shown.entry.groupId,shown.entry.memberKey,"
                               + "false)"));
        assertFalse(s.contains("privateLinearLayoutcard("));
    }
}
