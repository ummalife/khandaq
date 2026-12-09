package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.SettingsParitySource.JAVA;
import static com.zoffcc.applications.trifa.SettingsParitySource.RES;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 25, batch 0): in a right-to-left language our words that start with a Latin word ("PIN ...",
 * "Khandaq ...") read right to left: a TextView takes the direction of a paragraph from its first strong letter, so
 * they were laid out left to right. tools/app-languages/android_our_words_direction.py writes them again with a
 * right-to-left mark in front into src/ourwords/res, which every build type takes over main (as the desktop's
 * AirStrings::inAppDirection, #994). Never on a word that goes on the wire or to the clipboard: no key tm.py marks a
 * word of the wire, and no key the code that writes our words out names, takes the mark.
 */
public class OurWordsDirectionTest
{
    private static final char RLM = '‏';
    private static final String OVERLAY = "src/ourwords/res/";
    private static final String GENERATOR = "../../../tools/app-languages/android_our_words_direction.py";
    private static final String TM = "../../../tools/app-languages/tm.py";
    private static final Pattern PLACE = Pattern.compile("%(\\d+\\$)?[-#+ 0,(]*\\d*(\\.\\d+)?[a-zA-Z%]");

    @Test
    public void every_build_type_takes_the_overlay_over_main()
    {
        final String build = read("build.gradle");
        final String sets = build.substring(build.indexOf("    sourceSets {"));
        assertTrue(sets.contains("debug {\n            res.srcDirs += ['src/ourwords/res']\n        }"));
        assertTrue(sets.contains("release {\n            res.srcDirs += ['src/ourwords/res']\n        }"));
    }

    @Test
    public void our_latin_first_words_of_each_right_to_left_language_carry_the_mark_and_no_others()
    {
        final Set<String> written = writtenKeys();
        int languages = 0;
        for (int i = 0; i < AppLanguageList.LANGUAGES.length; i++)
        {
            final String folder = "values-" + AppLanguageList.QUALIFIERS[i];
            if (!new File(RES + folder).isDirectory() && !new File("app/" + RES + folder).isDirectory())
            {
                continue;
            }
            final Map<String, List<String>> main = items(RES + folder, false);
            final Map<String, List<String>> overlay = items(OVERLAY + folder, true);
            final Set<String> expected = new TreeSet<>();
            if (AppLanguageList.RIGHT_TO_LEFT[i])
            {
                languages++;
                for (final Map.Entry<String, List<String>> entry : main.entrySet())
                {
                    if (written.contains(entry.getKey()))
                    {
                        continue;
                    }
                    for (final String text : entry.getValue())
                    {
                        // A reference to another string has no words of its own: the string it names carries the mark.
                        if (!text.startsWith("@") && startsLeftToRight(text))
                        {
                            expected.add(entry.getKey());
                        }
                    }
                }
            }
            assertEquals(folder, expected, new TreeSet<>(overlay.keySet()));
            for (final Map.Entry<String, List<String>> entry : overlay.entrySet())
            {
                final List<String> mainItems = main.get(entry.getKey());
                assertEquals(folder + " " + entry.getKey(), mainItems.size(), entry.getValue().size());
                for (int k = 0; k < mainItems.size(); k++)
                {
                    final String was = mainItems.get(k);
                    final String now = entry.getValue().get(k);
                    assertEquals(folder + " " + entry.getKey(), startsLeftToRight(was) ? RLM + was : was, now);
                }
            }
        }
        // ar today; fa, ur and ps as their folders hold words.
        assertTrue(languages >= 1);
        assertTrue(items(OVERLAY + "values-ar", true).containsKey("air_font_plex"));
    }

    @Test
    public void no_mark_reaches_the_wire_or_the_clipboard()
    {
        final Set<String> written = writtenKeys();
        // The words of the wire and the code that writes ours into messages, service lines, reports and copies.
        for (final String key : new String[]{"chat_forwarded_from_format", "chat_forwarded_noname", "media_label_photo",
                                             "voice_message_label", "chat_reply_self_name", "album_words",
                                             "group_sys_peer_joined", "air_call_missed", "air_call_entry_format"})
        {
            assertTrue(key, written.contains(key));
        }
        for (final String writer : new String[]{"AirForward.java", "FavoritesChatHelper.java", "MessageReplyHelper.java",
                                                "GroupSystemLine.java", "HelperCall.java", "SupportActions.java",
                                                "AirNetworkActivity.java", "AirErrorDetails.java"})
        {
            assertTrue(writer, writers().contains(writer));
        }
        for (final File dir : resFolders(OVERLAY))
        {
            for (final String key : items(OVERLAY + dir.getName(), true).keySet())
            {
                assertFalse(dir.getName() + " marks a written word: " + key, written.contains(key));
            }
        }
        // Nor does the code that writes put one in by itself.
        for (final String writer : writers())
        {
            final File f = new File(JAVA + writer);
            if (f.isFile() || new File("app/" + JAVA + writer).isFile())
            {
                // A mark as a text or a character of its own; a pattern that takes marks out of a name is no such.
                final String code = read(JAVA + writer);
                assertFalse(writer, code.indexOf(RLM) >= 0 || code.contains("\"\\u200F") || code.contains("'\\u200F'")
                                    || code.contains("\"\\u200f") || code.contains("'\\u200f'"));
            }
        }
    }

    /** The first strong letter of our words, past argument places, escapes and isolates, is left to right. */
    static boolean startsLeftToRight(final String text)
    {
        int depth = 0;
        int i = 0;
        while (i < text.length())
        {
            final char c = text.charAt(i);
            if (c == '⁦' || c == '⁧' || c == '⁨')
            {
                depth++;
                i++;
                continue;
            }
            if (c == '⁩')
            {
                depth = Math.max(0, depth - 1);
                i++;
                continue;
            }
            if (depth > 0)
            {
                i++;
                continue;
            }
            if (c == '%')
            {
                final Matcher place = PLACE.matcher(text);
                if (place.find(i) && place.start() == i)
                {
                    i = place.end();
                    continue;
                }
            }
            if (c == '\\' && i + 1 < text.length())
            {
                i += 2;
                continue;
            }
            // By code point: an emoji is two chars, and neither half is a letter.
            final int codePoint = text.codePointAt(i);
            final byte kind = Character.getDirectionality(codePoint);
            if (kind == Character.DIRECTIONALITY_LEFT_TO_RIGHT)
            {
                return true;
            }
            if (kind == Character.DIRECTIONALITY_RIGHT_TO_LEFT || kind == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC)
            {
                return false;
            }
            i += Character.charCount(codePoint);
        }
        return false;
    }

    /** tm.py's words of the wire on Android and every key the writers of the generator name. */
    private static Set<String> writtenKeys()
    {
        final Set<String> keys = new HashSet<>();
        final String tm = read(TM);
        final Matcher android = Pattern.compile("\"android\": \\{([^}]*)\\}").matcher(tm.substring(tm.indexOf("WIRE = {")));
        assertTrue(android.find());
        final Matcher quoted = Pattern.compile("\"(\\w+)\"").matcher(android.group(1));
        while (quoted.find())
        {
            keys.add(quoted.group(1));
        }
        assertTrue(keys.contains("chat_forwarded_from_format"));
        final Pattern named = Pattern.compile("R\\.(?:string|plurals|array)\\.(\\w+)");
        for (final String writer : writers())
        {
            final File f = new File(JAVA + writer);
            if (!f.isFile() && !new File("app/" + JAVA + writer).isFile())
            {
                continue;
            }
            final Matcher name = named.matcher(read(JAVA + writer));
            while (name.find())
            {
                keys.add(name.group(1));
            }
        }
        return keys;
    }

    /** WRITERS of the generator. */
    private static List<String> writers()
    {
        final String generator = read(GENERATOR);
        final String block = generator.substring(generator.indexOf("WRITERS = ("), generator.indexOf(")", generator.indexOf("WRITERS = (")));
        final Matcher file = Pattern.compile("\"(\\w+\\.java)\"").matcher(block);
        final List<String> out = new ArrayList<>();
        while (file.find())
        {
            out.add(file.group(1));
        }
        assertTrue(out.size() > 10);
        return out;
    }

    private static List<File> resFolders(final String res)
    {
        final List<File> out = new ArrayList<>();
        for (final String root : new String[]{"", "app/"})
        {
            final File[] dirs = new File(root + res).listFiles(File::isDirectory);
            if (dirs != null)
            {
                for (final File d : dirs)
                {
                    out.add(d);
                }
                return out;
            }
        }
        return out;
    }

    /** The strings, plurals and arrays of a folder, each as the texts of its items; a missing folder is empty. */
    private static Map<String, List<String>> items(final String folder, final boolean mayBeMissing)
    {
        final Map<String, List<String>> out = new LinkedHashMap<>();
        File dir = new File(folder);
        if (!dir.isDirectory())
        {
            dir = new File("app/" + folder);
        }
        final File[] files = dir.listFiles((d, n) -> n.endsWith(".xml"));
        if (files == null)
        {
            assertTrue(folder, mayBeMissing);
            return out;
        }
        for (final File xml : files)
        {
            try
            {
                final NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml)
                                                             .getDocumentElement().getChildNodes();
                for (int i = 0; i < nodes.getLength(); i++)
                {
                    final Node node = nodes.item(i);
                    if (!(node instanceof Element))
                    {
                        continue;
                    }
                    final Element element = (Element) node;
                    if ("false".equals(element.getAttribute("translatable")))
                    {
                        continue;
                    }
                    final List<String> texts = new ArrayList<>();
                    if ("string".equals(element.getTagName()))
                    {
                        texts.add(element.getTextContent());
                    }
                    else if ("plurals".equals(element.getTagName()) || "string-array".equals(element.getTagName()))
                    {
                        final NodeList children = element.getElementsByTagName("item");
                        for (int k = 0; k < children.getLength(); k++)
                        {
                            texts.add(children.item(k).getTextContent());
                        }
                    }
                    else
                    {
                        continue;
                    }
                    out.put(element.getAttribute("name"), texts);
                }
            }
            catch (Exception e)
            {
                throw new AssertionError("cannot read " + xml, e);
            }
        }
        return out;
    }
}
