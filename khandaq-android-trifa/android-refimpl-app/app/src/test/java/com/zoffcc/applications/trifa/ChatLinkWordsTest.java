package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.text.Spanned;
import android.text.style.ClickableSpan;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;

import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXURL_PATTERN;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/LINKS.md section 16, decision X-4 of 10.12.2026): the words of a message link what section 16 names, a
 * web address (and an e-mail address and the app's own links, as the other clients keep them). Android linked every
 * #hashtag to twitter.com/hashtag and every @word of a chat to twitter.com (AutoLinkMode.MODE_HASHTAG, MODE_MENTION):
 * no other client did, and a tap sent the person to a site nobody chose. The shared vectors (tools/links/
 * url_end_vectors.json) now hold texts with hashtags and @words; every bubble sets its modes from ChatLinkModes.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ChatLinkWordsTest
{
    private static final String MAIN = "src/main/java/com/zoffcc/applications/trifa/";
    /** A word that is an e-mail address: something, @, and something with a dot, no @word, no web address. */
    private static final Pattern MAIL = Pattern.compile("(?!https?://|www\\.|pic\\.)[^@\\s:/]+@[^@\\s]+\\.[^@\\s]+");

    @Rule
    public final Screens screens = new Screens();

    @BeforeClass
    public static void installTheSet()
    {
        EmojiManager.install(new GoogleEmojiProvider());
    }

    @Test
    public void the_words_of_a_message_link_what_the_shared_vectors_say() throws Exception
    {
        final Activity activity = screens.build(Activity.class).setup().get();
        final List<String> failures = new ArrayList<>();
        for (final JsonElement e : WebAddressVectors.cases())
        {
            final JsonObject c = e.getAsJsonObject();
            final EmojiTextViewLinks bubble = new EmojiTextViewLinks(activity);
            bubble.setCustomRegex(TOXURL_PATTERN);
            bubble.addAutoLinkMode(ChatLinkModes.words());
            bubble.setAutoLinkText(c.get("text").getAsString());
            // An e-mail address stays a link, as on the other clients (section 16); the vectors are web addresses.
            final List<String> shown = new ArrayList<>();
            for (final String link : shownLinks(bubble))
            {
                if (!MAIL.matcher(link.trim()).matches())
                {
                    shown.add(link);
                }
            }
            if (!WebAddressVectors.links(c).equals(shown))
            {
                failures.add(c.get("id").getAsString() + ": " + WebAddressVectors.links(c) + " but was " + shown);
            }
        }
        assertEquals(Collections.emptyList(), failures);
    }

    @Test
    public void the_words_of_a_group_link_no_hashtag() throws Exception
    {
        // The group's own binding (GroupMentionHelper.bindMessageText), with no group: no member's @handle is known,
        // so an @word is a word as any other. A member's mention opens the member (DESIGN-group-contacts-private-
        // mentions.md) and is none of these cases.
        final Activity activity = screens.build(Activity.class).setup().get();
        final List<String> failures = new ArrayList<>();
        for (final String id : new String[]{"hashtag-and-mention", "hashtags-alone", "mentions-alone",
                                            "hashtag-in-an-address"})
        {
            final JsonObject c = vector(id);
            final EmojiTextViewLinks bubble = new EmojiTextViewLinks(activity);
            GroupMentionHelper.bindMessageText(bubble, GroupMentionHelper.parse(c.get("text").getAsString()), null,
                                               null, (mode, matched) -> {
                    });
            final List<String> shown = new ArrayList<>();
            for (final String link : shownLinks(bubble))
            {
                if (!link.trim().startsWith("@"))
                {
                    shown.add(link);
                }
            }
            if (!WebAddressVectors.links(c).equals(shown))
            {
                failures.add(id + ": " + WebAddressVectors.links(c) + " but was " + shown);
            }
        }
        assertEquals(Collections.emptyList(), failures);
    }

    @Test
    public void no_bubble_links_a_hashtag_or_an_at_word_to_twitter() throws Exception
    {
        final File dir = new File(new File(MAIN).isDirectory() ? MAIN : "app/" + MAIN);
        final File[] sources = dir.listFiles((d, name) -> name.endsWith(".java"));
        assertNotNull(sources);
        final Pattern call = Pattern.compile("addAutoLinkMode\\(([^;]*?)\\);", Pattern.DOTALL);
        int calls = 0;
        for (final File f : sources)
        {
            final String code = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            final String name = f.getName();
            assertFalse(name, code.contains("\"https://twitter.com/"));
            assertFalse(name, code.contains("MODE_HASHTAG"));
            if (!name.equals("ChatLinkModes.java") && !name.equals("GroupMessageBubbleTextHelper.java"))
            {
                assertFalse(name, code.contains("MODE_MENTION"));
            }
            final Matcher m = call.matcher(code);
            while (m.find())
            {
                final String modes = m.group(1).trim();
                calls++;
                assertTrue(name + ": " + modes, modes.startsWith("ChatLinkModes.")
                                                || modes.equals("AutoLinkMode.MODE_URL"));
            }
        }
        // The bubbles of the chats, groups and conferences, the files, a long text, a caption, and three of errors.
        assertTrue(String.valueOf(calls), calls >= 17);
        // A group's @handle opens the member, nothing else.
        final String group = new String(Files.readAllBytes(new File(dir, "GroupMessageBubbleTextHelper.java").toPath()),
                                        StandardCharsets.UTF_8);
        final int mention = group.indexOf("else if (autoLinkMode == AutoLinkMode.MODE_MENTION)");
        assertTrue(mention > 0 && group.indexOf("GroupMentionHelper.openMentionFromMatchedText(", mention) > mention);
    }

    private static JsonObject vector(final String id) throws Exception
    {
        for (final JsonElement e : WebAddressVectors.cases())
        {
            if (id.equals(e.getAsJsonObject().get("id").getAsString()))
            {
                return e.getAsJsonObject();
            }
        }
        throw new AssertionError("no vector " + id);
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
}
