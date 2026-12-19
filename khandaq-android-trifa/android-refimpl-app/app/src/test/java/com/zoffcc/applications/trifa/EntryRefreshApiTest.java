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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 24): ViewTreeObserver.addOnWindowVisibilityChangeListener and its remove are there from API 34 on.
 * Called on Android 13 and lower (#631, 0.2.100), they threw NoSuchMethodError as soon as an entry of a file under way
 * was attached on screen, and the app crashed. Robolectric's framework holds the hidden method, so a run there would
 * not crash; the guard is read in the source instead: both calls sit behind SDK_INT >= UPSIDE_DOWN_CAKE, and nothing
 * else in the app makes them.
 */
public class EntryRefreshApiTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_window_is_watched_only_where_android_has_the_call() throws IOException
    {
        final String source = read(JAVA + "EntryRefresh.java");
        assertInOrder(bare(body(source, "private void watchWindow(")),
                      bare("if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) { return; }"),
                      bare("visibility = WindowVisibility.watch(observer, this);"));
        assertTrue(bare(body(source, "private void unwatchWindow(")).contains(
                bare("if ((watched != null) && watched.isAlive() && (visibility != null) && Build.VERSION.SDK_INT >= "
                     + "Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {")
                + bare("WindowVisibility.unwatch(watched, visibility);")));
        // The calls themselves are made by the class of API 34 alone.
        assertInOrder(bare(source), bare("@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)"),
                      bare("private static final class WindowVisibility implements "
                           + "ViewTreeObserver.OnWindowVisibilityChangeListener"),
                      bare("observer.addOnWindowVisibilityChangeListener(listener);"),
                      bare("observer.removeOnWindowVisibilityChangeListener((WindowVisibility) listener);"));
    }

    /**
     * KHANDAQ (regression of 0.2.115, 19.12.2026): implementing the interface was enough to crash. The row implemented
     * OnWindowVisibilityChangeListener, which Android has from 14 on; on Android 11 the class failed to load
     * (NoClassDefFoundError: Failed resolution of EntryRefresh$ViewRow) as soon as a photo just sent was on screen,
     * and each time its chat opened again. The row implements nothing of API 34 now.
     */
    @Test
    public void the_row_loads_on_android_11_as_it_implements_nothing_of_android_14() throws Exception
    {
        final Class<?> row = Class.forName("com.zoffcc.applications.trifa.EntryRefresh$ViewRow");
        assertFalse(java.util.Arrays.asList(row.getInterfaces())
                                    .contains(android.view.ViewTreeObserver.OnWindowVisibilityChangeListener.class));
        final Class<?> watch = Class.forName("com.zoffcc.applications.trifa.EntryRefresh$WindowVisibility");
        assertTrue(java.util.Arrays.asList(watch.getInterfaces())
                                   .contains(android.view.ViewTreeObserver.OnWindowVisibilityChangeListener.class));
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
    public void no_other_code_watches_the_visibility_of_a_window() throws IOException
    {
        final List<String> offenders = new ArrayList<>();
        final File folder = new File(JAVA).isDirectory() ? new File(JAVA) : new File("app/" + JAVA);
        final File[] files = folder.listFiles((dir, name) -> name.endsWith(".java"));
        assertTrue(files != null && files.length > 100);
        for (final File file : files)
        {
            final String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            if (!file.getName().equals("EntryRefresh.java")
                && (text.contains("addOnWindowVisibilityChangeListener")
                    || text.contains("removeOnWindowVisibilityChangeListener")))
            {
                offenders.add(file.getName());
            }
        }
        assertTrue(offenders.toString(), offenders.isEmpty());
    }
}
