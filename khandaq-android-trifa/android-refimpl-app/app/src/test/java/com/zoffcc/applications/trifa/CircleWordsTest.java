package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 26): the words of circles (docs/VIDEO-MESSAGES.md section 8) in English, Russian, Arabic and Chinese,
 * read from the contract's own table and from the app's strings, never from a copy. A reply quotes a circle by its
 * kind in any of those languages (ReplyHeads).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CircleWordsTest
{
    private static final String CONTRACT = "../../../docs/VIDEO-MESSAGES.md";
    private static final String[] LOCALES = {"values", "values-ru", "values-ar", "values-zh-rCN"};
    /** The app's strings by the contract's English words; %1 and %2 are %1$s and %2$s. */
    private static final Map<String, String> NAMES = new LinkedHashMap<>();

    static
    {
        NAMES.put("circle_kind", "Video message");
        NAMES.put("circle_list_format", "Video message, %1");
        NAMES.put("circle_record_video", "Record a video message");
        NAMES.put("circle_record_voice", "Record a voice message");
        NAMES.put("circle_switch_to_video", "Switch to video messages");
        NAMES.put("circle_switch_to_voice", "Switch to voice messages");
        NAMES.put("circle_slide_to_cancel", "Slide to cancel");
        NAMES.put("circle_switch_camera", "Switch camera");
        NAMES.put("circle_stop", "Stop");
        NAMES.put("circle_needs_access",
                  "Khandaq needs the camera and the microphone to record a video message.");
        NAMES.put("circle_failed", "The video message could not be recorded.");
        NAMES.put("circle_spoken_from_format", "Video message, %1, from %2");
        NAMES.put("circle_not_played", "Not played yet");
        // KHANDAQ (task 43, SET-16): Settings > Chats on the phones.
        NAMES.put("circle_mirror_setting", "Mirror video messages");
        NAMES.put("circle_mirror_setting_note", "Video messages from the front camera are sent mirrored, as you see "
                                                + "yourself while recording. Writing behind you then reads backwards.");
    }

    /** The rows of section 8: the English words, then Russian, Arabic and Chinese. */
    private static Map<String, String[]> table() throws Exception
    {
        final List<String> lines = Files.readAllLines(new File(CONTRACT).toPath(), StandardCharsets.UTF_8);
        final Map<String, String[]> rows = new LinkedHashMap<>();
        boolean in = false;
        for (final String line : lines)
        {
            if (line.startsWith("## 8."))
            {
                in = true;
                continue;
            }
            if (in && line.startsWith("## "))
            {
                break;
            }
            if (!in || !line.startsWith("|") || line.startsWith("|---") || line.startsWith("| Where"))
            {
                continue;
            }
            final String[] cells = line.split("\\|", -1);
            // "", where, English, Russian, Arabic, Chinese, ""
            if (cells.length < 7)
            {
                continue;
            }
            rows.put(cells[2].trim(), new String[]{cells[2].trim(), cells[3].trim(), cells[4].trim(),
                                                   cells[5].trim()});
        }
        return rows;
    }

    @Test
    public void every_word_of_section_8_is_the_apps_in_four_languages() throws Exception
    {
        final Map<String, String[]> table = table();
        assertEquals("the contract's table has its 15 rows", 15, table.size());
        for (final Map.Entry<String, String> name : NAMES.entrySet())
        {
            final String[] row = table.get(name.getValue());
            assertNotNull("in the contract: " + name.getValue(), row);
            for (int i = 0; i < LOCALES.length; i++)
            {
                final String app = string(LOCALES[i], name.getKey()).replace("%1$s", "%1").replace("%2$s", "%2");
                assertEquals(LOCALES[i] + " " + name.getKey(), row[i], app);
            }
        }
    }

    @Test
    public void the_play_action_has_its_word_in_four_languages() throws Exception
    {
        // The app had no "Play" before (a voice note says Listen): the screen reader's action on a circle.
        assertEquals("Play", string("values", "circle_play"));
        for (final String locale : LOCALES)
        {
            assertFalse(locale, string(locale, "circle_play").trim().isEmpty());
        }
    }

    @Test
    public void no_long_dash_and_no_ellipsis_in_the_words() throws Exception
    {
        for (final String locale : LOCALES)
        {
            final String all = new String(Files.readAllBytes(new File("src/main/res/" + locale
                                                                      + "/strings_circles.xml").toPath()),
                                          StandardCharsets.UTF_8);
            assertFalse(locale, all.contains("—") || all.contains("–") || all.contains("…"));
        }
    }

    @Test
    public void a_reply_quotes_a_circle_by_its_kind_in_every_language() throws Exception
    {
        final Map<String, String[]> table = table();
        for (final String kind : table.get("Video message"))
        {
            assertTrue(kind, ReplyHeads.isCircleLabel(kind));
            assertTrue(kind, ReplyHeads.isFileLabel(kind));
        }
        assertFalse(ReplyHeads.isCircleLabel("Video"));
        assertFalse(ReplyHeads.isCircleLabel("Voice message"));
    }

    static String string(final String locale, final String name) throws Exception
    {
        final Document strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                new File("src/main/res/" + locale + "/strings_circles.xml"));
        final NodeList all = strings.getElementsByTagName("string");
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element one = (Element) all.item(i);
            if (name.equals(one.getAttribute("name")))
            {
                return one.getTextContent().replace("\\'", "'");
            }
        }
        throw new AssertionError(locale + " has no " + name);
    }
}
