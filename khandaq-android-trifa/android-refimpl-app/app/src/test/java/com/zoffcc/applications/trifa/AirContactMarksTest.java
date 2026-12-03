package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AirContactMarksTest
{
    private static final String KEY = "7F3A91C05D2E7F3A91C05D2E7F3A91C05D2E7F3A91C05D2E7F3A91C05D2E7F3A";

    @Test
    public void hashed_key_is_sixteen_bytes_of_sha256_over_the_upper_cased_key()
    {
        // printf '%s' KEY | shasum -a 256, first 32 hex digits: the same vector as AirLocalStore.hashedKey.
        assertEquals("dd24469a8c76b2264024337d32c7f9cf", AirContactMarks.hashedKey(KEY));
        assertEquals("dd24469a8c76b2264024337d32c7f9cf", AirContactMarks.hashedKey(KEY.toLowerCase(java.util.Locale.ROOT)));
        assertEquals("dd24469a8c76b2264024337d32c7f9cf", AirContactMarks.hashedKey(" " + KEY + "\n"));
        assertEquals("99d27dd0ecd916c2cb99316110328514",
                     AirContactMarks.hashedKey("0000000000000000000000000000000000000000000000000000000000000abc"));
        assertEquals("", AirContactMarks.hashedKey(""));
        assertEquals("", AirContactMarks.hashedKey(null));
    }

    @Test
    public void verifying_and_taking_it_back()
    {
        final Map<String, AirContactMarks.Contact> verified =
                AirContactMarks.withVerified(new HashMap<String, AirContactMarks.Contact>(), "k", 99L);
        assertEquals(99L, verified.get("k").verifiedMs);
        // Taken back: the contact has no mark left, and goes.
        assertFalse(AirContactMarks.withVerified(verified, "k", 0L).containsKey("k"));
        // The others stay.
        final Map<String, AirContactMarks.Contact> two = AirContactMarks.withVerified(verified, "j", 5L);
        assertEquals(99L, AirContactMarks.withVerified(two, "j", 0L).get("k").verifiedMs);
    }

    @Test
    public void encode_and_decode_round_trip_and_survive_damage()
    {
        final Map<String, AirContactMarks.Contact> marks = new HashMap<>();
        marks.put("a", new AirContactMarks.Contact(12L));
        marks.put("b", new AirContactMarks.Contact(77L));

        final String json = AirContactMarks.encode(marks);
        assertEquals("{\"a\":{\"verified_ms\":12},\"b\":{\"verified_ms\":77}}", json);
        final Map<String, AirContactMarks.Contact> back = AirContactMarks.decode(json);
        assertEquals(2, back.size());
        assertEquals(12L, back.get("a").verifiedMs);
        assertEquals(77L, back.get("b").verifiedMs);
        assertEquals(json, AirContactMarks.encode(back));

        assertTrue(AirContactMarks.decode(null).isEmpty());
        assertTrue(AirContactMarks.decode("").isEmpty());
        assertTrue(AirContactMarks.decode("not json").isEmpty());
        assertTrue(AirContactMarks.decode("[1,2]").isEmpty());
        // A value of an older version: its hours are read past; a contact with nothing else is not kept.
        final Map<String, AirContactMarks.Contact> partly = AirContactMarks.decode(
                "{\"a\":{\"hours\":[1,\"x\",3]},\"b\":5,\"c\":{\"hours\":[]},\"d\":{\"verified_ms\":\"y\",\"hours\":[4]},"
                + "\"e\":{\"hours\":[4],\"verified_ms\":6}}");
        assertFalse(partly.containsKey("a"));
        assertFalse(partly.containsKey("b"));
        assertFalse(partly.containsKey("c"));
        assertFalse(partly.containsKey("d"));
        assertEquals(6L, partly.get("e").verifiedMs);
        assertEquals("{\"e\":{\"verified_ms\":6}}", AirContactMarks.encode(partly));
    }
}
