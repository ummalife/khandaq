package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C06, the kit's groupSettings): the group settings have no section headings, and Who can join
 * and Who can write are option rows, the question with its value and (W4) the kit's select's chevron down, which offer
 * their choices as the option rows of Settings do; History for new members is the kit's switch (W4); the same changes
 * follow a choice.
 */
public class GroupSettingsOptionRowsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    private static String screen() throws IOException
    {
        return bare(new String(Files.readAllBytes(Paths.get(JAVA + "GroupInfoActivity.java")),
                               StandardCharsets.UTF_8));
    }

    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int next = source.indexOf("private", start + signature.length());
        return source.substring(start, next < 0 ? source.length() : next);
    }

    @Test
    public void no_section_has_a_heading() throws IOException
    {
        final String s = screen();
        final Matcher sections = Pattern.compile("AirScreenKit\\.addSection\\(column,").matcher(s);
        int all = 0;
        while (sections.find())
        {
            all++;
        }
        final Matcher bareOnes = Pattern.compile("AirScreenKit\\.addSection\\(column,null,").matcher(s);
        int without = 0;
        while (bareOnes.find())
        {
            without++;
        }
        assertTrue(all > 5);
        assertEquals("sections without a heading", all, without);
        assertFalse("no list of choices on the screen", s.contains("choiceRow("));
    }

    @Test
    public void who_can_join_and_who_can_write_are_selects_history_a_switch_and_they_change_as_before() throws IOException
    {
        final String s = screen();
        final String join = method(s, "privatevoidbuildJoin(");
        assertTrue(join.contains("finalAirSettingRowrow=newAirSettingRow(this,question,true).dropdown();"));
        assertTrue(join.contains("chooseOne(R.string.air_gs_join,choices,"));
        assertTrue(join.contains("which->setPrivacy(which==0?PRIVACY_PRIVATE:PRIVACY_PUBLIC)"));
        assertTrue("a member sees the question and its value",
                   method(s, "privateAirSettingRowprivacyRow(").contains("row.setValue(value);staticRow(row,question,value);"));

        final String write = method(s, "privatevoidbuildWrite(");
        assertTrue(write.contains("finalAirSettingRowrow=newAirSettingRow(this,question,true).dropdown();"));
        assertTrue(write.contains("chooseOne(R.string.air_gs_write,choices,"));
        assertTrue(write.contains("which->setVoice(VOICE_STATES[which])"));
        assertTrue(method(s, "privateAirSettingRowvoiceRow(").contains("row.setValue(value);staticRow(row,question,value);"));

        final String history = method(s, "privatevoidbuildHistory(");
        assertTrue(history.contains("historySwitch=row.withSwitch(visible,(button,checked)->setHistory(checked));"));
        // A change that did not go puts the switch back, as the topic lock's.
        final String set = method(s, "privatevoidsetHistory(");
        assertTrue(set.contains("if(historyQuiet){return;}"));
        assertTrue(set.contains("code->{//Theswitchgoesbacktowhatthegroupkeeps.setHistoryQuietly(!visible);"
                                + "sayFailure(historyFailure,code);}"));
        final String row = bare(new String(Files.readAllBytes(Paths.get(JAVA + "AirSettingRow.java")),
                                           StandardCharsets.UTF_8));
        assertTrue(row.contains("chevron.setRotation(dropdown?0f:(getLayoutDirection()==LAYOUT_DIRECTION_RTL?90f:-90f));"));

        final String choose = method(s, "privatevoidchooseOne(");
        assertTrue(choose.contains("if(busy||destroyed){return;}"));
        assertTrue(choose.contains("AirOptionChoice.show(this,title,choices,current,chosen);"));
        final String offer = bare(new String(Files.readAllBytes(Paths.get(JAVA + "AirOptionChoice.java")),
                                             StandardCharsets.UTF_8));
        assertTrue(offer.contains("newScreenshotGuard.DialogBuilder(context)"));
        assertTrue(offer.contains(".setSingleChoiceItems(choices,current,"));
        assertTrue(offer.contains("if(which!=current){chosen.accept(which);}"));
        assertTrue(offer.contains("AirUi.showDialog(context,dialog,false);"));
    }
}
