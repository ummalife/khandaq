package com.zoffcc.applications.trifa;

import android.widget.ScrollView;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (QA, 20.12.2026, the regression pass before 0.2.115): with a PIN typed on a hardware keyboard, the page of
 * the recovery key stood under a grey veil, on Android 11 and 13 alike. The keys of the PIN held the focus; they went
 * as the key came, the focus fell to the scroll of the page (air_screen_scroll), and Android drew its focus highlight
 * over the whole of it, about 7% of black over the ground, the card and the tile. The scroll of every Air screen has
 * no focus highlight now.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirScreenFocusHighlightTest
{
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    @Test
    public void the_scroll_of_an_air_screen_draws_no_focus_highlight_over_the_page() throws Exception
    {
        final String declared = scrollElement().getAttributeNS(ANDROID, "defaultFocusHighlightEnabled");
        assertEquals("false", declared);

        // A scroll takes the focus where nothing in it can, so the page itself is what Android would highlight.
        final ScrollView scroll = new ScrollView(ApplicationProvider.getApplicationContext());
        assertTrue(scroll.isFocusable());
        assertTrue(scroll.getDefaultFocusHighlightEnabled());
        scroll.setDefaultFocusHighlightEnabled(Boolean.parseBoolean(declared));
        assertFalse(scroll.getDefaultFocusHighlightEnabled());
    }

    private static Element scrollElement() throws Exception
    {
        final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        final NodeList views = factory.newDocumentBuilder().parse(file("res/layout/air_screen.xml"))
                                      .getElementsByTagName("ScrollView");
        Element found = null;
        for (int i = 0; i < views.getLength(); i++)
        {
            final Element view = (Element) views.item(i);
            if ("@+id/air_screen_scroll".equals(view.getAttributeNS(ANDROID, "id")))
            {
                assertTrue("one scroll", found == null);
                found = view;
            }
        }
        assertNotNull("air_screen_scroll", found);
        return found;
    }

    private static File file(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + "src/main/" + name);
            if (f.isFile())
            {
                return f;
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
