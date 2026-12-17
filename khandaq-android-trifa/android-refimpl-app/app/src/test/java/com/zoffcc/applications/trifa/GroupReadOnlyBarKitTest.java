package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C06-group; the read-only bar has no mockup of its own): the bar that stands in the composer's
 * place for whoever may only read takes the composer's own surface and no rule over it, as the kit draws none over
 * the composer; its ask is the base button.
 */
public class GroupReadOnlyBarKitTest
{
    @Test
    public void the_bar_stands_on_the_composers_surface_without_a_rule() throws IOException
    {
        final String layout = new String(Files.readAllBytes(
                Paths.get("src/main/res/layout/activity_group_message_list.xml")), StandardCharsets.UTF_8);
        final int start = layout.indexOf("android:id=\"@+id/air_group_read_only\"");
        assertTrue(start > 0);
        final String bar = layout.substring(start, layout.indexOf("android:id=\"@+id/air_group_read_only_text\"", start));
        assertTrue(bar.contains("android:background=\"@drawable/air_bg_composer\""));
        assertFalse("no rule over it", bar.contains("kq_stroke_hairline"));
        final String ask = layout.substring(layout.indexOf("android:id=\"@+id/air_group_ask\""));
        assertTrue(ask.substring(0, ask.indexOf("/>")).contains("style=\"@style/Widget.KQ.Air.Button\""));
    }
}
