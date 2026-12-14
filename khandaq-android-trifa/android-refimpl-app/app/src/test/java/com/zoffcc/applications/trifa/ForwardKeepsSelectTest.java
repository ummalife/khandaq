package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (14.12.2026, inbox #168, docs/DESIGN-forward-multi.md 9): Forward of the Select bar leaves the selection as it
 * is while the chats are chosen: the picker left by Cancel, Back or a tap outside gives it back, and only Send ends it.
 * The bar ended the selection before the picker opened, and the choice was lost. The JVM tests have no app resources
 * to show the picker's sheet: the order is read off the code, the emulator shows the rest.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForwardKeepsSelectTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_select_bar_hands_its_end_to_the_picker_and_ends_nothing_before()
    {
        final String act = bare(between(code("ToolbarActionMode.java"), "case R.id.action_forward:", "case R.id.action_reply:"));
        assertTrue(act, act.contains("AirForwardPicker.forward(context,forwarded,end);"));
        assertFalse("the selection ends before the picker: " + act, act.contains("end.run();"));
    }

    @Test
    public void the_picker_runs_the_end_after_send_alone()
    {
        final String open = bare(between(code("AirForwardPicker.java"),
                                          "static void open(final Context context, final AirForwardSend.Source source, "
                                          + "@Nullable final Runnable sent)", "static void pick("));
        final int send = open.indexOf("AirForwardSend.send(context,source,chats,comment);");
        final int sent = open.indexOf("sent.run();");
        assertTrue(open, send >= 0 && sent > send);
        // Nothing runs it when the sheet is left: no listener of Cancel is given.
        assertTrue(open, open.contains("},null);"));
    }

    @Test
    public void nothing_to_forward_ends_nothing()
    {
        final AtomicInteger ended = new AtomicInteger();
        AirForwardPicker.forward(RuntimeEnvironment.getApplication(), null, ended::incrementAndGet);
        AirForwardPicker.open(RuntimeEnvironment.getApplication(), null, ended::incrementAndGet);
        assertEquals(0, ended.get());
    }

    // ---- the code ----

    private static String code(final String name)
    {
        try
        {
            return new String(Files.readAllBytes(new File(JAVA + name).toPath()), StandardCharsets.UTF_8);
        }
        catch (Exception e)
        {
            throw new AssertionError("no " + name, e);
        }
    }

    private static String between(final String text, final String from, final String to)
    {
        final int start = text.indexOf(from);
        assertTrue("no " + from, start >= 0);
        final int end = text.indexOf(to, start + from.length());
        assertTrue("no " + to + " after " + from, end > start);
        return text.substring(start, end);
    }

    private static String bare(final String text)
    {
        return text.replaceAll("//[^\n]*", "").replaceAll("\\s+", "");
    }
}
