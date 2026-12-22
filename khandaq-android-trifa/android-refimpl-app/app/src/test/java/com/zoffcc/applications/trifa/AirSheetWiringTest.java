package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 38): every sheet from below is laid out by AirSheet.Frame (AirSheetFrameTest), takes Esc as Back
 * (AirSheetEscapeTest) and goes with its screen (ClosesWithScreenTest). AirSheet cannot be built in the unit tests (the
 * app's resources are not loaded there), so how it is put together is pinned on its source, with the comments left
 * out.
 */
public class AirSheetWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_sheet_is_its_frame_with_the_grip_over_the_body()
    {
        final String sheet = bare(read(JAVA + "AirSheet.java"));
        final String built = body(sheet, "privateAirSheet(finalActivityactivity,");
        assertInOrder(built, "frame=newFrame(context);", "frame.setBackgroundResource(R.drawable.air_bg_sheet);",
                      "frame.column.setPaddingRelative(", "into=frame.top;", "frame.column.addView(grip,0,gripParams);",
                      "into.addView(titleView,AirScreenKit.matchWidth());", "dialog.setContentView(frame);");
        assertFalse("nothing goes on the sheet past the frame", sheet.contains("content.addView("));
    }

    /** The first verb starts the foot; whatever comes after it stays with the verbs, in the order it came. */
    @Test
    public void every_verb_goes_to_the_foot_and_the_rest_where_the_sheet_is()
    {
        final String sheet = bare(read(JAVA + "AirSheet.java"));
        assertTrue(body(sheet, "<VextendsView>Vadd(finalVview,").contains("into.addView(view,params);returnview;"));
        assertTrue(body(sheet, "<VextendsView>VaddToFoot(finalVview,")
                           .contains("into=frame.foot;returnadd(view,topMargin);"));
        for (final String verb : new String[]{"TextViewverb(", "TextViewfillVerb(", "TextViewcancelLink()",
                                              "TextViewotherVerb(", "TextViewcancel("})
        {
            final String made = body(sheet, verb);
            assertTrue(verb, made.contains("returnaddToFoot("));
            assertFalse(verb, made.contains("returnadd("));
        }
        assertTrue(body(sheet, "TextViewverbThen(").contains("returnverb(label,danger,v->dismissThen(action));"));
        assertTrue(body(sheet, "TextViewfillVerbThen(").contains("returnfillVerb(label,glyph,harm,"));
        assertEquals("one way into the foot", 1, count(sheet, "into=frame.foot;"));
    }

    @Test
    public void esc_is_back_on_both_dialogs_of_sheets()
    {
        final String esc = "publicbooleanonKeyUp(finalintkeyCode,@NonNullfinalKeyEventevent){"
                           + "returnescapeIsBack(this,keyCode,event)||super.onKeyUp(keyCode,event);}";
        final String sheet = bare(read(JAVA + "AirSheet.java"));
        assertTrue(body(sheet, "privateAirSheet(finalActivityactivity,").contains(esc));
        final String attach = bare(read(JAVA + "AttachSheet.java"));
        assertTrue(body(attach, "staticBottomSheetDialogcreate(finalContextcontext)")
                           .contains(esc.replace("returnescapeIsBack(", "returnAirSheet.escapeIsBack(")));
        final String answered = body(sheet, "staticbooleanescapeIsBack(finalComponentDialogdialog,");
        assertInOrder(answered, "if(keyCode!=KeyEvent.KEYCODE_ESCAPE||!event.isTracking()||event.isCanceled()){"
                                + "returnfalse;}", "dialog.getOnBackPressedDispatcher().onBackPressed();returntrue;");
    }

    /**
     * A screen made again (turned, another font size, theme or language) takes its sheet down with it, as the dialog
     * of ClosesWithScreenTest goes with its screen.
     */
    @Test
    public void the_sheet_goes_with_its_screen()
    {
        final String sheet = bare(read(JAVA + "AirSheet.java"));
        final String built = body(sheet, "privateAirSheet(finalActivityactivity,");
        assertInOrder(built, "protectedvoidonStart(){super.onStart();closeWithScreen.follow(true);}",
                      "protectedvoidonStop(){closeWithScreen.follow(false);super.onStop();}",
                      "closeWithScreen=newClosesWithScreen(dialog,activity);");
        assertTrue(sheet.contains("privatefinalClosesWithScreencloseWithScreen;"));
    }

    /** The sheet of Attach goes with its chat as an AirSheet with its screen: it was left up as the screen went. */
    @Test
    public void the_sheet_of_attach_goes_with_its_chat()
    {
        final String attach = bare(read(JAVA + "AttachSheet.java"));
        final String made = body(attach, "staticBottomSheetDialogcreate(finalContextcontext)");
        assertInOrder(made, "finalActivityscreen=AirSheet.activityOf(context);",
                      "privatefinalAirSheet.ClosesWithScreenwithScreen=newAirSheet.ClosesWithScreen(this,screen);",
                      "protectedvoidonStart(){super.onStart();withScreen.follow(true);}",
                      "protectedvoidonStop(){withScreen.follow(false);super.onStop();}");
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
}
