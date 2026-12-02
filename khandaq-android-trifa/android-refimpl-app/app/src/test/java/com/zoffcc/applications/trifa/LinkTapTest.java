package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.view.MotionEvent;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.luseen.autolinklibrary.AutoLinkMode;
import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (links in the words, 0.2.99): the bubble shows as a link, and opens on a tap, the whole web address and
 * nothing after it or before it. "https://example.com/page!" was shown and opened as "https://example", and
 * "(https://example.com/page)" opened with its bracket.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LinkTapTest
{
    private static final String PAGE = "https://example.com/page";

    @BeforeClass
    public static void installTheSet()
    {
        EmojiManager.install(new GoogleEmojiProvider());
    }

    @Test
    public void the_bubble_shows_the_links_of_the_shared_vectors() throws Exception
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final List<String> failures = new ArrayList<>();
        for (final JsonElement e : WebAddressVectors.cases())
        {
            final JsonObject c = e.getAsJsonObject();
            final EmojiTextViewLinks bubble = bubble(activity, c.get("text").getAsString(), AutoLinkMode.MODE_URL);
            final List<String> shown = shownLinks(bubble);
            if (!WebAddressVectors.links(c).equals(shown))
            {
                failures.add(c.get("id").getAsString() + ": " + WebAddressVectors.links(c) + " but was " + shown);
            }
        }
        assertEquals(Collections.emptyList(), failures);
    }

    @Test
    public void a_tap_on_a_link_with_an_exclamation_mark_after_it_opens_the_whole_address()
    {
        assertEquals(Collections.singletonList(PAGE), opened("Salam, look " + PAGE + "! Then write.", PAGE));
        assertEquals(Collections.singletonList("https://www.example.com/news"),
                     opened("look www.example.com/news…", "www.example.com/news"));
        assertEquals(Collections.singletonList("https://example.com/?t=YWJj=="),
                     opened("look https://example.com/?t=YWJj==", "https://example.com/?t=YWJj=="));
    }

    @Test
    public void a_tap_on_a_link_in_brackets_opens_it_without_them()
    {
        assertEquals(Collections.singletonList(PAGE), opened("(" + PAGE + ")", PAGE));
        assertEquals(Collections.singletonList("https://example.com/Halal_(food)"),
                     opened("look https://example.com/Halal_(food).", "https://example.com/Halal_(food)"));
    }

    @Test
    public void a_tap_on_the_sign_after_a_link_opens_nothing()
    {
        final List<String> opened = new ArrayList<>();
        final String words = "look " + PAGE + "! Then write.";
        final EmojiTextViewLinks bubble = shown(words, opened);
        tap(bubble, words.indexOf('!') + 1);
        tap(bubble, words.indexOf("look"));
        assertEquals(Collections.emptyList(), opened);
        tap(bubble, words.indexOf("page") + 2);
        assertEquals(Collections.singletonList(PAGE), opened);
    }

    @Test
    public void the_mail_the_hashtags_and_the_mentions_are_found_as_before()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final EmojiTextViewLinks bubble = bubble(activity, "#news " + PAGE + "! me@example.org @isa",
                                                 AutoLinkMode.MODE_URL, AutoLinkMode.MODE_EMAIL,
                                                 AutoLinkMode.MODE_HASHTAG, AutoLinkMode.MODE_MENTION);
        final List<String> shown = new ArrayList<>();
        for (final String link : shownLinks(bubble))
        {
            shown.add(link.trim());
        }
        assertEquals(Arrays.asList("#news", PAGE, "me@example.org", "@isa"), shown);
    }

    /** What a tap on {@code link} of {@code words} opens, as the holders open what the bubble gives them. */
    private static List<String> opened(final String words, final String link)
    {
        final List<String> opened = new ArrayList<>();
        final EmojiTextViewLinks bubble = shown(words, opened);
        tap(bubble, words.indexOf(link) + link.length() - 2);
        return opened;
    }

    private static EmojiTextViewLinks shown(final String words, final List<String> opened)
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final EmojiTextViewLinks bubble = bubble(activity, words, AutoLinkMode.MODE_URL);
        bubble.setAutoLinkOnClickListener((mode, matched) -> {
            assertEquals(AutoLinkMode.MODE_URL, mode);
            opened.add(AirLinkQuestion.withScheme(matched.replaceFirst("^\\s", "")));
        });
        activity.setContentView(bubble);
        shadowOf(Looper.getMainLooper()).idle();
        return bubble;
    }

    private static EmojiTextViewLinks bubble(final Activity activity, final String words, final AutoLinkMode... modes)
    {
        final EmojiTextViewLinks bubble = new EmojiTextViewLinks(activity);
        bubble.addAutoLinkMode(modes);
        bubble.setAutoLinkText(words);
        return bubble;
    }

    /** The words of the links the bubble shows, in the order they stand. */
    private static List<String> shownLinks(final EmojiTextViewLinks bubble)
    {
        final List<String> links = new ArrayList<>();
        if (!(bubble.getText() instanceof Spanned))
        {
            return links;
        }
        final Spanned shown = (Spanned) bubble.getText();
        final ClickableSpan[] spans = shown.getSpans(0, shown.length(), ClickableSpan.class);
        Arrays.sort(spans, (a, b) -> Integer.compare(shown.getSpanStart(a), shown.getSpanStart(b)));
        for (final ClickableSpan span : spans)
        {
            links.add(shown.subSequence(shown.getSpanStart(span), shown.getSpanEnd(span)).toString());
        }
        return links;
    }

    /** A tap on the character at {@code offset}, where the bubble lays it out. */
    private static void tap(final EmojiTextViewLinks bubble, final int offset)
    {
        final Layout layout = bubble.getLayout();
        assertNotNull(layout);
        final int line = layout.getLineForOffset(offset);
        final float x = (layout.getPrimaryHorizontal(offset) + layout.getPrimaryHorizontal(offset + 1)) / 2f
                        + bubble.getTotalPaddingLeft();
        final float y = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f + bubble.getTotalPaddingTop();
        for (final int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP})
        {
            final long now = SystemClock.uptimeMillis();
            final MotionEvent event = MotionEvent.obtain(now, now, action, x, y, 0);
            bubble.dispatchTouchEvent(event);
            event.recycle();
        }
    }
}
