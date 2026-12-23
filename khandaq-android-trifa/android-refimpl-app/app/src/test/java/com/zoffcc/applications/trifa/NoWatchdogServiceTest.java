package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (23.12.2026): the app has no WatchdogService. Its only start, in MainActivity, has been a comment since the
 * first public release, so no build ever started it; its entry in the manifest and its class went, and nothing brings
 * either back without a start that uses it. The comment in MainActivity stays as it is.
 */
public class NoWatchdogServiceTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String NAME = "WatchdogService";

    private static String read(final Path path) throws IOException
    {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    @Test
    public void theManifestDeclaresNoWatchdogService() throws IOException
    {
        assertFalse(read(Paths.get("src/main/AndroidManifest.xml")).contains(NAME));
    }

    @Test
    public void theWatchdogServiceHasNoSource()
    {
        // The folder is the one the app's classes are in, so a missing file means the class is gone.
        assertTrue(Files.isRegularFile(Paths.get(JAVA + "MainActivity.java")));
        assertFalse(Files.exists(Paths.get(JAVA + NAME + ".java")));
    }

    @Test
    public void noCodeOfTheAppNamesTheWatchdogService() throws IOException
    {
        final List<Path> sources;
        try (Stream<Path> files = Files.walk(Paths.get("src/main/java")))
        {
            sources = files.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".kt"))
                           .sorted()
                           .collect(Collectors.toList());
        }
        assertTrue(sources.contains(Paths.get(JAVA + "MainActivity.java")));
        final List<String> naming = new ArrayList<>();
        for (final Path source : sources)
        {
            // Code and strings count, comments do not: MainActivity keeps its old start inside one.
            if (AirLiveOverrideTest.withoutJavaComments(read(source)).contains(NAME))
            {
                naming.add(source.getFileName().toString());
            }
        }
        assertEquals(Collections.<String>emptyList(), naming);
    }
}
