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
                json("tools/appearance/theme_vectors.json").getAsJsonObject("type").getAsJsonArray("row_px_android");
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

    @Test
    public void a_role_of_the_interface_is_as_the_vectors_say() throws Exception
    {
        final JsonArray roles =
                json("tools/appearance/theme_vectors.json").getAsJsonObject("type").getAsJsonArray("role_px");
        assertTrue(roles.size() > 0);
        for (final JsonElement element : roles)
        {
            final JsonObject role = element.getAsJsonObject();
            assertEquals(role.toString(), role.get("px").getAsFloat(),
                         KqTypeScale.rolePx(role.get("default").getAsFloat(), role.get("factor").getAsFloat(),
                                            role.get("system").getAsFloat()), 0.01f);
        }
        // Never below what the system's scale alone draws, beyond twice the default (iOS's largest sizes).
        assertEquals(17f * 3.12f, KqTypeScale.rolePx(17f, 1f, 3.12f), 0.01f);
        assertEquals(26f, KqTypeScale.rolePx(13f, 1.5f, 2f), 0.01f);
    }

    @Test
    public void the_sizes_and_the_old_steps_are_those_of_the_tokens() throws Exception
    {
        final JsonObject scale = json("design/system/tokens.json").getAsJsonObject("type-scale");
        final String[] names = {"xs", "s", "m", "l", "xl"};
        final JsonObject presets = scale.getAsJsonObject("presets");
        assertEquals(names.length, presets.size());
        for (int i = 0; i < names.length; i++)
        {
            assertEquals(names[i], presets.get(names[i]).getAsFloat(), KqTypeScale.PRESETS[i], 0f);
        }
        assertEquals("m", names[KqTypeScale.DEFAULT_PRESET]);
        assertEquals(scale.get("default").getAsString(), names[KqTypeScale.DEFAULT_PRESET]);
        final JsonObject message = scale.getAsJsonObject("message");
        assertEquals(message.get("min").getAsFloat(), KqTypeScale.MESSAGE_MIN, 0f);
        assertEquals(message.get("max").getAsFloat(), KqTypeScale.MESSAGE_MAX, 0f);
        assertEquals(message.get("step").getAsFloat(), KqTypeScale.MESSAGE_STEP, 0f);
        final JsonObject face = scale.getAsJsonObject("interface");
        assertEquals(face.get("min").getAsFloat(), KqTypeScale.INTERFACE_MIN, 0f);
        assertEquals(face.get("max").getAsFloat(), KqTypeScale.INTERFACE_MAX, 0f);
        assertEquals(face.get("step").getAsFloat(), KqTypeScale.INTERFACE_STEP, 0f);
        assertEquals(scale.get("message-max-px").getAsFloat(), KqType.MESSAGE_MAX_DP, 0f);
        assertEquals(scale.get("accessibility-layout-from").getAsFloat(), KqTypeScale.ACCESSIBILITY_LAYOUT_FROM, 0f);
        final JsonObject steps = scale.getAsJsonObject("android-steps");
        assertEquals(KqTypeScale.ANDROID_STEPS_SP.length, steps.size());
        for (int i = 0; i < KqTypeScale.ANDROID_STEPS_SP.length; i++)
        {
            final JsonElement target = steps.get(String.valueOf(KqTypeScale.ANDROID_STEPS_SP[i]));
            final float factor = target.getAsJsonPrimitive().isString()
                                 ? presets.get(target.getAsString()).getAsFloat() : target.getAsFloat();
            assertEquals(String.valueOf(KqTypeScale.ANDROID_STEPS_SP[i]), factor, KqTypeScale.ANDROID_STEPS_FACTOR[i],
                         0f);
        }
        assertEquals(MainActivity.PREF_GLOBAL_FONT_SIZE_DEFAULT, KqTypeScale.ANDROID_STEP_DEFAULT);
    }

    @Test
    public void a_size_is_as_the_vectors_say() throws Exception
    {
        final JsonObject type = json("tools/appearance/theme_vectors.json").getAsJsonObject("type");
        for (final String kind : new String[]{"message_size", "interface_size"})
        {
            final JsonArray sizes = type.getAsJsonArray(kind);
            assertTrue(sizes.size() > 0);
            for (final JsonElement element : sizes)
            {
                final JsonObject size = element.getAsJsonObject();
                final JsonElement setting = size.get("setting");
                final float factor = setting.getAsJsonPrimitive().isString()
                                     ? KqTypeScale.preset(presetIndexOf(setting.getAsString()))
                                     : KqTypeScale.size(setting.getAsFloat(), "message_size".equals(kind)
                                                                              ? KqTypeScale.Kind.MESSAGE
                                                                              : KqTypeScale.Kind.INTERFACE);
                assertEquals(kind + " " + size, size.get("factor").getAsFloat(), factor, 0f);
            }
        }
        assertEquals(0, KqTypeScale.presetIndex(0.875f));
        assertEquals(4, KqTypeScale.presetIndex(1.25f));
        assertEquals(-1, KqTypeScale.presetIndex(1.3f));
    }

    @Test
    public void message_text_is_as_the_vectors_say() throws Exception
    {
        final JsonArray sizes =
                json("tools/appearance/theme_vectors.json").getAsJsonObject("type").getAsJsonArray("message_px");
        assertTrue(sizes.size() > 0);
        for (final JsonElement element : sizes)
        {
            final JsonObject size = element.getAsJsonObject();
            final float factor = size.get("factor").getAsFloat();
            final float system = size.get("system").getAsFloat();
            assertEquals(size.toString(), size.get("px").getAsFloat(),
                         KqTypeScale.messagePx(size.get("base").getAsFloat(), factor, system, KqType.MESSAGE_MAX_DP),
                         0.01f);
            assertEquals(size.toString(), size.get("accessibility_layout").getAsBoolean(),
                         KqTypeScale.accessibilityLayout(factor, system));
        }
    }

    @Test
    public void lines_heavier_and_the_old_steps_are_as_the_vectors_say() throws Exception
    {
        final JsonObject type = json("tools/appearance/theme_vectors.json").getAsJsonObject("type");
        for (final JsonElement element : type.getAsJsonArray("line_px"))
        {
            final JsonObject line = element.getAsJsonObject();
            final KqTypeScale.Spacing spacing =
                    KqTypeScale.Spacing.valueOf(line.get("spacing").getAsString().toUpperCase(Locale.ROOT));
            assertEquals(line.toString(), line.get("line").getAsFloat(),
                         KqTypeScale.linePx(line.get("default_line").getAsFloat(), line.get("default_px").getAsFloat(),
                                            line.get("px").getAsFloat(), spacing), 0.01f);
        }
        for (final JsonElement element : type.getAsJsonArray("heavier"))
        {
            final JsonObject weight = element.getAsJsonObject();
            assertEquals(weight.toString(), weight.get("heavier").getAsInt(),
                         KqTypeScale.heavier(weight.get("weight").getAsInt()));
        }
        final JsonArray steps = type.getAsJsonArray("android_steps");
        assertEquals(KqTypeScale.ANDROID_STEPS_SP.length, steps.size());
        for (final JsonElement element : steps)
        {
            final JsonObject step = element.getAsJsonObject();
            int index = -1;
            for (int i = 0; i < KqTypeScale.ANDROID_STEPS_SP.length; i++)
            {
                if (KqTypeScale.ANDROID_STEPS_SP[i] == step.get("sp").getAsInt())
                {
                    index = i;
                }
            }
            assertTrue(step.toString(), index >= 0);
            // global_font_size kept the index of the size, as a string.
            assertEquals(step.toString(), step.get("factor").getAsFloat(),
                         KqTypeScale.fromAndroidStep(String.valueOf(index)), 0f);
            assertEquals("the older layouts take the same step back", index,
                         KqTypeScale.androidStep(step.get("factor").getAsFloat()));
        }
        assertEquals(1.375f / 1.375f, KqTypeScale.lineMultiple(KqTypeScale.Spacing.NORMAL), 0f);
        assertEquals(1.5f / 1.375f, KqTypeScale.lineMultiple(KqTypeScale.Spacing.RELAXED), 1e-6f);
    }

    @Test
    public void what_global_font_size_kept_reads_as_m_when_it_is_not_one_of_the_seven()
    {
        assertEquals(1f, KqTypeScale.fromAndroidStep(null), 0f);
        assertEquals(1f, KqTypeScale.fromAndroidStep("7"), 0f);
        assertEquals(1f, KqTypeScale.fromAndroidStep("-1"), 0f);
        assertEquals(1f, KqTypeScale.fromAndroidStep("large"), 0f);
        assertEquals(1.9f, KqTypeScale.fromAndroidStep(" 5 "), 0f);
        // A size between two old ones takes the nearest, the larger at an equal distance.
        assertEquals(3, KqTypeScale.androidStep(1.3f));
        assertEquals(2, KqTypeScale.androidStep(1.1f));
        assertEquals(3, KqTypeScale.androidStep(1.125f));
        assertEquals(6, KqTypeScale.androidStep(2f));
        assertEquals(0, KqTypeScale.androidStep(0.8f));
    }

    private static int presetIndexOf(final String name)
    {
        final String[] names = {"xs", "s", "m", "l", "xl"};
        for (int i = 0; i < names.length; i++)
        {
            if (names[i].equals(name))
            {
                return i;
            }
        }
        throw new AssertionError("no preset " + name);
    }
}
