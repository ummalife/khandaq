package com.zoffcc.applications.trifa;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Type uses"): on Android, as on iOS, the words around message text take
 * the message size: the author's name, a quote's name and words, the forward line, the time and the edited word, the
 * composer. Each takes the role tokens.json use-role names for it, on every bind (a list bound after a choice shows
 * it), and no fixed line of its role is left to cut it. Unit tests have no app resources, so the wiring is read in the
 * source; the sizes are AirTranscript.textMetrics (MessageTextSettingsTest).
 */
public class MessageSizeUsesTest
{
    private static final String ROOT = "../../../";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /**
     * A use, the role tokens.json gives it (its phone role where it has one), and what its call names: the size, the
     * line, the weight. The time, the edited mark and the forward line are our own words (useOwnFace: Naskh first in
     * a Sindhi interface), the names and the quote people's (useFace, Plex). Since the redesign v2 Android draws the
     * meta in its own role `time` (font.android-role, 12/15.6), the others keep the caption
     * (the_meta_takes_the_time_role_of_android), and the names inside a bubble their phone roles author-name (14/600)
     * and quote-name (13/500).
     */
    private static final String[][] USES = {
            {"message-meta", "time", "400", "useSize(views.time, R.dimen.kq_text_time, R.dimen.kq_line_time);",
             "useOwnFace(views.time, KqType.REGULAR);"},
            {"message-meta", "time", "400",
             "useSize(views.edited, R.dimen.kq_text_time, R.dimen.kq_line_time);",
             "useOwnFace(views.edited, KqType.REGULAR);"},
            {"forward-line", "label", "500", "useSize(views.forward, R.dimen.kq_text_label, R.dimen.kq_line_label);",
             "useOwnFace(views.forward, KqType.MEDIUM);"},
            {"author-name", "author-name", "600",
             "useSize(views.author, R.dimen.kq_text_author_name, R.dimen.kq_line_author_name);",
             "KqType.apply(author, KqType.SEMIBOLD);"},
            {"quote-name", "quote-name", "500",
             "useSize(name, R.dimen.kq_text_quote_name, R.dimen.kq_line_quote_name);",
             "name.setTypeface(KqType.face(context, KqType.MEDIUM), Typeface.NORMAL);"},
            {"quote-text", "caption", "400", "useSize(quoted, R.dimen.kq_text_caption, R.dimen.kq_line_caption);",
             "useFace(quoted, KqType.REGULAR);"}};

    private static String read(final String path) throws Exception
    {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void the_words_around_message_text_take_the_role_of_their_use() throws Exception
    {
        final JsonObject uses = JsonParser.parseString(read(ROOT + "design/system/tokens.json")).getAsJsonObject()
                                          .getAsJsonObject("use-role");
        final String transcript = read(JAVA + "AirTranscript.java");
        for (final String[] use : USES)
        {
            // Since the redesign v2 a use may have a role of its own on the phones (the names inside a bubble).
            final JsonObject listed = uses.getAsJsonObject(use[0]);
            final JsonObject role = listed.has("phone") ? listed.getAsJsonObject("phone") : listed;
            assertEquals(use[0], use[1], role.get("role").getAsString());
            assertEquals(use[0], Integer.parseInt(use[2]), role.get("weight").getAsInt());
            assertEquals(use[0], "message", listed.get("scales").getAsString());
            assertTrue(use[3], transcript.contains(use[3]));
            assertTrue(use[4], transcript.contains(use[4]));
        }
        final JsonObject composer = uses.getAsJsonObject("composer");
        assertEquals("body", composer.get("role").getAsString());
        assertEquals(400, composer.get("weight").getAsInt());
    }

    @Test
    public void the_meta_takes_the_time_role_of_android() throws Exception
    {
        final JsonObject time = JsonParser.parseString(read(ROOT + "design/system/tokens.json")).getAsJsonObject()
                                          .getAsJsonObject("font").getAsJsonObject("android-role")
                                          .getAsJsonObject("time");
        assertEquals("the time and the marks inside a bubble", time.get("use").getAsString());
        assertEquals(400, time.get("weight").getAsInt());
        assertEquals(12, time.getAsJsonArray("android").get(0).getAsInt());
        final String files = read(JAVA + "AirFileEntry.java");
        assertTrue(files.contains("AirTranscript.useSize(v.time, R.dimen.kq_text_time, R.dimen.kq_line_time);"));
        assertFalse(read(JAVA + "AirTranscript.java").contains("useSize(views.time, R.dimen.kq_text_caption,"));
    }

    @Test
    public void every_bind_sizes_them_and_no_fixed_line_is_left() throws Exception
    {
        final String transcript = read(JAVA + "AirTranscript.java");
        final int look = transcript.indexOf("private static void look(");
        final int lookEnd = transcript.indexOf("\n    }\n", look);
        final String body = transcript.substring(look, lookEnd);
        for (final String[] use : new String[][]{USES[0], USES[1], USES[2], USES[3]})
        {
            assertTrue("the entry's own look, on every bind: " + use[3], body.contains(use[3]));
        }
        assertFalse(transcript.contains("TextViewCompat.setLineHeight(name, res.getDimensionPixelSize(R.dimen.kq_line_label));"));
        assertFalse(transcript.contains(
                "TextViewCompat.setLineHeight(quoted, res.getDimensionPixelSize(R.dimen.kq_line_caption));"));

        final String files = read(JAVA + "AirFileEntry.java");
        assertTrue(files.contains("AirTranscript.useSize(v.time, R.dimen.kq_text_time, R.dimen.kq_line_time);"));
        assertTrue(files.contains("AirTranscript.useOwnFace(v.time, KqType.REGULAR);"));
        assertTrue(files.contains(
                "AirTranscript.useSize(v.author, R.dimen.kq_text_author_name, R.dimen.kq_line_author_name);"));

        final String panel = read(JAVA + "AirChatPanel.java");
        assertTrue("composer", panel.contains("AirTranscript.useSize(field, R.dimen.kq_text_body, R.dimen.kq_line_body);"));
        assertTrue(panel.contains("AirTranscript.useFace(field, KqType.REGULAR);"));
        assertTrue("its emoji at its new line", panel.contains(".setEmojiSize(Math.round(metrics.descent - metrics.ascent));"));
        assertFalse(panel.contains(
                "TextViewCompat.setLineHeight(field, activity.getResources().getDimensionPixelSize(R.dimen.kq_line_body));"));
    }
}
