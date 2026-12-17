package com.zoffcc.applications.trifa;

import android.content.Context;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;

import androidx.test.core.app.ApplicationProvider;

import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-13, docs/CHAT-SEARCH.md sections 2 and 3): the places of a query highlighted in the words of a message
 * on the screen, found as the search finds the message (ChatSearch.places): letters in any case folded by Unicode's
 * simple case folding whatever the language, each place after the one before, at its place in UTF-16. The old marks
 * lowered the words by the device's language: a capital I with a dot above took two units there and moved every mark
 * after it, and a Cyrillic word in capitals did not mark it in small letters. The bubble's words (EmojiTextViewLinks),
 * a caption and a file's name (ChatSearchMarks); the long words of an entry show the part with the first place
 * (AirLongText).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatSearchHighlightTest
{
    @Test
    public void a_bubble_marks_each_place_of_the_query_folded_where_it_stands()
    {
        // The mark's colours are tokens (ChatSearchMarks.mark, W9): read through the tokens' context.
        final Context context = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);
        EmojiManager.install(new GoogleEmojiProvider());
        final EmojiTextViewLinks words = new EmojiTextViewLinks(context);
        words.setAutoLinkTextHighlight("İstanbul: Привет, ПРИВЕТ and привет", "привет");
        assertEquals(placesOf(new int[][]{{10, 6}, {18, 6}, {29, 6}}), marks((Spanned) words.getText()));

        words.setAutoLinkTextHighlight("İstanbul route", "  route ");
        assertEquals("not moved by the capital I with a dot above", placesOf(new int[][]{{9, 5}}),
                     marks((Spanned) words.getText()));

        words.setAutoLinkTextHighlight("café and cafe", "cafe");
        assertEquals("an accent counts", placesOf(new int[][]{{9, 4}}), marks((Spanned) words.getText()));

        words.setAutoLinkTextHighlight("Sent you the route plan", " ");
        assertTrue("white space alone looks for nothing", marks((Spanned) words.getText()).isEmpty());
    }

    @Test
    public void a_caption_or_a_files_name_marks_its_places_and_nothing_else()
    {
        // The mark's colours are tokens (ChatSearchMarks.mark, W9): read through the tokens' context.
        final Context context = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);
        final CharSequence marked = ChatSearchMarks.marked(context, "The-Route.PDF", "route.pdf");
        assertEquals(placesOf(new int[][]{{4, 9}}), marks((Spanned) marked));
        final String plain = "Sent you the route plan";
        assertSame(plain, ChatSearchMarks.marked(context, plain, null));
        assertSame(plain, ChatSearchMarks.marked(context, plain, "zzqxj"));
        assertSame(plain, ChatSearchMarks.marked(context, plain, "　"));
    }

    @Test
    public void the_long_words_of_an_entry_show_the_part_with_the_first_place()
    {
        final StringBuilder words = new StringBuilder();
        while (words.length() < 6000)
        {
            words.append("Salam alaykum, the lesson is at ten. ");
        }
        words.append("ПРИВЕТ from the end");
        final String shown = AirLongText.shown(words.toString(), "привет");
        assertTrue("the part with the place, folded", shown.contains("ПРИВЕТ from the end"));
        assertFalse(AirLongText.shown(words.toString(), null).contains("ПРИВЕТ"));
    }

    @Test
    public void every_highlight_finds_its_places_as_the_search_does()
    {
        final String view = source("../../../luseen/autolinklibrary/EmojiTextViewLinks.java");
        assertTrue(view.contains("com.zoffcc.applications.trifa.ChatSearch.places(textToHighlight, originalText)"));
        assertFalse(view.contains("toLowerCase()"));
        assertTrue(source("AirLongText.java").contains("ChatSearch.places(search, text)"));
        // The forward line and the lines of the service are not what a search finds a message by.
        final String transcript = source("AirTranscript.java");
        assertFalse(transcript.contains("search_messages_text"));
        assertTrue(source("ChatCaptionHelper.java").contains("tv.setAutoLinkTextHighlight(caption, query);"));
        assertTrue(source("AirFileEntry.java").contains("ChatSearchMarks.marked(context, e.name,"));
    }

    private static List<String> marks(final Spanned words)
    {
        final List<String> found = new ArrayList<>();
        final BackgroundColorSpan[] spans = words.getSpans(0, words.length(), BackgroundColorSpan.class);
        java.util.Arrays.sort(spans, (a, b) -> Integer.compare(words.getSpanStart(a), words.getSpanStart(b)));
        for (final BackgroundColorSpan span : spans)
        {
            found.add(words.getSpanStart(span) + "+" + (words.getSpanEnd(span) - words.getSpanStart(span)));
        }
        return found;
    }

    private static List<String> placesOf(final int[][] places)
    {
        final List<String> found = new ArrayList<>();
        for (final int[] place : places)
        {
            found.add(place[0] + "+" + place[1]);
        }
        return found;
    }

    private static String source(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java/com/zoffcc/applications/trifa/",
                                              "app/src/main/java/com/zoffcc/applications/trifa/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                }
                catch (java.io.IOException e)
                {
                    throw new AssertionError(e);
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
