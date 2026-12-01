package com.zoffcc.applications.trifa;

import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.URLSpan;
import android.text.util.Linkify;

import androidx.annotation.Nullable;

import com.luseen.autolinklibrary.AutoLinkMode;
import com.luseen.autolinklibrary.EmojiTextViewLinks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXURL_PATTERN;

/**
 * KHANDAQ (owner task 1, copy link): the links of a message's words, for Copy link of its menu (AirMessagePopup), as
 * iOS (ChatMessageLinks) and the desktop offer it. A link is what the bubble shows as one: of a text, found as the
 * bubble finds it (WebAddress, EmojiTextViewLinks.regexOf with the tox: pattern the holders set), a web address, an
 * e-mail address, a tox: ID; of a caption, what its view links itself (Linkify), copied up to where a web address of a
 * text ends: the view takes a sign at the end of the words into the link, and leaves out the bracket an address closes.
 * A hashtag or a mention is a word, not a link. Copy link takes the link pressed when it is one of the words', else the
 * first, as the message writes it: nothing is encoded.
 */
final class AirMessageLinks
{
    private static final Pattern EMAIL = Pattern.compile(EmojiTextViewLinks.regexOf(AutoLinkMode.MODE_EMAIL, null));
    /** A tox: ID: the match without the space before it, and only with something after "tox:". */
    private static final Pattern TOX = Pattern.compile(
            EmojiTextViewLinks.regexOf(AutoLinkMode.MODE_CUSTOM, TOXURL_PATTERN));
    /** A link of a caption that goes on after its host. */
    private static final Pattern AFTER_HOST = Pattern.compile("(?:\\w+://)?+[^/?#]*[/?#]");
    private static final int TOX_SCHEME_LENGTH = "tox:".length();

    private AirMessageLinks()
    {
    }

    /** The links of a text in the order they stand; what two patterns find (a mail in a web address) once. */
    static List<String> links(@Nullable final String text)
    {
        if (text == null || text.isEmpty())
        {
            return Collections.emptyList();
        }
        final List<int[]> found = new ArrayList<>(WebAddress.find(text));
        final Matcher email = EMAIL.matcher(text);
        while (email.find())
        {
            found.add(new int[]{email.start(), email.end()});
        }
        final Matcher tox = TOX.matcher(text);
        while (tox.find())
        {
            final int start = tox.start() + (Character.isWhitespace(text.charAt(tox.start())) ? 1 : 0);
            if (tox.end() - start > TOX_SCHEME_LENGTH)
            {
                found.add(new int[]{start, tox.end()});
            }
        }
        // The first to start wins, the longer of two that start together; a link inside it is the same link.
        Collections.sort(found, (a, b) -> (a[0] != b[0]) ? Integer.compare(a[0], b[0]) : Integer.compare(b[1], a[1]));
        final List<String> links = new ArrayList<>();
        int end = -1;
        for (final int[] range : found)
        {
            if (range[0] >= end)
            {
                links.add(text.substring(range[0], range[1]));
                end = range[1];
            }
        }
        return links;
    }

    /**
     * The links of a caption in the order they stand, from what the view shows of each (android:autoLink="web",
     * message_list_ft_*) to what is copied.
     */
    static Map<String, String> captionLinks(@Nullable final String caption)
    {
        if (caption == null || caption.isEmpty())
        {
            return Collections.emptyMap();
        }
        final Spannable words = new SpannableString(caption);
        Linkify.addLinks(words, Linkify.WEB_URLS);
        final URLSpan[] spans = words.getSpans(0, words.length(), URLSpan.class);
        Arrays.sort(spans, (a, b) -> Integer.compare(words.getSpanStart(a), words.getSpanStart(b)));
        final Map<String, String> links = new LinkedHashMap<>();
        for (final URLSpan span : spans)
        {
            final int start = words.getSpanStart(span);
            final String shown = caption.substring(start, words.getSpanEnd(span));
            // A host alone ends where the view ends it: "example.com,then" is not all address.
            final String within = AFTER_HOST.matcher(shown).lookingAt() ? caption : caption.substring(0, start) + shown;
            links.put(shown, caption.substring(start, WebAddress.endOf(within, start)));
        }
        return links;
    }

    /**
     * The link Copy link takes from the words of a message (a text, or the caption of a file): the one in
     * {@code pressed} (the words of the link held down, EmojiTextViewLinks.pressedLinkText) when it is one of theirs,
     * else the first; null when they have none, and then the menu has no Copy link.
     */
    @Nullable
    static String linkToCopy(@Nullable final String words, final boolean caption, @Nullable final String pressed)
    {
        if (caption)
        {
            final Map<String, String> links = captionLinks(words);
            final String held = links.get(pressed);
            return (held != null || links.isEmpty()) ? held : links.values().iterator().next();
        }
        final List<String> links = links(words);
        if (links.isEmpty())
        {
            return null;
        }
        final List<String> held = links(pressed);
        if (!held.isEmpty() && links.contains(held.get(0)))
        {
            return held.get(0);
        }
        return links.get(0);
    }
}
