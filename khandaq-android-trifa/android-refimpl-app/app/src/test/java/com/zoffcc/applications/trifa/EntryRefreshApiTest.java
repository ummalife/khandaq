package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 24): what Android has from 13 or 14 on and closed the app below it. Called there (#631, 0.2.100),
 * ViewTreeObserver.addOnWindowVisibilityChangeListener threw NoSuchMethodError as soon as an entry of a file under way
 * was on screen; implemented by the row of that entry (to 0.2.114, #1903), its interface kept the class from loading. A
 * row knows of its window from View.onWindowVisibilityChanged now (AirBubbleRow, EntryRefresh), which every Android
 * has. testOldAndroid opens such a chat without the newer classes; here the sources are read.
 */
public class EntryRefreshApiTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_row_knows_of_its_window_on_every_android() throws IOException
    {
        final String row = bare(body(read(JAVA + "AirBubbleRow.java"), "protected void onWindowVisibilityChanged("));
        assertInOrder(row, bare("super.onWindowVisibilityChanged(visibility);"),
                      bare("if (visibility == VISIBLE) { EntryRefresh.windowShown(this);"));
    }

    /**
     * No class of the app implements an interface of Android 13 or later unless it says @RequiresApi and nothing older
     * makes it: the class of such an interface is not there below it, and a class implementing it does not load.
     */
    @Test
    public void no_class_implements_an_interface_of_android_13_or_later_without_requires_api() throws IOException
    {
        final java.util.regex.Pattern header = java.util.regex.Pattern.compile(
                "((?:@[A-Za-z.]+(?:\\([^)]*\\))?\\s*)*)(?:[a-z]+\\s+)*class\\s+\\w+[^{;]*?implements([^{]*)\\{");
        final String[] newer = {"OnWindowVisibilityChangeListener", "OnBackInvokedCallback", "OnBackAnimationCallback",
                                "ScreenCaptureCallback"};
        final List<String> offenders = new ArrayList<>();
        final File folder = new File(JAVA).isDirectory() ? new File(JAVA) : new File("app/" + JAVA);
        final File[] files = folder.listFiles((dir, name) -> name.endsWith(".java"));
        assertTrue(files != null && files.length > 100);
        for (final File file : files)
        {
            // Comments out: their words would read as a class header.
            final String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)
                    .replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "");
            final java.util.regex.Matcher m = header.matcher(text);
            while (m.find())
            {
                for (final String name : newer)
                {
                    if (m.group(2).contains(name) && !m.group(1).contains("@RequiresApi"))
                    {
                        offenders.add(file.getName() + ": " + name);
                    }
                }
            }
        }
        assertTrue(offenders.toString(), offenders.isEmpty());
    }

    @Test
    public void no_code_watches_the_visibility_of_a_window_by_the_listener_of_android_14() throws IOException
    {
        final List<String> offenders = new ArrayList<>();
        final File folder = new File(JAVA).isDirectory() ? new File(JAVA) : new File("app/" + JAVA);
        final File[] files = folder.listFiles((dir, name) -> name.endsWith(".java"));
        assertTrue(files != null && files.length > 100);
        for (final File file : files)
        {
            final String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            if (text.contains("OnWindowVisibilityChangeListener("))
            {
                offenders.add(file.getName());
            }
        }
        assertTrue(offenders.toString(), offenders.isEmpty());
    }
}
