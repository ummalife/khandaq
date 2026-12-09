package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (09.12.2026, the 0.2.104 smoke): the hint of the empty ID field of New contact is a sentence of the
 * interface, in the body face (since 3b) and in the direction of the interface; only the ID typed or pasted in is
 * mono and runs left to right. The field was laid out left to right in every state, so a right-to-left hint with
 * Latin in it ("ID", "A", "F") stood at the left edge with its words out of order. Pinned on the source: unit tests
 * have no app resources to build the screen with (the emulator shots are the check of the drawing).
 */
public class AirNewContactHintTest
{
    private static final String ACTIVITY =
            "src/main/java/com/zoffcc/applications/trifa/AirNewContactActivity.java";

    @Test
    public void the_hint_follows_the_interface_and_the_id_runs_left_to_right()
    {
        final String face = method(read(ACTIVITY), "private void applyIdFieldFace(final CharSequence text)");
        assertTrue(face.contains("final boolean mono = text != null && text.length() > 0;"));
        assertTrue(face.contains("mono ? R.style.TextAppearance_KQ_MonoEntry"));
        assertTrue(face.contains(": R.style.TextAppearance_KQ_Body"));
        assertTrue(face.contains(
                "idField.setTextDirection(mono ? View.TEXT_DIRECTION_LTR : View.TEXT_DIRECTION_LOCALE);"));
    }

    @Test
    public void the_field_takes_its_direction_only_from_what_it_holds()
    {
        final String form = method(read(ACTIVITY), "private void buildForm()");
        // One direction for every state would lay the hint out as the ID.
        assertFalse(form.contains("idField.setTextDirection("));
        final int start = form.indexOf("idField.setTextAlignment(View.TEXT_ALIGNMENT_TEXT_START);");
        final int face = form.indexOf("applyIdFieldFace(idField.getText());");
        assertTrue(start > 0);
        assertTrue(face > start);
        // Typing, pasting and Clear go through the watcher, which sets the face and the direction again.
        assertEquals(face, form.lastIndexOf("applyIdFieldFace(idField.getText());"));
        assertTrue(form.indexOf("applyIdFieldFace(editable);", face) > face);
    }

    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String path)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + path);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(path + ": " + e);
                }
            }
        }
        throw new AssertionError(path + " not found from " + new File("").getAbsolutePath());
    }
}
