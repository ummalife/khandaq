package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vanniktech.emoji.EmojiManager;
import com.zoffcc.applications.sorm.Message;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C03 delivery, 20.12.2026): a text of ours the network refused stands in the log on the kit's
 * refused bubble, as iOS draws its refused messages (design/DESIGN.md, Colours, "A refused text of ours"): the failure
 * fill danger-soft, the words and links in ink, the time in the second ink, the red mark and Retry in danger, a quote
 * on the bubble of theirs, the selected fill of theirs. Every pair it draws holds the rule tokens.json gives it, in
 * each of the eighteen palettes the app puts on (kq_palettes.xml), the black ones too. Only the look changes: which
 * entry is refused, its words and Retry stay as they were. One to three emoji alone stand in it too, at the size of
 * words, as iOS draws its refused messages.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class RefusedBubbleTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String TOKENS = "../../../design/system/tokens.json";
    private static final String PALETTES = "src/main/res/values/kq_palettes.xml";
    private static final Pattern STYLE = Pattern.compile("<style name=\"ThemeOverlay\\.KQ\\.([A-Za-z]+\\.[A-Za-z]+)\" "
                                                         + "parent=\"\">(.*?)</style>", Pattern.DOTALL);
    private static final Pattern ITEM = Pattern.compile("<item name=\"(kq[A-Za-z0-9]+)\">(#[0-9A-Fa-f]{6,8})</item>");
    /** A key no other test gives a seen watermark. */
    private static final String PERSON = "5EF05ED000000000000000000000000000000000000000000000000000000000";

    /** A text of ours that left (toxcore gave it an id), never delivered, which the watchdog gave up on. */
    private static Message refusedText()
    {
        final Message m = new Message();
        m.id = 41L;
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.tox_friendpubkey = PERSON;
        m.message_id = 7L;
        m.read = false;
        m.send_retries = MessageDeliveryWatchdog.MAX_SEND_RETRIES;
        m.text = "See you at six";
        return m;
    }

    @Test
    public void a_refused_text_of_ours_stands_on_danger_soft_with_its_words_in_ink_and_its_time_in_the_second_ink()
    {
        final Message refused = refusedText();
        assertEquals("the watchdog gave up on it: its mark is red", AirConversationModel.EntryStatus.FAILED,
                     AirTranscript.statusOf(refused));
        final AirBubbleFill fill = AirTranscript.fillOf(refused);
        assertEquals("the failure fill", "kq_danger_soft", BubbleTokens.colorName(fill.fill));
        assertEquals("its words", "kq_ink", BubbleTokens.colorName(fill.ink));
        assertEquals("its time, the edited word and Read more", "kq_ink_2", BubbleTokens.colorName(fill.meta));
        assertEquals("a link in it, underlined", "kq_ink", BubbleTokens.colorName(fill.link));
        assertEquals("a quote or code in it", "kq_bubble_other", BubbleTokens.colorName(fill.plate));
        assertEquals("while it is chosen, its menu is open or it is lit", "kq_bubble_other_selected",
                     BubbleTokens.colorName(fill.selected));
    }

    @Test
    public void only_a_text_the_watchdog_gave_up_on_takes_it()
    {
        final Message leaving = refusedText();
        leaving.send_retries = MessageDeliveryWatchdog.MAX_SEND_RETRIES - 1;
        assertSame("still sent again", AirBubbleFill.OWN, AirTranscript.fillOf(leaving));

        final Message delivered = refusedText();
        delivered.read = true;
        assertSame("delivered after all", AirBubbleFill.OWN, AirTranscript.fillOf(delivered));

        final Message waiting = refusedText();
        waiting.message_id = -1L;
        assertSame("waits for the person: the tray holds it", AirBubbleFill.OWN, AirTranscript.fillOf(waiting));

        final Message file = refusedText();
        file.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        assertSame("a file has its own Not sent", AirBubbleFill.OWN, AirTranscript.fillOf(file));

        // Theirs is never refused here, whatever its row holds: it keeps the fill of theirs.
        final Message theirs = refusedText();
        theirs.direction = 0;
        assertSame(AirBubbleFill.OTHER, AirTranscript.fillOf(theirs));

        final Message saved = refusedText();
        saved.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertSame("Saved Messages carry no mark", AirBubbleFill.OWN, AirTranscript.fillOf(saved));
    }

    @Test
    public void every_palette_holds_what_the_refused_bubble_draws_to_the_rules_of_tokens_json() throws IOException
    {
        final AirBubbleFill fill = AirTranscript.fillOf(refusedText());
        assertEquals("kq_danger_soft", BubbleTokens.colorName(fill.fill));
        // The rules the refused bubble stands on, as tokens.json gives them.
        final Map<String, Double> onFill = rulesOn("danger-soft");
        assertEquals("the words", 7.0, onFill.get("ink"), 0.0);
        assertEquals("the time", 4.5, onFill.get("ink-2"), 0.0);
        assertEquals("the mark and Retry", 4.5, onFill.get("danger"), 0.0);

        final String ink = attribute(fill.ink);
        final String meta = attribute(fill.meta);
        final String link = attribute(fill.link);
        final List<String> tones = new ArrayList<>();
        for (int tone = 1; tone <= 5; tone++)
        {
            tones.add("kqTone" + tone);
        }
        final Map<String, Map<String, String>> palettes = palettes();
        assertEquals("light, dark and black of six themes", 18, palettes.size());
        for (final Map.Entry<String, Map<String, String>> palette : palettes.entrySet())
        {
            final Map<String, String> p = palette.getValue();
            for (final String ground : new String[]{attribute(fill.fill), attribute(fill.selected)})
            {
                final String where = palette.getKey() + " on " + ground;
                atLeast(where + ": the words", p, ink, ground, onFill.get("ink"));
                atLeast(where + ": a link", p, link, ground, onFill.get("ink"));
                atLeast(where + ": the time", p, meta, ground, onFill.get("ink-2"));
                atLeast(where + ": the mark and Retry", p, "kqDanger", ground, onFill.get("danger"));
            }
            // A quote: its words in the bubble's ink, the name of whom it quotes in their tone (or the meta for
            // somebody nobody here knows), on the plate.
            final String plate = attribute(fill.plate);
            final String where = palette.getKey() + " on the plate " + plate;
            atLeast(where + ": the quoted words", p, ink, plate, 7.0);
            atLeast(where + ": a name nobody knows", p, meta, plate, 4.5);
            for (final String tone : tones)
            {
                atLeast(where + ": " + tone, p, tone, plate, 4.5);
            }
        }
    }

    @Test
    public void one_to_three_emoji_alone_stand_in_the_refused_bubble_at_the_size_of_words()
    {
        EmojiManager.install(new KhandaqGoogleEmojiProvider());
        final Message refused = refusedText();
        refused.text = "\uD83D\uDE42";
        assertTrue("a bubble, so it takes its place in the run of ours", AirTranscript.directRunKey(refused).joins);
        final Message delivered = refusedText();
        delivered.text = refused.text;
        delivered.read = true;
        assertFalse("delivered, it is a large emoji standing alone", AirTranscript.directRunKey(delivered).joins);

        // The words take the size of words and the bubble its shape by the message, not by the words alone.
        final String transcript = ChatPinsTest.read(JAVA + "AirTranscript.java");
        final String before = ChatPinsTest.bare(ChatPinsTest.body(transcript, "static void beforeText("));
        final String bind = ChatPinsTest.bare(ChatPinsTest.body(transcript, "static void bindText("));
        assertTrue(before.contains("bodySize(text,isLargeEmoji(m,parsed)?parsed.bodyText:null);"));
        assertTrue(bind.contains("isLargeEmoji(m,parsed)?AirBubbleLayout.Kind.EMOJI:AirBubbleLayout.Kind.BUBBLE"));
        assertFalse(before.contains("isLargeEmoji(parsed)"));
        assertFalse(bind.contains("isLargeEmoji(parsed)"));
        final String large = ChatPinsTest.bare(ChatPinsTest.body(transcript, "static boolean isLargeEmoji(final Message m,"));
        assertTrue(large, large.contains("!refused(m)"));
    }

    @Test
    public void retry_keeps_its_words_and_the_red_of_danger()
    {
        final String entry = BubbleTokens.read("src/main/res/layout/air_entry_text.xml");
        final int retry = entry.indexOf("android:id=\"@+id/air_entry_retry\"");
        assertTrue(retry > 0);
        final String view = entry.substring(retry, entry.indexOf("/>", retry));
        assertTrue(view, view.contains("android:text=\"@string/air_failed_retry\""));
        assertTrue(view, view.contains("android:textColor=\"?attr/kqDanger\""));
    }

    // ---- helpers ----

    /** The overlay attribute of a token's colour resource: kq_danger_soft is kqDangerSoft. */
    private static String attribute(final int colorRes)
    {
        final String name = BubbleTokens.colorName(colorRes);
        assertNotNull(name);
        final StringBuilder attribute = new StringBuilder("kq");
        for (final String part : name.substring("kq_".length()).split("_"))
        {
            attribute.append(part.substring(0, 1).toUpperCase(Locale.ROOT)).append(part.substring(1));
        }
        return attribute.toString();
    }

    /** The overlays of kq_palettes.xml by their names (Air.Light ... Contrast.Black), each its colours. */
    private static Map<String, Map<String, String>> palettes()
    {
        final Map<String, Map<String, String>> palettes = new LinkedHashMap<>();
        final Matcher style = STYLE.matcher(BubbleTokens.read(PALETTES));
        while (style.find())
        {
            final Map<String, String> colours = new LinkedHashMap<>();
            final Matcher item = ITEM.matcher(style.group(2));
            while (item.find())
            {
                colours.put(item.group(1), item.group(2));
            }
            palettes.put(style.group(1), colours);
        }
        return palettes;
    }

    /** The lowest ratio tokens.json asks of each colour on {@code ground}, by the colour's token name. */
    private static Map<String, Double> rulesOn(final String ground) throws IOException
    {
        final File file = new File(TOKENS);
        assertTrue("read from the repository: " + file.getAbsolutePath(), file.isFile());
        final JsonObject tokens = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()),
                                                                    StandardCharsets.UTF_8)).getAsJsonObject();
        final Map<String, Double> rules = new LinkedHashMap<>();
        for (final JsonElement element : tokens.getAsJsonArray("contrast"))
        {
            final JsonObject rule = element.getAsJsonObject();
            for (final JsonElement on : rule.getAsJsonArray("on"))
            {
                if (ground.equals(on.getAsString()))
                {
                    rules.put(rule.get("fg").getAsString(), rule.get("min").getAsDouble());
                }
            }
        }
        return rules;
    }

    /** #rrggbb or #aarrggbb, as a resource of Android writes it. */
    private static int androidColor(final String value)
    {
        final long hex = Long.parseLong(value.substring(1), 16);
        return (int) (value.length() == 7 ? 0xFF000000L | hex : hex);
    }

    private static void atLeast(final String what, final Map<String, String> palette, final String fg,
                                final String bg, final double min)
    {
        final String front = palette.get(fg);
        final String back = palette.get(bg);
        assertNotNull(what + ": no " + fg, front);
        assertNotNull(what + ": no " + bg, back);
        final double ratio = KqContrast.worstContrast(androidColor(front), androidColor(back));
        assertTrue(what + ": " + fg + " " + front + " on " + bg + " " + back + " is " + ratio + ", under " + min,
                   ratio >= min);
    }
}
