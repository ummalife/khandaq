package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-58, design/DESIGN.md "Esc closes a dialog as Back does"): every dialog a person can reach
 * takes Esc as Back (AirDialogEscapeTest). The AlertDialogs, each shown by AirUi.showDialog (AirDialogsOnlyTest), take
 * it there; a dialog made with new takes it where it is made, by AirUi.escapeIsBack or, a sheet from below, in its
 * onKeyUp by AirSheet.escapeIsBack. No dialog sets a key listener of its own: AirUi.escapeIsBack is the dialog's key
 * listener, and another would take Esc's place.
 */
public class AirDialogEscapeWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    /** A dialog made with new, not by a builder of ScreenshotGuard. */
    private static final Pattern MADE = Pattern.compile(
            "new (?:Dialog|DatePickerDialog|TimePickerDialog|ProgressDialog|ComponentDialog|AppCompatDialog|"
            + "BottomSheetDialog)\\(");
    /** What the dialog made is put in: the name before {@code = new} on its line. */
    private static final Pattern PUT_IN = Pattern.compile("(\\w+)\\s*=\\s*$");
    private static final Pattern KEY_LISTENER = Pattern.compile("(\\w+)\\.setOnKeyListener\\(");
    private static final Pattern MEMBER = Pattern.compile(
            "^ {4}(?: {4})?(?:@\\w+\\s+)?(?:(?:public|private|protected|static|final|synchronized)\\s+)*"
            + "[\\w<>\\[\\].]+\\s+(\\w+)\\s*\\(");
    private static final Pattern KEYWORD = Pattern.compile("if|for|while|switch|catch|synchronized|return|new|else");
    /** The screens no one reaches, as AirDialogsOnlyTest names them; their dialogs are left as they are. */
    private static final String[] UNREACHABLE = {"ExportActivity", "MaintenanceActivity"};
    /** Every key listener of the app's code, file.member and what it is set on: the dialog's and a view's. */
    private static final Map<String, String> LISTENERS = new LinkedHashMap<>();

    static
    {
        LISTENERS.put("AirUi.escapeIsBack", "dialog");
        LISTENERS.put("ChatMediaGalleryActivity.offerMenu", "view");
    }

    @Test
    public void every_dialog_of_air_ui_takes_esc_before_it_is_shown()
    {
        final String shown = body(bare(read(JAVA + "AirUi.java")),
                                  "staticvoidshowDialog(finalContextcontext,finalandroidx.appcompat.app.AlertDialog");
        assertTrue(shown, shown.startsWith("{escapeIsBack(dialog);dialog.show();"));
    }

    @Test
    public void the_code_full_screen_and_the_pickers_of_mute_take_esc()
    {
        assertInOrder(bare(read(JAVA + "AirQrFullScreen.java")),
                      "finalDialogdialog=newDialog(activity,android.R.style.Theme_DeviceDefault_NoActionBar);",
                      "AirUi.escapeIsBack(dialog);", "dialog.setContentView(root);", "dialog.show();");
        final String mute = bare(read(JAVA + "ChatMuteMenu.java"));
        assertInOrder(body(mute, "privatestaticvoidpickDate("), "AirUi.escapeIsBack(date);date.show();");
        assertInOrder(body(mute, "privatestaticvoidpickTime("), "AirUi.escapeIsBack(time);time.show();");
    }

    /**
     * A dialog made with new takes Esc in the member that makes it: AirUi.escapeIsBack, or AirSheet.escapeIsBack in
     * the onKeyUp of a sheet made as its own subclass. Only the screens no one reaches are left out.
     */
    @Test
    public void every_dialog_made_with_new_takes_esc_where_it_is_made()
    {
        final List<String> taken = new ArrayList<>();
        final List<String> left = new ArrayList<>();
        final List<String> missing = new ArrayList<>();
        for (final File file : files())
        {
            final String name = file.getName().replace(".java", "");
            final String source = read(JAVA + file.getName()).replace("\r\n", "\n");
            final Matcher made = MADE.matcher(source);
            while (made.find())
            {
                if (inComment(source, made.start()))
                {
                    continue;
                }
                final int member = memberStart(source, made.start());
                final String where = name + "." + memberName(source, member);
                if (isUnreachable(name))
                {
                    left.add(where);
                    continue;
                }
                final String code = bare(body(source.substring(member), ""));
                final int lineStart = source.lastIndexOf('\n', made.start()) + 1;
                final Matcher putIn = PUT_IN.matcher(source.substring(lineStart, made.start()));
                if ((putIn.find() && code.contains("AirUi.escapeIsBack(" + putIn.group(1) + ");"))
                    || code.contains("returnescapeIsBack(this,keyCode,event)||super.onKeyUp(keyCode,event);")
                    || code.contains("returnAirSheet.escapeIsBack(this,keyCode,event)||super.onKeyUp(keyCode,event);"))
                {
                    taken.add(where);
                }
                else
                {
                    missing.add(name + ".java:" + lineOf(source, made.start()) + " (" + where + ")");
                }
            }
        }
        assertEquals("a dialog made with new that does not take Esc as Back (AirUi.escapeIsBack)",
                     new ArrayList<String>(), missing);
        for (final String where : new String[]{"AirQrFullScreen.show", "ChatMuteMenu.pickDate", "ChatMuteMenu.pickTime",
                                               "AirSheet.AirSheet", "AttachSheet.create"})
        {
            assertTrue(where + " in " + taken, taken.contains(where));
        }
        assertTrue("the progress dialogs of the screens no one reaches: " + left, left.size() >= 3);
        final String named = read("src/test/java/com/zoffcc/applications/trifa/AirDialogsOnlyTest.java");
        for (final String screen : UNREACHABLE)
        {
            assertTrue(screen + " is named unreachable in AirDialogsOnlyTest",
                       named.contains("UNREACHABLE.put(\"" + screen + ".*\""));
        }
    }

    /**
     * A dialog has one key listener, and AirUi.escapeIsBack sets it: one set by a builder or on a dialog would take
     * Esc's place, or lose it to AirUi. A view's own key listener is no dialog's; each is named here.
     */
    @Test
    public void no_dialog_sets_a_key_listener_of_its_own()
    {
        final Map<String, String> found = new LinkedHashMap<>();
        final List<String> unnamed = new ArrayList<>();
        for (final File file : files())
        {
            final String name = file.getName().replace(".java", "");
            final String source = read(JAVA + file.getName()).replace("\r\n", "\n");
            final Matcher set = KEY_LISTENER.matcher(source);
            while (set.find())
            {
                if (inComment(source, set.start()))
                {
                    continue;
                }
                final String where = name + "." + memberName(source, memberStart(source, set.start()));
                if (set.group(1).equals(LISTENERS.get(where)))
                {
                    found.put(where, set.group(1));
                }
                else
                {
                    unnamed.add(name + ".java:" + lineOf(source, set.start()) + " (" + where + ", on " + set.group(1)
                                + ")");
                }
            }
        }
        assertEquals("a key listener set outside AirUi.escapeIsBack: a dialog's takes Esc's place; a view's is named "
                     + "in LISTENERS", new ArrayList<String>(), unnamed);
        assertEquals("each one named is still there", LISTENERS, found);
        final String helper = bare(body(read(JAVA + "AirUi.java"), "static void escapeIsBack(final Dialog dialog)"));
        assertTrue(helper, helper.startsWith("{dialog.setOnKeyListener("));
        assertTrue("the view of the gallery's tile", bare(read(JAVA + "ChatMediaGalleryActivity.java"))
                .contains("privatevoidofferMenu(finalViewview,"));
    }

    private static File[] files()
    {
        File folder = new File(JAVA);
        if (!folder.isDirectory())
        {
            folder = new File("app/" + JAVA);
        }
        final File[] files = folder.listFiles((dir, name) -> name.endsWith(".java"));
        assertTrue(files != null && files.length > 100);
        return files;
    }

    private static boolean isUnreachable(final String name)
    {
        for (final String screen : UNREACHABLE)
        {
            if (screen.equals(name))
            {
                return true;
            }
        }
        return false;
    }

    /** Whether the offset is in a comment: a line of a block comment, or after // on its line. */
    private static boolean inComment(final String source, final int at)
    {
        final int lineStart = source.lastIndexOf('\n', at) + 1;
        final String before = source.substring(lineStart, at);
        final String trimmed = before.trim();
        return before.contains("//") || trimmed.startsWith("*") || trimmed.startsWith("/*");
    }

    /** Where the member of the class the offset is in starts: a method, a constructor, or one of a nested class. */
    private static int memberStart(final String source, final int at)
    {
        int end = source.lastIndexOf('\n', at);
        while (end > 0)
        {
            final int start = source.lastIndexOf('\n', end - 1) + 1;
            final String line = source.substring(start, end);
            final Matcher m = MEMBER.matcher(line);
            if (m.find() && !KEYWORD.matcher(m.group(1)).matches() && !line.trim().endsWith(";")
                && !line.contains(" new ") && !line.trim().startsWith("return"))
            {
                return start;
            }
            end = start - 1;
        }
        throw new AssertionError("no member above " + lineOf(source, at));
    }

    private static String memberName(final String source, final int start)
    {
        final Matcher m = MEMBER.matcher(source.substring(start, source.indexOf('\n', start)));
        assertTrue(m.find());
        return m.group(1);
    }

    private static int lineOf(final String source, final int at)
    {
        int line = 1;
        for (int i = 0; i < at; i++)
        {
            if (source.charAt(i) == '\n')
            {
                line++;
            }
        }
        return line;
    }
}
