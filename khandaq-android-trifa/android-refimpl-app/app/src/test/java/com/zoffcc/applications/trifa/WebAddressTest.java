package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (links in the words, 0.2.99): where a web address in the words of a message ends (WebAddress, docs/LINKS.md
 * section 16) against the shared vectors (tools/links/url_end_vectors.json). What the bubble shows and opens:
 * LinkTapTest.
 */
public class WebAddressTest
{
    @Test
    public void every_case_of_the_shared_vectors() throws Exception
    {
        final List<String> failures = new ArrayList<>();
        for (final JsonElement e : WebAddressVectors.cases())
        {
            final JsonObject c = e.getAsJsonObject();
            final List<String> expected = WebAddressVectors.links(c);
            final List<String> found = found(c.get("text").getAsString());
            if (!expected.equals(found))
            {
                failures.add(c.get("id").getAsString() + ": " + expected + " but was " + found);
            }
        }
        assertEquals(Collections.emptyList(), failures);
    }

    @Test
    public void the_signs_an_address_does_not_end_in_are_the_contracts() throws Exception
    {
        assertEquals(WebAddressVectors.doc().get("ending").getAsString(), WebAddress.ENDING);
    }

    @Test
    public void an_address_ends_at_the_same_place_whatever_it_starts_with()
    {
        // The view of a caption links a bare domain too; its end is found by the same rule.
        final String bare = "see example.com/Halal_(food)!";
        assertEquals("example.com/Halal_(food)", bare.substring(4, WebAddress.endOf(bare, 4)));
        // A caption shows this one as part of the address.
        final String shown = "example.com/page،";
        assertEquals("example.com/page", shown.substring(0, WebAddress.endOf(shown, 0)));
        assertEquals(0, WebAddress.endOf("!?", 0));
        assertEquals(2, WebAddress.endOf("ab", 2));
    }

    @Test
    public void nothing_but_signs_takes_no_time()
    {
        // A text of brackets alone: each one is looked at a set number of times.
        final StringBuilder brackets = new StringBuilder("https://example.com/");
        for (int i = 0; i < 100_000; i++)
        {
            brackets.append(')');
        }
        final long start = System.nanoTime();
        assertEquals(Collections.singletonList("https://example.com/"), found(brackets.toString()));
        assertTrue("took " + (System.nanoTime() - start) / 1_000_000L + " ms",
                   System.nanoTime() - start < 2_000_000_000L);
    }

    private static List<String> found(final String text)
    {
        final List<String> found = new ArrayList<>();
        for (final int[] address : WebAddress.find(text))
        {
            found.add(text.substring(address[0], address[1]));
        }
        return found;
    }
}
