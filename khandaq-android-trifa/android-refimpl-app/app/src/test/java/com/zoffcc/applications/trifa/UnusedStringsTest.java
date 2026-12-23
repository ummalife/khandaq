package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 25, batch 0; docs/APP-LANGUAGES.md, 3): every string of the English is one the app can show, so a
 * translator never translates words nobody reads. A key of values/ is named by the code or a resource of the main or
 * debug source set (R.string.x, @string/x, a name in quotes), or it is one of the few kept for a reason of their own.
 * Android lint (UnusedResources) proved the 285 keys this removed; this keeps new ones from piling up again.
 */
public class UnusedStringsTest
{
    private static final String SRC = "src/";
    /**
     * Named by nothing in the app, and kept: Material's password toggle reads its own string of that name, which
     * ours overrides; tools/forwards/build_forward_vectors.py reads the word older clients wrote for us; the words of
     * libraries that stand in ours (values/strings_library.xml, FrameworkWordsTest) are read by those libraries.
     */
    private static final List<String> KEPT = Arrays.asList("password_toggle_content_description",
                                                           "forward_source_you",
                                                           "call_notification_answer_action",
                                                           "call_notification_answer_video_action",
                                                           "call_notification_decline_action",
                                                           "call_notification_incoming_text",
                                                           "exo_controls_play_description",
                                                           "exo_controls_pause_description",
                                                           "ucrop_label_edit_photo",
                                                           "ucrop_crop",
                                                           "ucrop_rotate",
                                                           "ucrop_scale",
                                                           "ucrop_menu_crop",
                                                           "ucrop_label_original");
    private static final Pattern NAME = Pattern.compile("name=\"[^\"]*\"");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    @Test
    public void every_english_string_is_named_by_the_app()
    {
        final Set<String> named = new HashSet<>();
        for (final String set : new String[]{"main", "debug"})
        {
            collect(file(SRC + set), named);
        }
        final TreeSet<String> unused = new TreeSet<>();
        for (final String key : englishKeys())
        {
            if (!named.contains(key) && !KEPT.contains(key))
            {
                unused.add(key);
            }
        }
        assertEquals("strings no code or resource names: " + unused, 0, unused.size());
        for (final String kept : KEPT)
        {
            assertTrue(kept, englishKeys().contains(kept));
        }
    }

    private static Set<String> englishKeys()
    {
        final Set<String> keys = new TreeSet<>();
        final File[] files = file(SRC + "main/res/values").listFiles((dir, name) -> name.endsWith(".xml"));
        assertTrue(files != null && files.length > 0);
        for (final File xml : files)
        {
            try
            {
                final NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml)
                                                             .getDocumentElement().getChildNodes();
                for (int i = 0; i < nodes.getLength(); i++)
                {
                    final Node node = nodes.item(i);
                    final String tag = node.getNodeName();
                    if (node instanceof Element
                        && ("string".equals(tag) || "plurals".equals(tag) || "string-array".equals(tag)))
                    {
                        keys.add(((Element) node).getAttribute("name"));
                    }
                }
            }
            catch (Exception e)
            {
                throw new AssertionError("cannot read " + xml, e);
            }
        }
        assertTrue(keys.size() > 1000);
        return keys;
    }

    /** Every name in the Java, Kotlin and XML under {@code dir}; the definitions of the strings themselves left out. */
    private static void collect(final File dir, final Set<String> named)
    {
        final File[] files = dir.listFiles();
        if (files == null)
        {
            return;
        }
        for (final File f : files)
        {
            if (f.isDirectory())
            {
                collect(f, named);
                continue;
            }
            final String name = f.getName();
            if (!(name.endsWith(".java") || name.endsWith(".kt") || name.endsWith(".xml")))
            {
                continue;
            }
            String text = read(f);
            if (f.getParentFile().getName().startsWith("values"))
            {
                text = NAME.matcher(text).replaceAll("");
            }
            final Matcher token = TOKEN.matcher(text);
            while (token.find())
            {
                named.add(token.group());
            }
        }
    }

    private static String read(final File f)
    {
        try
        {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new AssertionError(f + ": " + e.getMessage());
        }
    }

    private static File file(final String name)
    {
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
