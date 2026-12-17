package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.graphics.Typeface;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (parity APP-05, design/DESIGN.md "Appearance", the font cascade): people's words in the chat list (a chat's
 * name and preview, a message found, the names and the message of a request) take the faces of the cascade by script,
 * as the names and message text of a conversation do (KqType). Their type styles hold one font file each, which gave
 * Arabic in an English interface, and Cyrillic in an Arabic one, to the system's face. Unit tests have no app
 * resources: KqType reads the fonts from res/font.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ListPeopleFacesTest
{
    private Context context;

    @Before
    public void setUp()
    {
        final File here = new File("src/main/res/font");
        KqType.fontFolder = here.isDirectory() ? here : new File("app/src/main/res/font");
        KqType.forget();
        context = ApplicationProvider.getApplicationContext();
    }

    @After
    public void tearDown()
    {
        KqType.forget();
        KqType.fontFolder = null;
    }

    @Test
    public void a_view_of_peoples_words_takes_the_cascade()
    {
        final Typeface names = KqType.face(context, KqType.SEMIBOLD);
        assertNotNull(names);
        final TextView name = new TextView(context);
        AirAdapter.peopleFace(name, KqType.SEMIBOLD);
        assertSame(names, name.getTypeface());
        final TextView preview = new TextView(context);
        AirAdapter.peopleFace(preview, KqType.REGULAR);
        assertSame(KqType.face(context, KqType.REGULAR), preview.getTypeface());
        // Android 10 and later lay the runs out by the fallback of the face: the words themselves stay as they are.
        assertEquals("Амина أمينة Amina", AirAdapter.peopleWords(context, "Амина أمينة Amina", KqType.SEMIBOLD)
                                                       .toString());
        assertEquals("", AirAdapter.peopleWords(context, null, KqType.REGULAR).toString());
        AirAdapter.peopleFace(null, KqType.REGULAR);
    }

    @Test
    public void the_list_puts_the_cascade_on_every_view_of_peoples_words()
    {
        final String adapter = java("AirAdapter.java");
        assertTrue(adapter.contains("peopleFace(name, KqType.SEMIBOLD); peopleFace(preview, KqType.REGULAR);"));
        assertTrue(adapter.contains("name.setText(peopleWords(context, next.title, KqType.SEMIBOLD));"));
        // Redesign v2 (C02): the preview's line has its sender and its glyph drawn; its words keep the cascade.
        assertTrue(adapter.contains("preview.setText(AirRowPreview.line(context, next));"));
        assertTrue(java("AirRowPreview.java").contains(
                "line.append(AirAdapter.peopleWords(context, entry.preview, KqType.REGULAR));"));
        assertTrue(adapter.contains("peopleFace(title, KqType.SEMIBOLD); peopleFace(snippet, KqType.REGULAR);"));
        assertTrue(adapter.contains("title.setText(peopleWords(context, next.title, KqType.SEMIBOLD));"));
        // A request's line takes its style first, then the cascade, as the style would put its own face back.
        for (final String bind : new String[]{"void bind(final AirModel.Request next)", "private void bindGroupContact(",
                                              "private void bindInvite("})
        {
            final String code = body(adapter, bind);
            final int style = code.indexOf("TextViewCompat.setTextAppearance(message,");
            final int face = code.indexOf("peopleFace(message, KqType.");
            assertTrue(bind, style >= 0 && face > style);
            assertTrue(bind, code.contains("message.setText(peopleWords(context, next."));
        }
    }
}
