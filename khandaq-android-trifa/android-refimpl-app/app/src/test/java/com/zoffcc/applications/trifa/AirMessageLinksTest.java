package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Layout;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.text.style.URLSpan;
import android.text.util.Linkify;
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
        assertNull(AirMessageLinks.linkToCopy("Salam, brother", false, null));
        assertNull(AirMessageLinks.linkToCopy(null, false, FIRST));
        assertNull(AirMessageLinks.linkToCopy("   ", false, " " + FIRST));
    }

    @Test
    public void copy_link_takes_the_link_held_down_else_the_first()
    {
        assertEquals(SECOND, AirMessageLinks.linkToCopy(TWO_LINKS, false, SECOND));
        assertEquals(FIRST, AirMessageLinks.linkToCopy(TWO_LINKS, false, FIRST));
        // The words of the pressed link, as the bubble matched them: the space before a tox: ID with it.
        final String tox = "tox:56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5";
        assertEquals(tox, AirMessageLinks.linkToCopy(TWO_LINKS + " " + tox, false, " " + tox));
        // Not on a link, on a hashtag, or on a link these words do not have (a quote's): the first.
        assertEquals(FIRST, AirMessageLinks.linkToCopy(TWO_LINKS, false, null));
        assertEquals(FIRST, AirMessageLinks.linkToCopy(TWO_LINKS, false, " #links"));
        assertEquals(FIRST, AirMessageLinks.linkToCopy(TWO_LINKS, false, " https://elsewhere.example/q"));
    }

    @Test
    public void the_link_is_copied_as_the_message_writes_it()
    {
        final String written = "https://example.com/a%20b?q=1&r=[2]#top";
        assertEquals(written, AirMessageLinks.linkToCopy("look: " + written, false, null));
        assertEquals("http://Example.COM/Path", AirMessageLinks.linkToCopy("at http://Example.COM/Path", false, null));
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
            final String words = shown.subSequence(shown.getSpanStart(span), shown.getSpanEnd(span)).toString().trim();
            if (!words.startsWith("#") && !words.startsWith("@"))
            {
                shownLinks.add(words);
            }
        }
        Collections.sort(shownLinks);
        final List<String> links = new ArrayList<>(AirMessageLinks.links(text));
        Collections.sort(links);
        assertEquals(shownLinks, links);
    }

    @Test
    public void the_links_of_a_caption_are_the_ones_its_view_shows()
    {
        // Its view links web addresses itself, a bare domain too; a mail address, a tox: ID and a hashtag stay words.
        final String words = "Salam " + BARE + ", me@example.com #links tox:56A1 and https://khandaq.org/u now";
        final List<String> shownLinks = new ArrayList<>();
        final EmojiTextViewLinks view = caption(ApplicationProvider.getApplicationContext());
        view.setText(words);
        final Spanned shown = (Spanned) view.getText();
        for (final ClickableSpan span : shown.getSpans(0, shown.length(), ClickableSpan.class))
        {
            shownLinks.add(shown.subSequence(shown.getSpanStart(span), shown.getSpanEnd(span)).toString());
        }
        Collections.sort(shownLinks);
        assertEquals(Arrays.asList(BARE, "https://khandaq.org/u"), shownLinks);
        assertEquals(Arrays.asList(BARE, "https://khandaq.org/u"),
                     new ArrayList<>(AirMessageLinks.captionLinks(words).keySet()));

        assertEquals("https://khandaq.org/u", AirMessageLinks.linkToCopy(words, true, "https://khandaq.org/u"));
        assertEquals(BARE, AirMessageLinks.linkToCopy(words, true, null));
        assertEquals(BARE, AirMessageLinks.linkToCopy(words, true, "https://elsewhere.example/q"));
        assertNull(AirMessageLinks.linkToCopy("Salam, me@example.com #links", true, null));
        assertNull(AirMessageLinks.linkToCopy("", true, null));
        assertNull(AirMessageLinks.linkToCopy(null, true, null));
    }

    @Test
    public void a_link_of_a_caption_is_copied_without_the_signs_of_the_sentence()
    {
        final String page = "https://khandaq.org/u";
        for (final String sign : Arrays.asList(".", ",", "!", ")", "?", ";", ":",
                                               "\u2026", "\u00bb", "\u060c", ").", "!!"))
        {
            assertCopied(page, "look " + page + sign);
            assertCopied(page, "look " + page + sign + " Then");
            assertCopied(BARE, "look " + BARE + sign);
            assertCopied("khandaq.org", "look khandaq.org" + sign);
        }
        assertCopied("khandaq.org", "look khandaq.org,then");
        assertCopied("https://khandaq.org", "look https://khandaq.org,then");
    }

    @Test
    public void a_link_of_a_caption_is_copied_with_all_that_is_its_own()
    {
        for (final String link : Arrays.asList("https://example.com/Halal_(food)", "example.com/Halal_(food)",
                                               "https://example.com/?t=YWJj==", "https://example.com/?q=",
                                               "https://example.com/?a=1&b=2", "https://example.com/a[0]"))
        {
            assertCopied(link, "look " + link);
            assertCopied(link, "look " + link + " and more");
            assertCopied(link, "look " + link + ".");
            assertCopied(link, "(look " + link + ")");
        }
    }

    /** Copy link of the caption {@code words} takes {@code link}, held down or not; the view shows it as before. */
    private static void assertCopied(final String link, final String words)
    {
        final EmojiTextViewLinks view = caption(ApplicationProvider.getApplicationContext());
        view.setText(words);
        final Spanned shown = (Spanned) view.getText();
        final ClickableSpan[] spans = shown.getSpans(0, shown.length(), ClickableSpan.class);
        assertEquals(words, 1, spans.length);
        final String held = shown.subSequence(shown.getSpanStart(spans[0]), shown.getSpanEnd(spans[0])).toString();
        final Spannable system = new SpannableString(words);
        Linkify.addLinks(system, Linkify.WEB_URLS);
        final URLSpan systemSpan = system.getSpans(0, system.length(), URLSpan.class)[0];
        assertEquals(words, words.substring(system.getSpanStart(systemSpan), system.getSpanEnd(systemSpan)), held);
        assertEquals(words, link, AirMessageLinks.linkToCopy(words, true, held));
        assertEquals(words, link, AirMessageLinks.linkToCopy(words, true, null));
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
        assertEquals(SECOND, AirMessageLinks.linkToCopy(TWO_LINKS, false, whenTheMenuOpens[0]));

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
        assertEquals(FIRST, AirMessageLinks.linkToCopy(TWO_LINKS, false, whenTheMenuOpens[0]));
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
        final String words = "first " + BARE + " then https://khandaq.org/u end";
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final String[] whenTheMenuOpens = new String[1];
        final EmojiTextViewLinks caption = captionRow(activity, whenTheMenuOpens);
        final View entry = (View) caption.getParent();
        ChatCaptionHelper.show_caption(entry, words);
        shadowOf(Looper.getMainLooper()).idle();

        longPress(caption, words.indexOf("khandaq.org") + 2);
        assertEquals("https://khandaq.org/u", whenTheMenuOpens[0]);
        assertEquals("https://khandaq.org/u", AirMessageLinks.linkToCopy(words, true, whenTheMenuOpens[0]));
        // The finger lifts: the link does not open over the menu.
        touch(caption, words.indexOf("khandaq.org") + 2, MotionEvent.ACTION_UP);
        assertNull(shadowOf(activity).getNextStartedActivity());

        // A tap on it still opens it.
        touch(caption, words.indexOf("khandaq.org") + 2, MotionEvent.ACTION_DOWN);
        touch(caption, words.indexOf("khandaq.org") + 2, MotionEvent.ACTION_UP);
        assertEquals("https://khandaq.org/u", shadowOf(activity).getNextStartedActivity().getDataString());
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
        bubble.addAutoLinkMode(AutoLinkMode.MODE_URL, AutoLinkMode.MODE_EMAIL, AutoLinkMode.MODE_HASHTAG,
                               AutoLinkMode.MODE_MENTION, AutoLinkMode.MODE_CUSTOM);
        bubble.setAutoLinkText(text);
        return bubble;
    }

    /** The entry of a file with the view of its caption, which ChatCaptionHelper shows; its long press as in row(). */
    private static EmojiTextViewLinks captionRow(final Activity activity, final String[] whenTheMenuOpens)
    {
        final LinearLayout entry = new LinearLayout(activity);
        entry.setId(R.id.layout_message_container);
        final EmojiTextViewLinks caption = caption(activity);
        entry.addView(caption);
        entry.setOnLongClickListener(v -> {
            whenTheMenuOpens[0] = AirMessagePopup.pressedLink(v);
            return true;
        });
        activity.setContentView(entry);
        return caption;
    }

    /** The view of a caption as the layouts of a file have it (android:autoLink="web", AirMessageMenuWiringTest). */
    private static EmojiTextViewLinks caption(final Context context)
    {
        final EmojiTextViewLinks caption = new AirEntryTextView(context);
        caption.setId(R.id.ft_caption_text);
        caption.setAutoLinkMask(Linkify.WEB_URLS);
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
