package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.WakeAddress;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * KHANDAQ (NOT-03, docs/WAKE.md A4): what the vectors leave to each port. Java's String.split drops empty strings at
 * the end, where the reference (tools/wake/build_wake_vectors.py, read_address) keeps them: an address ending in "&",
 * or with nothing after its "?", has an empty pair and is refused.
 */
public class WakeAddressTest
{
    private static final String ROUTE = "https://push.khandaq.org/wake?r=0123456789abcdef0123456789abcdef";

    private static String refusal(final String text)
    {
        return WakeAddress.read(text.getBytes(StandardCharsets.UTF_8)).refusal;
    }

    @Test
    public void an_empty_pair_at_the_end_or_an_empty_query_is_refused()
    {
        assertEquals("", refusal(ROUTE));
        assertEquals("query", refusal(ROUTE + "&"));
        assertEquals("query", refusal(ROUTE + "&&"));
        assertEquals("query", refusal("https://push.khandaq.org/wake?"));
        assertEquals("query", refusal("https://push.khandaq.org/toxfcm/fcm.php?"));
        assertNull(WakeAddress.of(ROUTE + "&"));
    }
}
