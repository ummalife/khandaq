package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Layout;
import android.text.Selection;
import android.text.Spannable;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.luseen.autolinklibrary.AutoLinkMode;
import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;

import org.khandaq.messenger.R;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import androidx.test.core.app.ApplicationProvider;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXURL_PATTERN;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (owner task 1, copy link): the links Copy link of a message's menu takes (AirMessageLinks): what the bubble,
 * or the view of a caption, shows as a link, the one held down else the first, as the message writes it, and none for
 * words without a link; and the link under the finger when a long press opens the menu
 * (EmojiTextViewLinks.pressedLinkText, AirMessagePopup.pressedLink).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirMessageLinksTest
{
    private static final String FIRST = "https://khandaq.org/u#56A1ADE4B65B86BC";
    private static final String SECOND = "www.example.com/news/1";
    private static final String BARE = "example.com/news";
    private static final String TWO_LINKS = "first " + FIRST + " then " + SECOND + " end";

    @BeforeClass
    public static void installTheSet()
    {
        EmojiManager.install(new GoogleEmojiProvider());
    }

    // ---- the links of the words ----

    @Test
    public void the_links_are_web_and_mail_addresses_and_tox_ids_in_the_order_they_stand()
    {
        final String tox = "tox:56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5";
        final String text = "Salam #links @isa: see (https://t.me/+AbCdEf) or " + SECOND + ", write me@example.com,\n"
                            + "add " + tox + " and http://example.org/a?b=1.";
        assertEquals(Arrays.asList("https://t.me/+AbCdEf", SECOND, "me@example.com", tox, "http://example.org/a?b=1"),
                     AirMessageLinks.links(text));
        // A mail address inside a web address is the web address, once.
        assertEquals(Collections.singletonList("https://user@example.com/x"),
                     AirMessageLinks.links("go https://user@example.com/x now"));
    }

    @Test
    public void words_without_a_link_have_none()
    {
        assertTrue(AirMessageLinks.links(null).isEmpty());
        assertTrue(AirMessageLinks.links("").isEmpty());
        // A hashtag and a mention are words; "tox:" alone is no ID; a bare domain the bubble does not show as a link.
        assertTrue(AirMessageLinks.links("Salam #links @isa, tox: khandaq.org/u").isEmpty());
        assertNull(AirMessageLinks.linkToCopy("Salam, brother", null));
        assertNull(AirMessageLinks.linkToCopy(null, FIRST));
        assertNull(AirMessageLinks.linkToCopy("   ", " " + FIRST));
    }

    @Test
    public void copy_link_takes_the_link_held_down_else_the_first()
    {
        assertEquals(SECOND, AirMessageLinks.linkToCopy(TWO_LINKS, SECOND));
        assertEquals(FIRST, AirMessageLinks.linkToCopy(TWO_LINKS, FIRST));
        // The words of the pressed link, as the bubble matched them: the space before a tox: ID with it.
        final String tox = "tox:56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5";
        assertEquals(tox, AirMessageLinks.linkToCopy(TWO_LINKS + " " + tox, " " + tox));
        // Not on a link, on a hashtag, or on a link these words do not have (a quote's): the first.
        assertEquals(FIRST, AirMessageLinks.linkToCopy(TWO_LINKS, null));
        assertEquals(FIRST, AirMessageLinks.linkToCopy(TWO_LINKS, " #links"));
        assertEquals(FIRST, AirMessageLinks.linkToCopy(TWO_LINKS, " https://elsewhere.example/q"));
    }

    @Test
    public void the_link_is_copied_as_the_message_writes_it()
    {
        final String written = "https://example.com/a%20b?q=1&r=[2]#top";
        assertEquals(written, AirMessageLinks.linkToCopy("look: " + written, null));
        assertEquals("http://Example.COM/Path", AirMessageLinks.linkToCopy("at http://Example.COM/Path", null));
    }

    @Test
    public void a_link_of_a_text_ends_where_the_shared_vectors_say() throws Exception
    {
        final List<String> failures = new ArrayList<>();
        for (final JsonElement e : WebAddressVectors.cases())
        {
            final JsonObject c = e.getAsJsonObject();
            final List<String> expected = WebAddressVectors.links(c);
            final List<String> found = AirMessageLinks.links(c.get("text").getAsString());
            if (!expected.equals(found))
            {
                failures.add(c.get("id").getAsString() + ": " + expected + " but was " + found);
            }
        }
        assertEquals(Collections.emptyList(), failures);
    }

    @Test
    public void every_link_is_one_the_bubble_shows_and_every_link_it_shows_is_one()
    {
        final String text = "Salam #links @isa: see " + FIRST + " or " + SECOND + ", write me@example.com";
        final EmojiTextViewLinks bubble = bubble(ApplicationProvider.getApplicationContext(), text);
        final Spanned shown = (Spanned) bubble.getText();
        final List<String> shownLinks = new ArrayList<>();
        for (final ClickableSpan span : shown.getSpans(0, shown.length(), ClickableSpan.class))
        {
            // KHANDAQ (docs/LINKS.md section 16, X-4): no hashtag or @word among them any more (ChatLinkWordsTest).
            shownLinks.add(shown.subSequence(shown.getSpanStart(span), shown.getSpanEnd(span)).toString().trim());
        }
        Collections.sort(shownLinks);
        final List<String> links = new ArrayList<>(AirMessageLinks.links(text));
        Collections.sort(links);
        assertEquals(shownLinks, links);
    }

    @Test
    public void the_links_of_a_caption_are_those_of_a_text()
    {
        // KHANDAQ (MSG-17): a caption is linked as a text is (ChatCaptionHelper.show_caption): a web address where
        // docs/LINKS.md section 16 ends it, a mail address and a tox: ID; a hashtag and a domain without a scheme are
        // words, as in a text. Its view linked web addresses itself before (Linkify), a bare domain among them.
        final String tox = "tox:56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5";
        final String words = "Salam " + BARE + ", me@example.com #links " + tox + " and \u00abhttps://khandaq.org/u\u00bb now";
        final List<String> expected = Arrays.asList("me@example.com", tox, "https://khandaq.org/u");
        assertEquals(expected, shownLinks(shownCaption(words)));
        assertEquals(expected, AirMessageLinks.links(words));

        assertEquals("https://khandaq.org/u", AirMessageLinks.linkToCopy(words, "https://khandaq.org/u"));
        assertEquals("me@example.com", AirMessageLinks.linkToCopy(words, null));
        assertEquals("me@example.com", AirMessageLinks.linkToCopy(words, "https://elsewhere.example/q"));
        assertNull(AirMessageLinks.linkToCopy("Salam, " + BARE + " #links", null));
    }

    @Test
    public void a_caption_shows_the_links_of_the_shared_vectors() throws Exception
    {
        final List<String> failures = new ArrayList<>();
        for (final JsonElement e : WebAddressVectors.cases())
        {
            final JsonObject c = e.getAsJsonObject();
            final String words = c.get("text").getAsString();
            final List<String> shown = shownLinks(shownCaption(words));
            final List<String> expected = WebAddressVectors.links(c);
            if (!expected.equals(shown))
            {
                failures.add(c.get("id").getAsString() + ": " + expected + " but was " + shown);
            }
            final String first = expected.isEmpty() ? null : expected.get(0);
            if (first != null && !first.equals(AirMessageLinks.linkToCopy(words, null)))
            {
                failures.add(c.get("id").getAsString() + ": copied " + AirMessageLinks.linkToCopy(words, null));
            }
        }
        assertEquals(Collections.emptyList(), failures);
    }

    @Test
    public void a_forwarded_text_links_its_words_and_copy_link_takes_nothing_of_its_line() throws Exception
    {
        // KHANDAQ (MSG-17): the words of a forwarded text are linked as any text's (MessageListHolder_text_*: the words
        // under the line, AirForward.words), and Copy link, which reads the line with them (AirMessagePopup:
        // cleanForClipboard), takes their first link: the line holds none, as a name that writes an address is
        // written there cleaned of its signs (docs/NAMES.md), and the line is no link (AirTranscript.bindForward).
        final String named = "Visit https://elsewhere.example/x";
        final List<String> failures = new ArrayList<>();
        for (final JsonElement e : WebAddressVectors.cases())
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final String written = AirForward.write(AirForward.Where.PERSON, false, named, true, "QA", c.get("text")
                    .getAsString(), false, null, "Forwarded");
            if (written == null || !written.contains("\n"))
            {
                failures.add(id + ": no forward written: " + written);
                continue;
            }
            final String line = written.substring(0, written.indexOf('\n'));
            if (!line.contains("Visit") || !AirMessageLinks.links(line).isEmpty())
            {
                failures.add(id + ": the line over it links " + AirMessageLinks.links(line) + ": " + line);
            }
            final List<String> expected = WebAddressVectors.links(c);
            final String body = MessageReplyHelper.parse(written).bodyText;
            final String words = AirLongText.shown(AirForward.words(body), null);
            final List<String> shown = shownLinks(bubble(ApplicationProvider.getApplicationContext(), words));
            if (!expected.equals(shown))
            {
                failures.add(id + ": shown " + shown + ", not " + expected);
            }
            // What the menu of a forwarded text takes its words from (AirMessagePopup: cleanForClipboard of the text).
            final String copied = AirMessageLinks.linkToCopy(GroupMentionHelper.cleanForClipboard(written), null);
            final String first = expected.isEmpty() ? null : expected.get(0);
            if ((first == null) ? (copied != null) : !first.equals(copied))
            {
                failures.add(id + ": copied " + copied + ", not " + first);
            }
        }
        assertEquals(Collections.emptyList(), failures);
    }

    @Test
    public void the_links_stay_where_the_shared_vectors_end_them_while_a_search_marks_its_query() throws Exception
    {
        // KHANDAQ (MSG-17 with MSG-13): while the search of a chat marks its query in a text and in a caption
        // (setAutoLinkTextHighlight), their links are the same, the query marked inside an address too.
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        // The mark's colours are tokens (ChatSearchMarks.mark, W9): the views read them through the tokens' context.
        final Context tokens = BubbleTokens.context(activity, 1f);
        final EmojiTextViewLinks caption = captionRow(activity, tokens, new String[1]);
        final String before = MessageListFragment.search_messages_text;
        final List<String> failures = new ArrayList<>();
        try
        {
            for (final String query : new String[]{"e", "https", "/"})
            {
                MessageListFragment.search_messages_text = query;
                for (final JsonElement e : WebAddressVectors.cases())
                {
                    final JsonObject c = e.getAsJsonObject();
                    final String words = c.get("text").getAsString();
                    final List<String> expected = WebAddressVectors.links(c);
                    final EmojiTextViewLinks text = new EmojiTextViewLinks(tokens);
                    text.setCustomRegex(TOXURL_PATTERN);
                    text.addAutoLinkMode(ChatLinkModes.words());
                    text.setAutoLinkTextHighlight(words, query);
                    ChatCaptionHelper.show_caption((View) caption.getParent(), words);
                    shadowOf(Looper.getMainLooper()).idle();
                    final List<String> shownText = shownLinks(text);
                    final List<String> shownCaption = shownLinks(caption);
                    if (!expected.equals(shownText) || !expected.equals(shownCaption))
                    {
                        failures.add("\"" + query + "\" " + c.get("id").getAsString() + ": " + expected + " but text "
                                     + shownText + ", caption " + shownCaption);
                    }
                }
            }
        }
        finally
        {
            MessageListFragment.search_messages_text = before;
        }
        assertEquals(Collections.emptyList(), failures);
    }

    // ---- the inks of a caption's links ----

    @Test
    public void the_links_of_a_caption_are_drawn_as_those_of_a_text_in_its_bubble() throws Exception
    {
        // KHANDAQ (MSG-17, 10.12.2026): the links of a caption stood in red and not underlined beside the links of a
        // text, which are in the link ink of their bubble and underlined. A text's view takes the face and the inks of
        // its bubble before its words (AirTranscript.prepare, beforeText); a caption is shown first (ChatCaptionHelper
        // .apply_caption_state) and given them by its entry after (AirFileEntry.bindDirect, frame: bodyFace, inkWords),
        // in that order in MessagelistAdapter, and its links kept the inks the view had when they were made. Theirs
        // and ours, light and dark: the inks of res/values and res/values-night, as inkWords gives them (Robolectric
        // here resolves no resources).
        final String words = "https://example.com/page: and (https://example.org/a_(b)), me@example.com example.net/x";
        for (final String theme : new String[]{"values", "values-night"})
        {
            for (final String side : new String[]{"other", "own"})
            {
                final int ink = bubbleColour(theme, "kq_bubble_" + side + "_ink");
                final int link = bubbleColour(theme, "kq_bubble_" + side + "_link");
                final int meta = bubbleColour(theme, "kq_bubble_" + side + "_meta");
                final String where = theme + " " + side;
                final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();

                final EmojiTextViewLinks text = new AirEntryTextView(activity);
                bubbleInks(text, ink, link, meta);
                text.setCustomRegex(TOXURL_PATTERN);
                text.addAutoLinkMode(AutoLinkMode.MODE_URL, AutoLinkMode.MODE_EMAIL, AutoLinkMode.MODE_CUSTOM);
                text.setAutoLinkText(words);

                final EmojiTextViewLinks caption = captionRow(activity, new String[1]);
                ChatCaptionHelper.show_caption((View) caption.getParent(), words);
                bubbleInks(caption, ink, link, meta);

                // Two web addresses and a mail address, each in the link ink of the bubble, underlined.
                final String drawn = String.format("#%08X underlined", link);
                assertEquals(where, Arrays.asList(drawn, drawn, drawn), linkInks(text));
                assertEquals(where, linkInks(text), linkInks(caption));
            }
        }
    }

    /** The inks AirTranscript.bodyFace and inkWords give the words of a bubble (AirBubbleFill: ink, link, meta). */
    private static void bubbleInks(final EmojiTextViewLinks view, final int ink, final int link, final int meta)
    {
        view.enableUnderLine();
        view.setTextColor(ink);
        view.setLinkTextColor(link);
        view.setMentionModeColor(ink);
        view.setHashtagModeColor(link);
        view.setUrlModeColor(link);
        view.setPhoneModeColor(link);
        view.setEmailModeColor(link);
        view.setCustomModeColor(link);
        view.setSelectedStateColor(meta);
    }

    /** A colour of the bubbles in the theme's kq_colors.xml (res/values or res/values-night), opaque. */
    private static int bubbleColour(final String theme, final String name) throws java.io.IOException
    {
        for (final String root : new String[]{"src/main/res/", "app/src/main/res/"})
        {
            final java.io.File file = new java.io.File(root + theme + "/kq_colors.xml");
            if (file.isFile())
            {
                final String xml = new String(java.nio.file.Files.readAllBytes(file.toPath()),
                                              java.nio.charset.StandardCharsets.UTF_8);
                final java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                        "<color name=\"" + name + "\">#([0-9A-Fa-f]{6})</color>").matcher(xml);
                assertTrue(name + " in " + theme, m.find());
                return 0xFF000000 | Integer.parseInt(m.group(1), 16);
            }
        }
        throw new AssertionError(theme + "/kq_colors.xml not found from " + new java.io.File("").getAbsolutePath());
    }

    /** How each link of the view is drawn, in the order they stand: its colour and whether it is underlined. */
    private static List<String> linkInks(final TextView view)
    {
        final Spanned shown = (Spanned) view.getText();
        final ClickableSpan[] spans = shown.getSpans(0, shown.length(), ClickableSpan.class);
        Arrays.sort(spans, (a, b) -> Integer.compare(shown.getSpanStart(a), shown.getSpanStart(b)));
        final List<String> inks = new ArrayList<>();
        for (final ClickableSpan span : spans)
        {
            final TextPaint paint = new TextPaint();
            span.updateDrawState(paint);
            inks.add(String.format("#%08X %s", paint.getColor(), paint.isUnderlineText() ? "underlined" : "plain"));
        }
        return inks;
    }

    /**
     * The links a caption's view shows, in the order they stand; a mail address inside a web address
     * ("https://me@example.com/") is the web address, as Copy link has it (AirMessageLinks.links), though the view marks
     * it as well, as a text's does.
     */
    private static List<String> shownLinks(final TextView view)
    {
        final Spanned shown = (Spanned) view.getText();
        final ClickableSpan[] spans = shown.getSpans(0, shown.length(), ClickableSpan.class);
        Arrays.sort(spans, (a, b) -> shown.getSpanStart(a) != shown.getSpanStart(b)
                ? Integer.compare(shown.getSpanStart(a), shown.getSpanStart(b))
                : Integer.compare(shown.getSpanEnd(b), shown.getSpanEnd(a)));
        final List<String> links = new ArrayList<>();
        int end = -1;
        for (final ClickableSpan span : spans)
        {
            if (shown.getSpanStart(span) >= end)
            {
                links.add(shown.subSequence(shown.getSpanStart(span), shown.getSpanEnd(span)).toString().trim());
                end = shown.getSpanEnd(span);
            }
        }
        return links;
    }

    /** The view of a caption with {@code words}, as ChatCaptionHelper.show_caption shows them in a file's entry. */
    private static EmojiTextViewLinks shownCaption(final String words)
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final EmojiTextViewLinks caption = captionRow(activity, new String[1]);
        ChatCaptionHelper.show_caption((View) caption.getParent(), words);
        shadowOf(Looper.getMainLooper()).idle();
        return caption;
    }

    // ---- the link under the finger ----

    @Test
    public void a_long_press_on_the_second_link_opens_the_menu_with_it()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final String[] whenTheMenuOpens = new String[1];
        final EmojiTextViewLinks bubble = row(activity, whenTheMenuOpens);
        final List<String> opened = new ArrayList<>();
        bubble.setAutoLinkOnClickListener((mode, matched) -> opened.add(matched.trim()));

        longPress(bubble, TWO_LINKS.indexOf(SECOND) + 4);
        assertNotNull("the long press opened the menu", whenTheMenuOpens[0]);
        assertEquals(SECOND, whenTheMenuOpens[0].trim());
        assertEquals(SECOND, AirMessageLinks.linkToCopy(TWO_LINKS, whenTheMenuOpens[0]));

        // The finger lifts: the link does not open over the menu, and nothing is held down any more.
        touch(bubble, TWO_LINKS.indexOf(SECOND) + 4, MotionEvent.ACTION_UP);
        assertEquals(Collections.emptyList(), opened);
        assertNull(bubble.pressedLinkText());
        assertFalse(bubble.isPressed());
    }

    @Test
    public void a_tap_on_a_link_still_opens_it()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final String[] whenTheMenuOpens = {"not opened"};
        final EmojiTextViewLinks bubble = row(activity, whenTheMenuOpens);
        final List<String> opened = new ArrayList<>();
        bubble.setAutoLinkOnClickListener((mode, matched) -> opened.add(matched.trim()));

        // A long press before it does not keep the next tap from opening its link.
        longPress(bubble, TWO_LINKS.indexOf(FIRST) + 4);
        touch(bubble, TWO_LINKS.indexOf(FIRST) + 4, MotionEvent.ACTION_UP);
        touch(bubble, TWO_LINKS.indexOf(SECOND) + 4, MotionEvent.ACTION_DOWN);
        touch(bubble, TWO_LINKS.indexOf(SECOND) + 4, MotionEvent.ACTION_UP);
        assertEquals(Collections.singletonList(SECOND), opened);
        assertEquals(FIRST, whenTheMenuOpens[0]);
    }

    @Test
    public void a_long_press_beside_the_links_finds_none_and_copy_link_takes_the_first()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final String[] whenTheMenuOpens = {"not opened"};
        final EmojiTextViewLinks bubble = row(activity, whenTheMenuOpens);

        longPress(bubble, TWO_LINKS.indexOf("then") + 1);
        assertNull(whenTheMenuOpens[0]);
        assertEquals(FIRST, AirMessageLinks.linkToCopy(TWO_LINKS, whenTheMenuOpens[0]));
        // Nor does a row without a text, or no row.
        assertNull(AirMessagePopup.pressedLink(new View(activity)));
        assertNull(AirMessagePopup.pressedLink(null));
    }

    @Test
    public void a_link_selected_but_not_held_down_is_not_pressed()
    {
        final EmojiTextViewLinks bubble = bubble(ApplicationProvider.getApplicationContext(), TWO_LINKS);
        Selection.setSelection((Spannable) bubble.getText(), TWO_LINKS.indexOf(SECOND),
                               TWO_LINKS.indexOf(SECOND) + SECOND.length());
        assertNull(bubble.pressedLinkText());
        bubble.setPressed(true);
        assertEquals(SECOND, bubble.pressedLinkText());
    }

    @Test
    public void a_long_press_on_a_link_of_a_caption_opens_the_menu_with_it()
    {
        final String words = "first me@example.com then https://khandaq.org/u end";
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final String[] whenTheMenuOpens = new String[1];
        final EmojiTextViewLinks caption = captionRow(activity, whenTheMenuOpens);
        final View entry = (View) caption.getParent();
        ChatCaptionHelper.show_caption(entry, words);
        shadowOf(Looper.getMainLooper()).idle();

        longPress(caption, words.indexOf("khandaq.org") + 2);
        assertEquals("https://khandaq.org/u", whenTheMenuOpens[0]);
        assertEquals("https://khandaq.org/u", AirMessageLinks.linkToCopy(words, whenTheMenuOpens[0]));
        // The finger lifts: the link does not open over the menu.
        touch(caption, words.indexOf("khandaq.org") + 2, MotionEvent.ACTION_UP);
        assertNull(shadowOf(activity).getNextStartedActivity());

        // A tap on it asks first, as a tap on a link of a text does (AirLinkQuestion, whose words these tests do not
        // have: AirMessageMenuWiringTest checks the listener, the emulator the question).
    }

    @Test
    public void a_caption_without_a_link_leaves_its_touches_to_the_entry()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final String[] whenTheMenuOpens = {"not opened"};
        final EmojiTextViewLinks caption = captionRow(activity, whenTheMenuOpens);
        ChatCaptionHelper.show_caption((View) caption.getParent(), "Salam, brother");
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(caption.isLongClickable());
        assertFalse(caption.isClickable());

        // The finger is on the entry, through the caption: the menu opens, and no link is held down.
        longPress((View) caption.getParent(), 20f, 20f);
        assertNull(whenTheMenuOpens[0]);
    }

    /**
     * A message's row as the chat has it: the text inside the container, after other views; its long press is the
     * container's (the holders: layout_message_container.performLongClick), which asks the row for the pressed link
     * as AirMessagePopup.facts does.
     */
    private static EmojiTextViewLinks row(final Activity activity, final String[] whenTheMenuOpens)
    {
        final LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        row.addView(new TextView(activity));
        row.addView(body);
        body.addView(bubble(activity, FIRST));
        final EmojiTextViewLinks bubble = bubble(activity, TWO_LINKS);
        body.addView(bubble);
        row.setOnLongClickListener(v -> {
            whenTheMenuOpens[0] = AirMessagePopup.pressedLink(v);
            return true;
        });
        bubble.setOnLongClickListener(v -> row.performLongClick());
        activity.setContentView(row);
        shadowOf(Looper.getMainLooper()).idle();
        return bubble;
    }

    /** A bubble as the holders set it up (MessageListHolder_text_*, GroupMentionHelper). */
    private static EmojiTextViewLinks bubble(final Context context, final String text)
    {
        final EmojiTextViewLinks bubble = new EmojiTextViewLinks(context);
        bubble.setCustomRegex(TOXURL_PATTERN);
        bubble.addAutoLinkMode(ChatLinkModes.words());
        bubble.setAutoLinkText(text);
        return bubble;
    }

    /** The entry of a file with the view of its caption, which ChatCaptionHelper shows; its long press as in row(). */
    private static EmojiTextViewLinks captionRow(final Activity activity, final String[] whenTheMenuOpens)
    {
        return captionRow(activity, activity, whenTheMenuOpens);
    }

    /** The row made in {@code views}, a context over the activity's, shown on the activity. */
    private static EmojiTextViewLinks captionRow(final Activity activity, final Context views,
                                                 final String[] whenTheMenuOpens)
    {
        final LinearLayout entry = new LinearLayout(views);
        entry.setId(R.id.layout_message_container);
        final EmojiTextViewLinks caption = caption(views);
        entry.addView(caption);
        entry.setOnLongClickListener(v -> {
            whenTheMenuOpens[0] = AirMessagePopup.pressedLink(v);
            return true;
        });
        activity.setContentView(entry);
        return caption;
    }

    /** The view of a caption as the layouts of a file have it (no autoLink of the system, AirMessageMenuWiringTest). */
    private static EmojiTextViewLinks caption(final Context context)
    {
        final EmojiTextViewLinks caption = new AirEntryTextView(context);
        caption.setId(R.id.ft_caption_text);
        return caption;
    }

    /** The finger down on the character at {@code offset} and held there past the long press's time. */
    private static void longPress(final EmojiTextViewLinks bubble, final int offset)
    {
        touch(bubble, offset, MotionEvent.ACTION_DOWN);
        holdOn();
    }

    /** The finger down at ({@code x}, {@code y}) of {@code view} and held there past the long press's time. */
    private static void longPress(final View view, final float x, final float y)
    {
        touch(view, x, y, MotionEvent.ACTION_DOWN);
        holdOn();
    }

    private static void holdOn()
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ViewConfiguration.getLongPressTimeout() + 100L));
    }

    /** A touch on the character at {@code offset}, where the bubble lays it out. */
    private static void touch(final EmojiTextViewLinks bubble, final int offset, final int action)
    {
        final Layout layout = bubble.getLayout();
        assertNotNull(layout);
        final int line = layout.getLineForOffset(offset);
        final float x = (layout.getPrimaryHorizontal(offset) + layout.getPrimaryHorizontal(offset + 1)) / 2f
                        + bubble.getTotalPaddingLeft();
        final float y = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f + bubble.getTotalPaddingTop();
        touch(bubble, x, y, action);
    }

    private static void touch(final View view, final float x, final float y, final int action)
    {
        final long now = SystemClock.uptimeMillis();
        final MotionEvent event = MotionEvent.obtain(now, now, action, x, y, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
    }
}
