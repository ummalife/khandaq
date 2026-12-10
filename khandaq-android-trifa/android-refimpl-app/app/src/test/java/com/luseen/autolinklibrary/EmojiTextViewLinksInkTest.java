package com.luseen.autolinklibrary;

import android.app.Activity;
import android.graphics.Color;
import android.text.Spanned;
import android.text.TextPaint;

import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-17, 10.12.2026): a link of EmojiTextViewLinks is drawn in the inks its view has when it draws, as a
 * link of the system is, whenever they were given: the caption of a file is set before its entry gives it the inks of
 * its bubble, and its links stood in the red the view starts with. In this package: a link is pressed here.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class EmojiTextViewLinksInkTest
{
    private static final int LINK = 0xFF0F1218;
    private static final int INK = 0xFF2B3340;
    private static final int PRESSED = 0xFF8A93A3;

    @BeforeClass
    public static void installTheSet()
    {
        EmojiManager.install(new GoogleEmojiProvider());
    }

    @Test
    public void a_link_takes_the_inks_given_after_its_words()
    {
        final EmojiTextViewLinks view = linked("see https://example.com/page and @amina");
        // Made in the red the view starts with, not underlined; given its inks only now.
        view.setUrlModeColor(LINK);
        view.setMentionModeColor(INK);
        view.setSelectedStateColor(PRESSED);
        view.enableUnderLine();

        final TouchableSpan link = span(view, "https://example.com/page");
        assertEquals(LINK, drawn(link).getColor());
        assertTrue(drawn(link).isUnderlineText());
        // A mention is of the ink and is not underlined (#102).
        final TouchableSpan mention = span(view, "@amina");
        assertEquals(INK, drawn(mention).getColor());
        assertFalse(drawn(mention).isUnderlineText());
    }

    @Test
    public void a_pressed_link_is_drawn_in_the_pressed_ink_of_now()
    {
        final EmojiTextViewLinks view = linked("see https://example.com/page");
        view.setUrlModeColor(LINK);
        view.setSelectedStateColor(PRESSED);
        final TouchableSpan link = span(view, "https://example.com/page");

        link.setPressed(true);
        assertEquals(PRESSED, drawn(link).getColor());
        link.setPressed(false);
        assertEquals(LINK, drawn(link).getColor());
        assertEquals(0, drawn(link).bgColor);
    }

    private static EmojiTextViewLinks linked(final String words)
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final EmojiTextViewLinks view = new EmojiTextViewLinks(activity);
        view.addAutoLinkMode(AutoLinkMode.MODE_URL, AutoLinkMode.MODE_MENTION);
        view.setAutoLinkText(words);
        final TextPaint before = drawn(span(view, words.substring(words.indexOf("https"), words.indexOf("page") + 4)));
        assertEquals(Color.RED, before.getColor());
        assertFalse(before.isUnderlineText());
        return view;
    }

    private static TouchableSpan span(final EmojiTextViewLinks view, final String linked)
    {
        final Spanned shown = (Spanned) view.getText();
        final int start = shown.toString().indexOf(linked);
        final TouchableSpan[] spans = shown.getSpans(start, start + linked.length(), TouchableSpan.class);
        assertEquals(linked, 1, spans.length);
        return spans[0];
    }

    private static TextPaint drawn(final TouchableSpan span)
    {
        final TextPaint paint = new TextPaint();
        paint.bgColor = Color.YELLOW;
        span.updateDrawState(paint);
        return paint;
    }
}
