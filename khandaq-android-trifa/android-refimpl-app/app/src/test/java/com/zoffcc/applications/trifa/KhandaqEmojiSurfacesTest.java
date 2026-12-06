package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vanniktech.emoji.emoji.Emoji;
import com.vanniktech.emoji.emoji.EmojiCategory;
import com.vanniktech.emoji.google.GoogleEmojiProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 27, docs/DESIGN-emoji.md): what the picker of the app offers, against the classes of
 * tools/emoji/emoji_vectors.json, with Hide emoji of living beings off and on: every emoji and every skin-tone variant
 * the rules offer, and nothing else. Written against what the app had before the rules too, so that it runs on the old
 * code. The library is the set tools/emoji/sources/android_emoji_google_0.9.0.txt was read from.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class KhandaqEmojiSurfacesTest
{
    private static final String VECTORS = "../../../tools/emoji/emoji_vectors.json";
    private static final String SNAPSHOT = "../../../tools/emoji/sources/android_emoji_google_0.9.0.txt";

    private final Map<String, String> kinds = new HashMap<>();
    private boolean hidingBefore;

    @Before
    public void read() throws IOException
    {
        final File file = new File(VECTORS);
        assertTrue("read from the repository: " + file.getAbsolutePath(), file.isFile());
        final JsonObject vectors = JsonParser.parseString(
                new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
        for (final Map.Entry<String, JsonElement> kind : vectors.getAsJsonObject("classes").entrySet())
        {
            for (final JsonElement item : kind.getValue().getAsJsonArray())
            {
                kinds.put(item.getAsString(), kind.getKey());
            }
        }
        hidingBefore = MainActivity.PREF__hide_living_being_emoji;
    }

    @After
    public void restore()
    {
        MainActivity.PREF__hide_living_being_emoji = hidingBefore;
    }

    /** The class of the emoji in the vectors, in any spelling: the rules read an emoji without its selectors. */
    private String kind(final String emoji)
    {
        final String bare = emoji.replace("️", "");
        String kind = kinds.get(emoji);
        if (kind == null)
        {
            kind = kinds.get(bare);
        }
        if (kind == null)
        {
            kind = kinds.get(bare + "️");
        }
        assertTrue(emoji + " is among the vectors", kind != null);
        return kind;
    }

    /** Every emoji the picker offers, with the variants of its skin-tone popup. */
    private static List<String> offered(final boolean hiding)
    {
        MainActivity.PREF__hide_living_being_emoji = hiding;
        final List<String> out = new ArrayList<>();
        for (final EmojiCategory category : new KhandaqGoogleEmojiProvider().getCategories())
        {
            for (final Emoji emoji : category.getEmojis())
            {
                out.add(emoji.getUnicode());
                for (final Emoji variant : emoji.getVariants())
                {
                    out.add(variant.getUnicode());
                }
            }
        }
        return out;
    }

    /** Every emoji of the library, with its variants. */
    private static List<String> library()
    {
        final List<String> out = new ArrayList<>();
        for (final EmojiCategory category : new GoogleEmojiProvider().getCategories())
        {
            for (final Emoji emoji : category.getEmojis())
            {
                out.add(emoji.getUnicode());
                for (final Emoji variant : emoji.getVariants())
                {
                    out.add(variant.getUnicode());
                }
            }
        }
        return out;
    }

    @Test
    public void theLibraryIsTheSetTheVectorsWereReadFrom() throws IOException
    {
        final List<String> snapshot = new ArrayList<>();
        for (final String line : Files.readAllLines(new File(SNAPSHOT).toPath(), StandardCharsets.UTF_8))
        {
            if (line.isEmpty() || line.startsWith("#"))
            {
                continue;
            }
            final StringBuilder emoji = new StringBuilder();
            for (final String code : line.split("\t")[2].split(" "))
            {
                emoji.appendCodePoint(Integer.parseInt(code, 16));
            }
            snapshot.add(emoji.toString());
        }
        assertEquals(library(), snapshot);
    }

    @Test
    public void thePickerOffersNoRemovedEmoji()
    {
        final List<String> removed = new ArrayList<>();
        for (final String emoji : offered(false))
        {
            if ("removed".equals(kind(emoji)))
            {
                removed.add(emoji);
            }
        }
        assertEquals("removed in the picker", new ArrayList<String>(), removed);
    }

    @Test
    public void thePickerOffersNoLivingBeingWhileTheSettingIsOn()
    {
        final List<String> hidden = new ArrayList<>();
        final List<String> offered = offered(true);
        for (final String emoji : offered)
        {
            if (!"shown".equals(kind(emoji)))
            {
                hidden.add(emoji);
            }
        }
        assertEquals("removed or living in the picker with the setting on", new ArrayList<String>(), hidden);
    }

    /** Nothing the rules offer is missing: hands, hearts and plants stay with the setting on. */
    @Test
    public void thePickerOffersEverythingTheRulesOffer()
    {
        for (final boolean hiding : new boolean[]{false, true})
        {
            final Set<String> offered = new LinkedHashSet<>(offered(hiding));
            final List<String> missing = new ArrayList<>();
            for (final String emoji : library())
            {
                final String kind = kind(emoji);
                final boolean rulesOffer = hiding ? "shown".equals(kind) : !"removed".equals(kind);
                if (rulesOffer && !offered.contains(emoji))
                {
                    missing.add(emoji);
                }
            }
            assertEquals("missing with the setting " + (hiding ? "on" : "off"), new ArrayList<String>(), missing);
        }
        assertTrue(offered(true).containsAll(Arrays.asList("👍", "🤲", "🙏", "❤️", "🌹", "🔥")));
    }

    @Test
    public void theQuickReactionsAreThoseOfTheVectors()
    {
        assertArrayEquals(new String[]{"❤️", "👍", "👎", "😂", "😮", "😢", "🔥"},
                          HelperMessageReaction.quickReactions(false));
        assertArrayEquals(new String[]{"❤️", "👍", "👎", "🔥"}, HelperMessageReaction.quickReactions(true));
    }
}
