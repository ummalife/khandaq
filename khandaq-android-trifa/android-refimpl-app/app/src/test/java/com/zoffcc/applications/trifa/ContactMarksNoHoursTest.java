package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19A, MSG-22, PWR-02): this phone keeps no history of the hours a contact was online. AirContactMarks
 * keeps only when a key was verified; the hours a profile stored before are read past and gone at the next write,
 * and nothing records presence any more: no five-minute pass of the service loop over every contact, no note on each
 * connection change, no "online since".
 */
public class ContactMarksNoHoursTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String KEY = "0123456789abcdef0123456789abcdef";

    @Test
    public void stored_hours_are_read_past_and_not_written_again()
    {
        final String stored = "{\"" + KEY + "\":{\"hours\":[1764763200,1764766800],\"verified_ms\":1764700000000}}";
        final Map<String, AirContactMarks.Contact> read = AirContactMarks.decode(stored);
        assertEquals(1, read.size());
        assertEquals(1764700000000L, read.get(KEY).verifiedMs);
        assertEquals("{\"" + KEY + "\":{\"verified_ms\":1764700000000}}", AirContactMarks.encode(read));
    }

    @Test
    public void a_contact_with_only_hours_stored_is_not_kept()
    {
        final String stored = "{\"" + KEY + "\":{\"hours\":[1764763200]}}";
        assertTrue(AirContactMarks.decode(stored).isEmpty());
    }

    @Test
    public void nothing_records_presence()
    {
        final String marks = ChatPinsTest.read(JAVA + "AirContactMarks.java");
        assertFalse(marks.contains("ONLINE_SINCE"));
        assertFalse(marks.contains("static void tick("));
        assertFalse(marks.contains("static void noteOnline("));
        assertFalse(marks.contains("static void onConnectionChanged("));
        assertFalse(marks.contains("FIELD_HOURS"));
        assertFalse(marks.contains("static Set<Long> hours("));
        assertTrue(marks.contains("static long verifiedMs("));
        assertTrue(marks.contains("static boolean setVerified("));
        assertTrue(marks.contains("static void forget("));

        assertFalse(ChatPinsTest.read(JAVA + "TrifaToxService.java").contains("AirContactMarks."));
        assertFalse(ChatPinsTest.read(JAVA + "MainActivity.java").contains("AirContactMarks."));
    }
}
