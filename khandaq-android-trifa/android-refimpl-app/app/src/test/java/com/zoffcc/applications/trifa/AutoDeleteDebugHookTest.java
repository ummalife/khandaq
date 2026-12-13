package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.stream.Stream;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 31): the adb hook that sets an auto-delete timer (AutoDeleteDebugReceiver) is in debug builds only:
 * its class and its receiver are in the debug source set, nothing of the main source set or its manifest names it,
 * the receiver is not exported, and a merged release manifest, when one was built, has neither it nor its action.
 */
public class AutoDeleteDebugHookTest
{
    private static final String RECEIVER = "AutoDeleteDebugReceiver";
    private static final String ACTION = "org.khandaq.qa.AUTO_DELETE";

    private static File module()
    {
        return new File("src/main").isDirectory() ? new File(".") : new File("app");
    }

    private static String read(final File f)
    {
        try
        {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        catch (final IOException e)
        {
            throw new AssertionError(f.getPath(), e);
        }
    }

    @Test
    public void the_hook_lives_in_the_debug_source_set_alone()
    {
        final File m = module();
        assertTrue(new File(m, "src/debug/java/com/zoffcc/applications/trifa/" + RECEIVER + ".java").isFile());
        assertFalse(new File(m, "src/main/java/com/zoffcc/applications/trifa/" + RECEIVER + ".java").exists());
        final String debug = read(new File(m, "src/debug/AndroidManifest.xml"));
        assertTrue(debug.contains(RECEIVER) && debug.contains(ACTION));
        final int at = debug.indexOf(RECEIVER);
        final String tag = debug.substring(debug.lastIndexOf("<receiver", at), debug.indexOf("</receiver>", at));
        assertTrue("not exported", tag.contains("android:exported=\"false\""));
    }

    @Test
    public void nothing_of_the_main_source_set_names_it()
    {
        final File m = module();
        final String manifest = read(new File(m, "src/main/AndroidManifest.xml"));
        assertFalse(manifest.contains(RECEIVER));
        assertFalse(manifest.contains(ACTION));
        try (Stream<java.nio.file.Path> files = Files.walk(new File(m, "src/main").toPath()))
        {
            files.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".xml") || p.toString().endsWith(
                    ".kt")).forEach(p -> {
                final String text = read(p.toFile());
                assertFalse(p + " names the hook", text.contains(RECEIVER) || text.contains(ACTION));
            });
        }
        catch (final IOException e)
        {
            throw new AssertionError(e);
        }
    }

    @Test
    public void a_merged_release_manifest_has_neither_the_receiver_nor_its_action()
    {
        final File intermediates = new File(module(), "build/intermediates");
        if (!intermediates.isDirectory())
        {
            return;
        }
        try (Stream<java.nio.file.Path> files = Files.walk(intermediates.toPath()))
        {
            files.filter(p -> p.getFileName().toString().equals("AndroidManifest.xml")
                              && p.toString().toLowerCase(java.util.Locale.ROOT).contains("release")
                              && p.toString().contains("merged")).forEach(p -> {
                final String text = read(p.toFile());
                assertFalse(p + " has the receiver", text.contains(RECEIVER));
                assertFalse(p + " has the action", text.contains(ACTION));
            });
        }
        catch (final IOException e)
        {
            throw new AssertionError(e);
        }
    }
}
