package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 34, 22.12.2026): Khandaq says nothing when a charger is plugged in or out. TRIfA's PowerReceiver, a
 * receiver of ACTION_POWER_CONNECTED and ACTION_POWER_DISCONNECTED in the manifest, showed a toast with the app's icon
 * ("Charger connected", "Charger disconnected"); it went with its class and its words in every language. No manifest
 * of the app's source sets has a receiver for either action, and nothing of the main source set names them.
 */
public class NoChargerToastTest
{
    private static final String[] NAMES = {"ACTION_POWER_CONNECTED", "ACTION_POWER_DISCONNECTED", "PowerReceiver",
                                           "power_charging_connected", "power_charging_disconnected"};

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
    public void no_manifest_of_the_app_has_a_receiver_for_the_charger()
    {
        final File[] sets = new File(module(), "src").listFiles();
        assertTrue(sets != null);
        int manifests = 0;
        for (final File set : sets)
        {
            final File manifest = new File(set, "AndroidManifest.xml");
            if (!manifest.isFile())
            {
                continue;
            }
            manifests++;
            // A receiver in a comment receives nothing.
            final String text = read(manifest).replaceAll("(?s)<!--.*?-->", "");
            assertFalse(manifest + " listens for a charger", text.contains("ACTION_POWER_CONNECTED")
                                                            || text.contains("ACTION_POWER_DISCONNECTED"));
        }
        assertTrue("the manifests were found", manifests > 0);
    }

    @Test
    public void nothing_of_the_main_source_set_names_the_receiver_or_its_words()
    {
        final File main = new File(module(), "src/main");
        assertFalse(new File(main, "java/com/zoffcc/applications/trifa/PowerReceiver.java").exists());
        try (Stream<Path> files = Files.walk(main.toPath()))
        {
            files.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".kt")
                              || p.toString().endsWith(".xml")).forEach(p -> {
                final String text = read(p.toFile());
                for (final String name : NAMES)
                {
                    assertFalse(p + " names " + name, text.contains(name));
                }
            });
        }
        catch (final IOException e)
        {
            throw new AssertionError(e);
        }
    }
}
