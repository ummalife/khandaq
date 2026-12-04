package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 4): KqTypeScale against tools/appearance/theme_vectors.json "type" and tokens.json, read
 * from the repository, never from a copy.
 */
public class KqTypeScaleTest
{
    private static final String ROOT = "../../../";

    private static JsonObject json(final String path) throws Exception
    {
        return JsonParser.parseString(new String(Files.readAllBytes(new File(ROOT + path).toPath()),
                                                 StandardCharsets.UTF_8)).getAsJsonObject();
    }

    @Test
    public void the_values_are_those_of_the_tokens() throws Exception
    {
        final JsonObject tokens = json("design/system/tokens.json");
        final JsonObject scale = tokens.getAsJsonObject("type-scale");
        assertEquals(scale.get("interface-max-factor").getAsFloat(), KqTypeScale.INTERFACE_MAX_FACTOR, 0f);
        final JsonObject spacing = scale.getAsJsonObject("line-spacing");
        assertEquals(spacing.get("compact").getAsFloat(), KqTypeScale.LINE_COMPACT, 0f);
        assertEquals(spacing.get("normal").getAsFloat(), KqTypeScale.LINE_NORMAL, 0f);
        assertEquals(spacing.get("relaxed").getAsFloat(), KqTypeScale.LINE_RELAXED, 0f);
        final JsonObject size = tokens.getAsJsonObject("size");
        assertEquals(size.get("row-phone").getAsFloat(), KqTypeScale.ROW_PHONE, 0f);
        assertEquals(size.get("row-phone-compact").getAsFloat(), KqTypeScale.ROW_PHONE_COMPACT, 0f);
    }

    @Test
    public void the_rows_of_the_list_grow_as_the_vectors_say() throws Exception
    {
        final JsonArray rows =
                json("tools/appearance/theme_vectors.json").getAsJsonObject("type").getAsJsonArray("row_px");
        assertTrue(rows.size() > 0);
        for (final JsonElement element : rows)
        {
            final JsonObject row = element.getAsJsonObject();
            final float height = row.get("height").getAsFloat();
            final boolean phone = "phone".equals(row.get("row").getAsString());
            assertEquals(row.toString(), phone ? KqTypeScale.ROW_PHONE : KqTypeScale.ROW_PHONE_COMPACT, height, 0f);
            final JsonArray lines = row.getAsJsonArray("lines");
            for (int i = 0; i < lines.size(); i++)
            {
                assertEquals(lines.get(i).getAsJsonArray().get(0).getAsFloat(), KqTypeScale.ROW_LINES[i][0], 0f);
                assertEquals(lines.get(i).getAsJsonArray().get(1).getAsFloat(), KqTypeScale.ROW_LINES[i][1], 0f);
            }
            final KqTypeScale.Spacing spacing =
                    KqTypeScale.Spacing.valueOf(row.get("spacing").getAsString().toUpperCase(Locale.ROOT));
            assertEquals(row.toString(), row.get("px").getAsFloat(),
                         KqTypeScale.rowPx(height, KqTypeScale.ROW_LINES, row.get("factor").getAsFloat(),
                                           row.get("system").getAsFloat(), spacing), 0.01f);
        }
    }
}
