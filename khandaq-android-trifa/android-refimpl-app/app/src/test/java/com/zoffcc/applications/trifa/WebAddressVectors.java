package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (links in the words, 0.2.99): the shared vectors of where a web address ends (docs/LINKS.md section 16), read
 * from the repository (tools/links/url_end_vectors.json), never from a copy.
 */
final class WebAddressVectors
{
    private static final String VECTORS = "../../../tools/links/url_end_vectors.json";

    private WebAddressVectors()
    {
    }

    static JsonObject doc() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    static JsonArray cases() throws Exception
    {
        final JsonArray cases = doc().getAsJsonArray("cases");
        assertEquals(122, cases.size());
        return cases;
    }

    /** The addresses a case expects. */
    static List<String> links(final JsonObject oneCase)
    {
        final List<String> links = new ArrayList<>();
        for (final JsonElement link : oneCase.getAsJsonArray("links"))
        {
            links.add(link.getAsString());
        }
        return links;
    }
}
