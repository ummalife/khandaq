package com.zoffcc.applications.trifa;

import android.content.Context;
import android.text.Layout;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

import javax.xml.parsers.DocumentBuilderFactory;

import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #62): a contact's status is read whole in the dossier, the only screen that shows it. It stood in
 * the narrow column beside "Rename", cut after two lines with an ellipsis, so a status of several lines could not be
 * read anywhere. The view now wraps it without a line limit; the head keeps its tile, name and "Rename", and the
 * dossier scrolls once it is taller than the screen. The status is laid out for real here (native graphics) with the
 * line attributes air_dossier.xml gives it, since the app's own resources are not loaded in the unit tests.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirDossierStatusTest
{
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";
    private static final String STATUS_ID = "@+id/air_dossier_status";
    /** About the column beside the tile and a Russian "Rename" on a 360dp phone, at 1dp to 1px. */
    private static final int COLUMN_PX = 150;
    private static final int CAPTION_PX = 12;
    /** Three written lines, the last one longer than the column. */
    private static final String STATUS = "Away until Monday\nWrite here, I answer in the evening\n"
                                         + "Calls only after Isha, and voice notes are welcome at any time of the day";

    @Test
    public void the_status_view_has_no_line_limit() throws Exception
    {
        final Element status = statusElement();
        for (final String limit : new String[]{"maxLines", "lines", "singleLine", "ellipsize", "maxHeight",
                                               "maxLength"})
        {
            assertFalse(limit, status.hasAttributeNS(ANDROID, limit));
        }
    }

    @Test
    public void a_status_of_several_lines_is_laid_out_whole_in_the_column() throws Exception
    {
        final TextView view = asDeclared(statusElement());
        view.setText(STATUS);
        view.measure(View.MeasureSpec.makeMeasureSpec(COLUMN_PX, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, COLUMN_PX, view.getMeasuredHeight());

        final Layout layout = view.getLayout();
        assertNotNull(layout);
        // Three written lines, and the long one wraps: more than the two the view stopped at.
        assertTrue(String.valueOf(layout.getLineCount()), layout.getLineCount() > 3);
        for (int line = 0; line < layout.getLineCount(); line++)
        {
            assertEquals("line " + line, 0, layout.getEllipsisCount(line));
        }
        assertEquals(STATUS.length(), layout.getLineEnd(layout.getLineCount() - 1));
        // Every line is inside the view, none below its bottom edge.
        assertTrue(view.getMeasuredHeight() >= layout.getLineBottom(layout.getLineCount() - 1));
    }

    @Test
    public void the_dossier_shows_the_status_it_is_given_without_a_limit_of_its_own() throws IOException
    {
        final String dossier = bare(AntispamOnRequestTest.code(read("java/com/zoffcc/applications/trifa/AirDossier.java")));
        assertTrue(dossier.contains("status.setText(content.statusLines);"));
        for (final String limit : new String[]{"status.setMaxLines(", "status.setLines(", "status.setSingleLine(",
                                               "status.setEllipsize(", "status.setMaxHeight(", "status.setFilters("})
        {
            assertFalse(limit, dossier.contains(limit));
        }
    }

    /** A view with the line attributes the layout gives the status, at the size of a caption. */
    private static TextView asDeclared(final Element declared)
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, CAPTION_PX);
        view.setIncludeFontPadding(false);
        view.setPadding(0, 0, 0, 0);
        if (declared.hasAttributeNS(ANDROID, "maxLines"))
        {
            view.setMaxLines(Integer.parseInt(declared.getAttributeNS(ANDROID, "maxLines")));
        }
        if (declared.hasAttributeNS(ANDROID, "lines"))
        {
            view.setLines(Integer.parseInt(declared.getAttributeNS(ANDROID, "lines")));
        }
        if ("true".equals(declared.getAttributeNS(ANDROID, "singleLine")))
        {
            view.setSingleLine(true);
        }
        if (declared.hasAttributeNS(ANDROID, "ellipsize"))
        {
            view.setEllipsize(TextUtils.TruncateAt.valueOf(
                    declared.getAttributeNS(ANDROID, "ellipsize").toUpperCase(Locale.ROOT)));
        }
        return view;
    }

    private static Element statusElement() throws Exception
    {
        final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        final NodeList views = factory.newDocumentBuilder().parse(file("res/layout/air_dossier.xml"))
                                      .getElementsByTagName("TextView");
        Element found = null;
        for (int i = 0; i < views.getLength(); i++)
        {
            final Element view = (Element) views.item(i);
            if (STATUS_ID.equals(view.getAttributeNS(ANDROID, "id")))
            {
                assertTrue("one status view", found == null);
                found = view;
            }
        }
        assertNotNull(STATUS_ID, found);
        return found;
    }

    private static String read(final String name) throws IOException
    {
        return new String(Files.readAllBytes(file(name).toPath()), StandardCharsets.UTF_8);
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

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }
}
