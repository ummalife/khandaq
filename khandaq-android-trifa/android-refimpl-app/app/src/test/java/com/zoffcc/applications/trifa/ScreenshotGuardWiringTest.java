package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A12; DESIGN-spaces.md 9.7): Block screenshots is decided in one place, registered before any
 * screen is made, and no screen marks its own window from a copy of the setting.
 * KHANDAQ (task 18, A12b): every dialog, sheet and popup of the app is marked as the screen it opens over.
 */
public class ScreenshotGuardWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /** An AlertDialog.Builder made directly, its class named short or in full. */
    private static final Pattern PLAIN_BUILDER = Pattern.compile("new([\\w.]+\\.)?AlertDialog\\.Builder\\(");

    private static List<String> sourcesWhere(final java.util.function.Predicate<String> holds)
    {
        final File[] files = javaDir().listFiles((dir, name) -> name.endsWith(".java"));
        assertNotNull(files);
        final List<String> found = new ArrayList<>();
        for (final File f : files)
        {
            if (holds.test(bare(read(JAVA + f.getName()))))
            {
                found.add(f.getName());
            }
        }
        return found;
    }

    @Test
    public void every_alert_dialog_is_made_by_a_builder_that_marks_it()
    {
        final List<String> plain = sourcesWhere(source -> PLAIN_BUILDER.matcher(source).find());
        assertTrue("files that make an AlertDialog.Builder of their own: " + plain, plain.isEmpty());
    }

    @Test
    public void every_sheet_plain_dialog_and_popup_is_marked_where_it_is_made_or_shown()
    {
        final List<String> unmarked = sourcesWhere(
                source -> (source.contains("newBottomSheetDialog(") || source.contains("newDialog(")
                           || source.contains(".showAtLocation(") || source.contains(".showAsDropDown("))
                          && !source.contains("ScreenshotGuard.mark("));
        assertTrue("files that open a window without its mark: " + unmarked, unmarked.isEmpty());
    }

    private static File javaDir()
    {
        for (String root : new String[]{"", "app/"})
        {
            final File dir = new File(root + JAVA);
            if (dir.isDirectory())
            {
                return dir;
            }
        }
        throw new AssertionError("no " + JAVA);
    }

    @Test
    public void the_application_follows_every_screen_from_its_start()
    {
        final String app = bare(read(JAVA + "MainApplication.java"));
        assertTrue("MainApplication.onCreate does not register ScreenshotGuard",
                   body(app, "publicvoidonCreate()").contains("ScreenshotGuard.register(this);"));
    }

    @Test
    public void no_screen_marks_its_own_window()
    {
        final File[] files = javaDir().listFiles((dir, name) -> name.endsWith(".java"));
        assertNotNull(files);
        final List<String> marking = new ArrayList<>();
        for (final File f : files)
        {
            if (f.getName().equals("ScreenshotGuard.java"))
            {
                continue;
            }
            final String source = bare(read(JAVA + f.getName()));
            if (source.contains("FLAG_SECURE") || source.contains("if(PREF__window_security)"))
            {
                marking.add(f.getName());
            }
        }
        assertTrue("screens that mark their own window: " + marking, marking.isEmpty());
    }
}
