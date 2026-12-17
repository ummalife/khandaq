package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.widget.Button;
import android.widget.LinearLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Decision X-8 (design/DESIGN.md, "Components"): before a verb that cannot be taken back (delete, erase, remove, block,
 * leave) the focus starts on Cancel, as on the desktop, so Enter or the D-pad's centre lets everything be. On Android
 * Cancel is the window's default focus, where the first key lands once a touch has left no focus: in a dialog shown
 * with a destructive action (AirUi.showDialog), in a sheet with a verb in the danger colour (AirSheet, so every
 * AirQuestion that cannot be taken back) and in the question of a message's deletion.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class CancelFirstTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void cancel_is_where_the_focus_starts_though_the_verb_comes_first()
    {
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        final LinearLayout column = new LinearLayout(screen);
        column.setOrientation(LinearLayout.VERTICAL);
        final Button verb = new Button(screen);
        verb.setText("Delete");
        final Button cancel = new Button(screen);
        cancel.setText("Cancel");
        for (final Button button : new Button[]{verb, cancel})
        {
            // Out of the touch mode's way, as after the first key of a keyboard or a D-pad.
            button.setFocusableInTouchMode(true);
            column.addView(button);
        }
        screen.setContentView(column);

        // Without a default the first in the order takes the focus: the verb.
        column.restoreDefaultFocus();
        assertTrue(verb.isFocused());

        AirUi.startOnCancel(cancel);
        assertTrue(cancel.isFocusedByDefault());
        assertFalse(verb.isFocusedByDefault());
        assertTrue("a window already out of the touch mode moves there at once", cancel.isFocused());
        column.clearFocus();
        column.getRootView().restoreDefaultFocus();
        assertTrue("the window's default focus is Cancel", cancel.isFocused());

        AirUi.startOnCancel(null);
    }

    @Test
    public void a_dialog_with_a_destructive_action_starts_on_its_way_out() throws IOException
    {
        final String shown = bare(method("AirUi.java", "static void showDialog("));
        assertTrue(shown.contains("if(destructive){startOnCancel(negative);}"));
        assertTrue("after the buttons are there", shown.indexOf("dialog.show();") < shown.indexOf("startOnCancel"));
    }

    @Test
    public void a_sheet_with_a_verb_in_the_danger_colour_starts_on_cancel_unless_it_has_a_field() throws IOException
    {
        final String verb = bare(method("AirSheet.java", "TextView verb("));
        assertTrue(verb.contains("if(danger){this.danger=true;"));
        assertTrue(bare(method("AirSheet.java", "TextView cancel(")).contains("cancelButton=cancel;"));
        final String show = bare(method("AirSheet.java", "boolean show()"));
        final int shown = show.indexOf("dialog.show();");
        final int start = show.indexOf("if(danger&&!fields){AirUi.startOnCancel(cancelButton);}");
        assertTrue(shown >= 0 && start > shown);
        // Every question that cannot be taken back is such a sheet.
        assertTrue(bare(method("AirQuestion.java", "static BottomSheetDialog ask("))
                           .contains("sheet.verbThen(verb,danger,onVerb);sheet.cancel(null);returnsheet.show()"));
        // The kit's question card (redesign v2): its filled verb in the danger colour and its Cancel as a link too.
        assertTrue(bare(method("AirSheet.java", "TextView fillVerb(")).contains("if(harm){danger=true;}"));
        assertTrue(bare(method("AirSheet.java", "TextView fillVerbThen(")).contains(
                "returnfillVerb(label,glyph,harm,v->dismissThen(action));"));
        assertTrue(bare(method("AirSheet.java", "TextView cancelLink()")).contains("cancelButton=cancel;"));
        assertTrue(bare(method("AirQuestion.java", "static BottomSheetDialog confirm("))
                           .contains("sheet.fillVerbThen(verb,glyph,danger,onVerb);sheet.cancelLink();"
                                     + "returnsheet.show()"));
    }

    @Test
    public void the_question_of_a_messages_deletion_starts_on_cancel() throws IOException
    {
        // KHANDAQ (redesign v2, W2): the kit's card from below; its verbs in danger put the focus on Cancel (AirSheet.show).
        final String ask = bare(method("ToolbarActionMode.java", "private void askDelete("));
        assertTrue(ask.contains("sheet.verbThen(context.getString(verb),true,()->answer.accept(verb));"));
        assertTrue(ask.contains("sheet.cancel(cancelled);"));
        assertTrue(bare(method("AirSheet.java", "boolean show()")).contains(
                "if(danger&&!fields){AirUi.startOnCancel(cancelButton);}"));
    }

    /** The source of a method of the app's code, from its signature to the line that closes it. */
    private static String method(final String file, final String signature) throws IOException
    {
        final String source = read(file);
        final int start = source.indexOf(signature);
        assertTrue(file + ": " + signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(file + ": the end of " + signature, end > start);
        return source.substring(start, end);
    }

    /** The code without its comments and spaces. */
    private static String bare(final String code)
    {
        return code.replaceAll("//[^\n]*", "").replaceAll("\\s+", "");
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + JAVA + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
