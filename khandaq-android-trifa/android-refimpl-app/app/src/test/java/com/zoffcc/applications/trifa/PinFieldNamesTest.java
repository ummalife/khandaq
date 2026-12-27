package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-56, 27.12.2026): a field of the PIN's pages is named by the title of its step, its label
 * for TalkBack (labelFor), and keeps no description. Described as the title, as it was, it could be read as the
 * title in place of what is typed in it: the 28 characters of a recovery key could not be heard back before they
 * go, nor its hint while it is empty. The fields: the lock's password, the recovery key and the profile's password
 * of Forgot PIN, and the password of a page that sets or changes the lock. The row of the dots is no field: it keeps
 * its description, the title, and its state, "2 of 4 entered". Unit tests run without the app's resources, so
 * PinActivity is read in its source, as in PinStepSpeechTest.
 */
public class PinFieldNamesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String LABEL =
            "titleView.setLabelFor(passwordField!=null?passwordField.edit.getId():View.NO_ID);";
    private static final String DOTS_NAMED = "cellsRow.setContentDescription(titleView.getText());";
    private static final String SHOW_TITLE = "privatevoidshowTitle(@StringResfinalinttitle)";

    private static String pin()
    {
        return ChatPinsTest.bare(BubbleTokens.read(JAVA + "PinActivity.java"));
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }

    @Test
    public void no_field_of_the_pin_is_described()
    {
        final String pin = pin();
        assertFalse("a field is named by its label, not described as the title",
                    pin.contains("edit.setContentDescription("));
        assertFalse(pin.contains("passwordField.setContentDescription("));
    }

    @Test
    public void the_title_of_each_step_labels_its_field_and_nothing_once_the_dots_take_its_place()
    {
        final String pin = pin();
        assertEquals("the title says whose label it is at each step", 1,
                     count(ChatPinsTest.body(pin, SHOW_TITLE), LABEL));
        assertEquals("nothing else labels a field", 1, count(pin, "setLabelFor("));
    }

    @Test
    public void the_row_of_the_dots_keeps_its_description_and_its_state()
    {
        final String pin = pin();
        assertTrue(ChatPinsTest.body(pin, SHOW_TITLE).contains("if(cellsRow!=null){" + DOTS_NAMED + "}"));
        assertTrue(ChatPinsTest.body(pin, "privatevoidupdateCells()").contains(
                DOTS_NAMED + "ViewCompat.setStateDescription(cellsRow,getString(R.string.air_pin_entered_format,"
                + "count,length));"));
    }

    @Test
    public void a_field_has_an_id_to_be_labelled_by_and_the_recovery_key_keeps_its_hint()
    {
        final String kit = ChatPinsTest.bare(BubbleTokens.read(JAVA + "AirStepKit.java"));
        assertTrue(ChatPinsTest.body(kit, "LineField(finalContextcontext,finalCharSequencehint,"
                                          + "finalbooleansecret)")
                           .contains("edit=newEditText(context);edit.setId(View.generateViewId());"));
        assertTrue(ChatPinsTest.body(pin(), "privateAirStepKit.LineFieldbuildPasswordField(finalbooleanrecovery)")
                           .contains("edit.setHint(R.string.air_lock_recovery_hint);"));
    }

    @Test
    public void every_field_made_comes_before_the_title_of_its_step()
    {
        // The label is given with the title (showTitle): each place that makes a field goes on to a step after it.
        final String pin = pin();
        final String create = ChatPinsTest.body(pin,
                                                "protectedvoidonCreate(@NullablefinalBundlesavedInstanceState)");
        assertTrue(create.indexOf("passwordField=buildPasswordField();")
                   < create.indexOf("showTitle(titleFor(step));"));
        assertTrue(ChatPinsTest.body(pin, "privatevoidtoField(finalStepfield)").endsWith(
                "passwordField=buildPasswordField(field==Step.RECOVERY);column.addView(passwordField,"
                + "column.indexOfChild(refusal),spaced(R.dimen.kq_space_24));moveTo(field);}"));
        assertTrue(ChatPinsTest.body(pin, "privatevoidmoveTo(finalStepnext)").contains(
                "showTitle(titleFor(next));"));
        int calls = 0;
        for (int at = pin.indexOf("useFormat("); at >= 0; at = pin.indexOf("useFormat(", at + 1))
        {
            if (pin.startsWith("privatevoiduseFormat(", at - "privatevoid".length()))
            {
                continue;
            }
            calls++;
            final int step = pin.indexOf("moveTo(Step.", at);
            assertTrue("the input made again goes on to a step", step > at);
            final String between = pin.substring(at, step);
            assertTrue("the input made again goes on to a step: " + between, between.length() < 160
                       && !between.contains("return") && between.indexOf("useFormat(", 1) < 0);
        }
        assertEquals("the places that make the input again in a format", 5, calls);
    }
}
