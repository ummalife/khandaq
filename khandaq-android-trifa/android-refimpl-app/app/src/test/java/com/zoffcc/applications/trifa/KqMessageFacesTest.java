package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Spanned;
import android.text.TextPaint;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Font settings"): message text in the faces the profile chose per
 * script, drawn. Naskh is the app's own Noto Naskh Arabic, the very file of iOS and the desktop, not the system's
 * Arabic face (a maker's build has its own); "System" is the system's fallback. With the system's Latin the view takes
 * the system's face and the Arabic runs a span of the face chosen for Arabic. Unit tests have no app resources, so
 * KqType reads the fonts from res/font (KqType.fontFolder). KHANDAQ_SHOTS, when set, is the folder the pictures go to.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class KqMessageFacesTest
{
    private static final String ARABIC = "بِسْمِ اللَّهِ "
                                         + "الرَّحْمَنِ";
    private static final String LATIN = "Peace be upon you";

    private ProfileAppearanceTest.Row row;

    @Before
    public void setUp()
    {
        KqType.fontFolder = fonts();
        KqType.forget();
        ProfileAppearance.close();
        row = new ProfileAppearanceTest.Row(null);
        ProfileAppearance.open(row, null, false);
    }

    @After
    public void tearDown()
    {
        ProfileAppearance.close();
        KqType.forget();
        KqType.fontFolder = null;
    }

    @Test
    public void naskh_is_the_apps_own_face_and_system_is_the_systems() throws Exception
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final Typeface bundled = Typeface.createFromFile(new File(fonts(), "noto_naskh_arabic_regular.ttf"));
        final Bitmap own = drawn(bundled, ARABIC, "naskh-file");

        ProfileAppearance.chooseFaces(AppearanceDocument.FACE_PLEX, AppearanceDocument.FACE_NASKH);
        final Bitmap naskh = drawn(KqType.messageFace(context, KqType.REGULAR), ARABIC, "naskh-chosen");
        ProfileAppearance.chooseFaces(AppearanceDocument.FACE_PLEX, AppearanceDocument.FACE_SYSTEM);
        final Bitmap system = drawn(KqType.messageFace(context, KqType.REGULAR), ARABIC, "system-chosen");
        ProfileAppearance.chooseFaces(AppearanceDocument.FACE_PLEX, AppearanceDocument.FACE_PLEX);
        final Bitmap plex = drawn(KqType.messageFace(context, KqType.REGULAR), ARABIC, "plex-chosen");
        final Bitmap plexFile = drawn(Typeface.createFromFile(new File(fonts(), "ibm_plex_sans_arabic_regular.ttf")),
                                      ARABIC, "plex-file");

        assertTrue("ink", ink(own) > 500);
        assertEquals("Naskh draws as the app's file", 0, differing(own, naskh));
        assertEquals("Plex draws as Plex Sans Arabic", 0, differing(plexFile, plex));
        final int fromSystem = differing(own, system);
        assertTrue("System is not the app's Naskh: " + fromSystem + " of " + ink(own), fromSystem > ink(own) / 4);
        assertTrue(differing(own, plex) > ink(own) / 4);
    }

    @Test
    public void the_file_is_the_one_ios_and_the_desktop_carry() throws Exception
    {
        for (final String[] pair : new String[][]{{"noto_naskh_arabic_regular.ttf", "NotoNaskhArabic-Regular.ttf"},
                                                  {"noto_naskh_arabic_semibold.ttf", "NotoNaskhArabic-SemiBold.ttf"}})
        {
            final byte[] android = java.nio.file.Files.readAllBytes(new File(fonts(), pair[0]).toPath());
            for (final String other : new String[]{"khandaq-ios/Antidote/Fonts/", "khandaq-desktop/res/font/naskh/",
                                                   "design/system/fonts/naskh/"})
            {
                final File file = new File("../../../" + other + pair[1]);
                assertTrue(file.getPath(), file.isFile());
                assertTrue(pair[0] + " = " + other, java.util.Arrays.equals(
                        android, java.nio.file.Files.readAllBytes(file.toPath())));
            }
        }
    }

    @Test
    public void with_the_systems_latin_the_arabic_runs_take_the_face_chosen_for_arabic() throws Exception
    {
        final Context context = ApplicationProvider.getApplicationContext();
        ProfileAppearance.chooseFaces(AppearanceDocument.FACE_SYSTEM, AppearanceDocument.FACE_NASKH);
        assertNull("the view takes the system's face", KqType.messageFace(context, KqType.REGULAR));
        final String words = LATIN + " " + ARABIC;
        final CharSequence scripted = KqType.messageScripted(context, words, KqType.REGULAR);
        assertTrue(scripted instanceof Spanned);
        final AirAdapter.FaceSpan[] spans = ((Spanned) scripted).getSpans(0, words.length(), AirAdapter.FaceSpan.class);
        assertEquals(1, spans.length);
        assertEquals(LATIN.length() + 1, ((Spanned) scripted).getSpanStart(spans[0]));
        assertEquals(words.length(), ((Spanned) scripted).getSpanEnd(spans[0]));
        final TextPaint paint = new TextPaint();
        spans[0].updateDrawState(paint);
        assertNotNull(paint.getTypeface());
        assertEquals("the span is the app's Naskh", 0,
                     differing(drawn(Typeface.createFromFile(new File(fonts(), "noto_naskh_arabic_regular.ttf")),
                                     ARABIC, "naskh-file"), drawn(paint.getTypeface(), ARABIC, "naskh-span")));

        // Both the system's: no span, the system draws every script.
        ProfileAppearance.chooseFaces(AppearanceDocument.FACE_SYSTEM, AppearanceDocument.FACE_SYSTEM);
        final CharSequence plain = KqType.messageScripted(context, words, KqType.REGULAR);
        assertTrue(!(plain instanceof Spanned)
                   || ((Spanned) plain).getSpans(0, words.length(), AirAdapter.FaceSpan.class).length == 0);
        // Plex Latin: one cascade on Android 10 and later, no span.
        ProfileAppearance.chooseFaces(AppearanceDocument.FACE_PLEX, AppearanceDocument.FACE_NASKH);
        assertSame(words, KqType.messageScripted(context, words, KqType.REGULAR));
    }

    @Test
    public void names_and_quotes_keep_plex_whatever_message_text_takes()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final Typeface names = KqType.face(context, KqType.SEMIBOLD);
        ProfileAppearance.chooseFaces(AppearanceDocument.FACE_SYSTEM, AppearanceDocument.FACE_NASKH);
        assertSame(names, KqType.face(context, KqType.SEMIBOLD));
        assertTrue(KqType.messageFace(context, KqType.SEMIBOLD) != names);
        // A choice is built once: the same typeface for the same choice, so a bind lays nothing out again.
        assertSame(KqType.messageFace(context, KqType.REGULAR), KqType.messageFace(context, KqType.REGULAR));
        ProfileAppearance.chooseFaces(AppearanceDocument.FACE_PLEX, AppearanceDocument.FACE_NASKH);
        assertSame(KqType.messageFace(context, KqType.REGULAR), KqType.messageFace(context, KqType.REGULAR));
    }

    private static File fonts()
    {
        final File here = new File("src/main/res/font");
        return here.isDirectory() ? here : new File("app/src/main/res/font");
    }

    private static Bitmap drawn(final Typeface face, final String words, final String name) throws Exception
    {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(face);
        paint.setTextSize(48f);
        paint.setColor(Color.BLACK);
        final Bitmap bitmap = Bitmap.createBitmap(640, 96, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        canvas.drawText(words, 16f, 64f, paint);
        final String folder = System.getenv("KHANDAQ_SHOTS");
        if (folder != null && !folder.isEmpty())
        {
            final File file = new File(folder, "message-face-" + name + ".png");
            assertTrue(file.getParentFile().isDirectory() || file.getParentFile().mkdirs());
            try (FileOutputStream out = new FileOutputStream(file))
            {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
        }
        return bitmap;
    }

    private static int ink(final Bitmap picture)
    {
        int count = 0;
        for (int y = 0; y < picture.getHeight(); y++)
        {
            for (int x = 0; x < picture.getWidth(); x++)
            {
                count += picture.getPixel(x, y) != Color.WHITE ? 1 : 0;
            }
        }
        return count;
    }

    private static int differing(final Bitmap first, final Bitmap second)
    {
        int count = 0;
        for (int y = 0; y < first.getHeight(); y++)
        {
            for (int x = 0; x < first.getWidth(); x++)
            {
                count += first.getPixel(x, y) != second.getPixel(x, y) ? 1 : 0;
            }
        }
        return count;
    }
}
