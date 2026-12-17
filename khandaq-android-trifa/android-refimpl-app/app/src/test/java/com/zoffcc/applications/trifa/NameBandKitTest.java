package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C02): the band that says your name breaks the rules of names (docs/NAMES.md §3.5) takes the
 * look of the kit's band (.netstrip): the sunken ground with the hairline under it, the pencil glyph in ink-2 before
 * the words, 10 over and under them, Fix as a link in the action colour; its cross and what it does stay.
 */
public class NameBandKitTest
{
    @Test
    public void the_band_is_the_kits_strip()
    {
        final String band = ChatPinsTest.read("src/main/res/layout/air_name_legacy_band.xml");
        assertTrue(band.contains("android:background=\"@drawable/air_bg_strip\""));
        assertTrue(band.contains("android:src=\"@drawable/kq_ic_pencil\""));
        assertTrue(band.contains("android:paddingTop=\"@dimen/kq_space_10\""));
        final int fix = band.indexOf("android:id=\"@+id/air_name_legacy_fix\"");
        assertTrue(band.substring(fix, band.indexOf("/>", fix)).contains("android:textColor=\"?attr/kqAccent\""));
        assertTrue(band.contains("android:id=\"@+id/air_name_legacy_close\""));
        final String strip = ChatPinsTest.read("src/main/res/drawable/air_bg_strip.xml");
        assertTrue(strip.contains("?attr/kqLine"));
        assertTrue(strip.contains("<item android:bottom=\"@dimen/kq_stroke_hairline\">"));
        assertTrue(strip.contains("?attr/kqSunken"));
    }
}
