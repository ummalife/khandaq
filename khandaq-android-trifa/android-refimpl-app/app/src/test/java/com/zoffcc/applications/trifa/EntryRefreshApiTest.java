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
                      bare("observer.addOnWindowVisibilityChangeListener(this);"));
        assertTrue(bare(body(source, "private void unwatchWindow(")).contains(
                bare("if ((watched != null) && watched.isAlive() && Build.VERSION.SDK_INT >= "
                     + "Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {")
                + bare("watched.removeOnWindowVisibilityChangeListener(this);")));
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
