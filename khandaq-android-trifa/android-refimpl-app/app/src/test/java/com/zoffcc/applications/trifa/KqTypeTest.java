package com.zoffcc.applications.trifa;

import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, design/DESIGN.md "Appearance"): the faces of people's words come from the app, never from the
 * Google Fonts provider (it asked Play services for Inter on the main thread, up to 500 ms without a cache, and drew
 * the system's face when they were missing), and message text stops at tokens.json type-scale.message-max-px.
 */
public class KqTypeTest
{
    private static final String ROOT = "../../../";

    @Test
    public void message_text_stops_at_the_tokens_limit() throws Exception
    {
        final String tokens = new String(Files.readAllBytes(new File(ROOT + "design/system/tokens.json").toPath()),
                                         StandardCharsets.UTF_8);
        final float limit = JsonParser.parseString(tokens).getAsJsonObject().getAsJsonObject("type-scale")
                                      .get("message-max-px").getAsFloat();
        assertEquals(limit, KqType.MESSAGE_MAX_DP, 0f);
        // The largest old step (48 sp) at the system's largest text (200 %) on a 2x screen was 192 px, 96 dp.
        assertEquals(96f, KqType.cappedMessagePx(48f * 2f * 2f, 2f), 0f);
        assertEquals(32f * 3f, KqType.cappedMessagePx(32f * 3f, 3f), 0f);
        assertEquals(48f * 3f, KqType.cappedMessagePx(1000f, 3f), 0f);
    }

    @Test
    public void weights_take_the_nearest_face_below() throws Exception
    {
        assertEquals(0, KqType.slot(100));
        assertEquals(0, KqType.slot(KqType.REGULAR));
        assertEquals(1, KqType.slot(KqType.MEDIUM));
        assertEquals(2, KqType.slot(KqType.SEMIBOLD));
        assertEquals(2, KqType.slot(700));
        assertTrue(KqFontCascade.arabicFirst("fa") && KqFontCascade.arabicFirst("UR") && KqFontCascade.arabicFirst("ar"));
        assertTrue(!KqFontCascade.arabicFirst("ru") && !KqFontCascade.arabicFirst("tr") && !KqFontCascade.arabicFirst(null));
        // The set's codes of the five of 09.12.2026: Punjabi in Shahmukhi is pnb, "pa" (Gurmukhi) is no code of it.
        for (final String language : new String[]{"pnb", "sd", "ug"})
        {
            assertTrue(language, KqFontCascade.arabicFirst(language));
        }
        for (final String language : new String[]{"pa", "ku", "yo"})
        {
            assertTrue(language, !KqFontCascade.arabicFirst(language));
        }
    }

    @Test
    public void no_face_comes_from_a_font_provider() throws Exception
    {
        final File fonts = new File("src/main/res/font");
        final List<String> notFiles = new ArrayList<>();
        for (final File file : fonts.listFiles())
        {
            if (!file.getName().endsWith(".ttf"))
            {
                notFiles.add(file.getName());
            }
        }
        assertEquals("res/font holds font files only", new ArrayList<String>(), notFiles);
        assertTrue("no certificates of the provider", !new File("src/main/res/values/font_certs.xml").exists());
        final List<String> asking;
        try (Stream<java.nio.file.Path> paths = Files.walk(new File("src/main").toPath()))
        {
            asking = paths.filter(Files::isRegularFile)
                          .filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".xml"))
                          .filter(p -> read(p).contains("fontProviderAuthority") || read(p).contains("R.font.khandaq_"))
                          .map(java.nio.file.Path::toString)
                          .collect(Collectors.toList());
        }
        assertEquals(new ArrayList<String>(), asking);
    }

    private static String read(final java.nio.file.Path path)
    {
        try
        {
            return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
        }
        catch (java.io.IOException e)
        {
            throw new AssertionError(e);
        }
    }
}
