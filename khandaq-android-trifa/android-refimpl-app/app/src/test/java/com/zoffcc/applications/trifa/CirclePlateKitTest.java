package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C05; a circle has no mockup of its own): only the colours of the new roles change on a video
 * message: its time stands on the plate of the media, white, as the length of a video in an album does; the ring and
 * the dot stay in the accent, the disc sunken.
 */
public class CirclePlateKitTest
{
    @Test
    public void the_time_of_a_circle_stands_on_the_media_plate() throws IOException
    {
        final String tile = new String(Files.readAllBytes(
                Paths.get("src/main/java/com/zoffcc/applications/trifa/CircleTileView.java")), StandardCharsets.UTF_8)
                .replaceAll("\\s+", "");
        final int start = tile.indexOf("voidrestyle()");
        final String restyle = tile.substring(start, tile.indexOf("voidsetSideListener(", start));
        assertTrue(restyle.contains("plate.setBackgroundResource(R.drawable.air_bg_media_plate);"));
        assertTrue(restyle.contains("plate.setTextColor(AirUi.color(c,R.color.kq_fixed_white));"));
        assertFalse(restyle.contains("air_bg_service_plate"));
        assertTrue(restyle.contains("ring.setColor(AirUi.color(c,R.color.kq_accent));"));
        assertTrue(restyle.contains("face.setBackgroundColor(AirUi.color(c,R.color.kq_sunken));"));
    }
}
