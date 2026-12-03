package com.zoffcc.applications.trifa;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C): reading the sources and resources the settings parity tests pin, as the other wiring tests do.
 */
final class SettingsParitySource
{
    static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    static final String RES = "src/main/res/";
    /** The four languages of the app, with the resource folder of each. */
    static final String[] LANGUAGES = {"values", "values-ru", "values-ar", "values-zh-rCN"};

    private SettingsParitySource()
    {
    }

    /** A Java file of the app with its comments taken out and its white space made one space. */
    static String java(final String name)
    {
        return flat(AntispamOnRequestTest.code(read(JAVA + name)));
    }

    static String flat(final String text)
    {
        return text.replaceAll("\\s+", " ");
    }

    /** The body of the first method or block that starts with {@code head}, without its braces. */
    static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError("unbalanced braces after " + head);
    }

    /** The string {@code name} of a language folder, from any of its string files; null when there is none. */
    static String string(final String folder, final String name)
    {
        final File dir = file(RES + folder);
        final File[] files = dir.listFiles((d, n) -> n.endsWith(".xml"));
        if (files == null)
        {
            return null;
        }
        final Pattern pattern = Pattern.compile("<string name=\"" + Pattern.quote(name) + "\"[^>]*>(.*?)</string>",
                                                Pattern.DOTALL);
        for (final File f : files)
        {
            final Matcher found = pattern.matcher(read(RES + folder + "/" + f.getName()));
            if (found.find())
            {
                return found.group(1).replace("\\'", "'");
            }
        }
        return null;
    }

    static String read(final String name)
    {
        try
        {
            return new String(Files.readAllBytes(file(name).toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        catch (IOException e)
        {
            throw new AssertionError(name + ": " + e.getMessage());
        }
    }

    private static File file(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.exists())
            {
                return f;
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
