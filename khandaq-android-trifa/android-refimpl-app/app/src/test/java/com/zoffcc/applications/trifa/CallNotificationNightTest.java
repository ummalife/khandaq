package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (05.12.2026): the custom notification of a call and of a group's audio (gas_status_bar, gas_status_bar_expanded)
 * reads in the light shade and the dark one. The system inflates it in its own process, under the phone's night mode, so
 * its words and its buttons take colors that have a night value of their own (values-night), never a color of one mode
 * or an attribute of our theme (KqPaletteTest). Its texts had no color, and the theme's dark gray stood on the dark
 * shade; its buttons, black glyphs, too.
 */
public class CallNotificationNightTest
{
    private static final String RES = "src/main/res/";
    private static final String[] LAYOUTS = {"gas_status_bar", "gas_status_bar_expanded"};
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    @Test
    public void every_word_and_button_of_the_call_notification_has_a_color_of_each_mode() throws Exception
    {
        for (final String layout : LAYOUTS)
        {
            final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            final Document xml = factory.newDocumentBuilder().parse(new File(RES + "layout/" + layout + ".xml"));
            final Element root = xml.getDocumentElement();
            final List<Element> shown = new ArrayList<>();
            collect(root, shown);
            int words = 0;
            int buttons = 0;
            for (final Element view : shown)
            {
                final String tag = view.getTagName();
                if (tag.equals("TextView") || tag.equals("Chronometer"))
                {
                    words++;
                    assertResolvesInBothModes(layout, view, "textColor");
                }
                else if (tag.equals("ImageButton") && !view.getAttributeNS(ANDROID, "id").endsWith("collapse"))
                {
                    buttons++;
                    assertResolvesInBothModes(layout, view, "tint");
                }
            }
            assertEquals(layout + ": the chronometer, the title and the line under it", 3, words);
            assertEquals(layout + ": the microphone and End", 2, buttons);
        }
    }

    @Test
    public void the_call_notification_names_no_color_of_one_mode() throws Exception
    {
        for (final String layout : LAYOUTS)
        {
            final String text = new String(Files.readAllBytes(new File(RES + "layout/" + layout + ".xml").toPath()),
                                           StandardCharsets.UTF_8);
            assertFalse(layout + " has a color written out", Pattern.compile("=\"#[0-9A-Fa-f]{3,8}\"").matcher(text).find());
            assertFalse(layout + " names a color of the platform", text.contains("@android:color/"));
            assertFalse(layout + " names an attribute", text.contains("?attr/"));
        }
    }

    private static void assertResolvesInBothModes(final String layout, final Element view, final String attribute)
    {
        final String id = view.getAttributeNS(ANDROID, "id");
        final String value = view.getAttributeNS(ANDROID, attribute);
        final Matcher color = Pattern.compile("@color/(\\w+)").matcher(value);
        assertTrue(layout + " " + id + " has no " + attribute + " of a color resource: " + value, color.matches());
        final String name = color.group(1);
        assertTrue(layout + " " + id + ": " + name + " has no day value", defined("values", name));
        assertTrue(layout + " " + id + ": " + name + " has no night value", defined("values-night", name));
    }

    /** Whether a values folder defines the color name. */
    private static boolean defined(final String folder, final String name)
    {
        final File[] files = new File(RES + folder).listFiles((dir, file) -> file.endsWith(".xml"));
        for (final File file : files == null ? new File[0] : files)
        {
            try
            {
                final String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                if (text.contains("<color name=\"" + name + "\">"))
                {
                    return true;
                }
            }
            catch (final Exception e)
            {
                throw new AssertionError(file.getPath(), e);
            }
        }
        return false;
    }

    private static void collect(final Element element, final List<Element> into)
    {
        into.add(element);
        final NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++)
        {
            if (children.item(i) instanceof Element)
            {
                collect((Element) children.item(i), into);
            }
        }
    }
}
