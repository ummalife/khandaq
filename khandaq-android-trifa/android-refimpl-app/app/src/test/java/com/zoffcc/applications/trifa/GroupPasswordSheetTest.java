package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C06, Join with password; no mockup of its own): the group's password is asked from below as
 * the app's forms ask (AirSheet with the base field), and a refusal is said so too; what is typed, when Join may go
 * and what follows stay as they were, and the next refusal waiting follows whatever closes the sheet.
 */
public class GroupPasswordSheetTest
{
    private static String prompt() throws IOException
    {
        return new String(Files.readAllBytes(
                Paths.get("src/main/java/com/zoffcc/applications/trifa/AirGroupPasswordPrompt.java")),
                          StandardCharsets.UTF_8).replaceAll("\\s+", "");
    }

    @Test
    public void the_password_is_asked_on_a_sheet_with_the_base_field() throws IOException
    {
        final String s = prompt();
        final int start = s.indexOf("staticAirSheetask(");
        assertTrue(start > 0);
        final String ask = s.substring(start, s.indexOf("staticvoidenterPassword(", start));
        // Registry C08 (19.12.2026): the kit's card, the tile of a secret over the title.
        assertTrue(ask.contains("AirSheet.card(activity,AirScreenKit.heroDisc(activity,R.drawable.kq_ic_lock_keyhole),"
                                + "activity.getString(title),message);"));
        assertTrue(ask.contains("newAirStepKit.LineField(sheet.context,placeholder,true);"));
        assertTrue(ask.contains("sheet.add(line,R.dimen.kq_space_16);"));
        assertTrue(ask.contains("finalStringtyped=line.text();sheet.dismissThen(()->onJoin.accept(typed));"));
        assertTrue(ask.contains("join.setEnabled(canJoin(\"\",enter));"));
        assertTrue(ask.contains("join.setEnabled(canJoin(s,enter));"));
        assertTrue(ask.contains("sheet.fillVerb(activity.getString(R.string.air_invite_join),R.drawable.kq_ic_check,"
                                + "false,v->{"));
        assertTrue(ask.contains("sheet.cancelLink();sheet.withKeyboard().show();AirStepKit.showKeyboard(line.edit);"));
        assertTrue(ask.contains("newInputFilter[]{newLimitFilter()}"));
        assertFalse("no system dialog", s.contains("AlertDialog"));
    }

    @Test
    public void a_refusal_is_said_from_below_and_the_next_one_follows_any_close() throws IOException
    {
        final String s = prompt();
        assertTrue(s.contains("AirSheet.create(activity,title,activity.getString(reasonText(reason)));"));
        assertTrue(s.contains("enterPassword(activity,chatId);next.run();"));
        assertTrue(s.contains("sheet.cancel(next);"));
        assertTrue(s.contains("sheet.dialog.setOnDismissListener(d->next.run());"));
    }
}
