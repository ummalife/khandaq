package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): the conversations that cannot be built in a JVM test here tell
 * EarPlayback that they are on the screen and that they left it, read from their sources as the other wiring tests do:
 * in onResume after the framework's, and in onPause.
 */
public class EarWiringTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void either_conversation_says_it_is_on_the_screen_and_that_it_left()
    {
        for (final String screen : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            final String code = flatWithoutComments(TRIFA + screen);
            assertTrue(screen,
                       inside(code, "protectedvoidonResume(){", "super.onResume();EarPlayback.chatShown(this);"));
            assertTrue(screen, inside(code, "protectedvoidonPause(){", "EarPlayback.chatHidden(this);"));
        }
    }

    /** {@code call} comes in the method that starts with {@code method}, before the next method of the class. */
    private static boolean inside(final String code, final String method, final String call)
    {
        final int start = code.indexOf(method);
        if (start < 0)
        {
            return false;
        }
        final int at = code.indexOf(call, start);
        int end = code.length();
        for (final String next : new String[]{"protectedvoid", "publicvoid", "privatevoid", "staticvoid"})
        {
            final int found = code.indexOf(next, start + method.length());
            if (found > 0 && found < end)
            {
                end = found;
            }
        }
        return at > start && at < end;
    }

    private static String flatWithoutComments(final String path)
    {
        try
        {
            // Only the lines that are a comment: a "//" or a "/*" may stand in a string (an address, "image/*").
            final String source = new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
            return source.replaceAll("(?m)^\\s*//.*$", "").replaceAll("\\s+", "");
        }
        catch (IOException e)
        {
            throw new AssertionError(path, e);
        }
    }
}
