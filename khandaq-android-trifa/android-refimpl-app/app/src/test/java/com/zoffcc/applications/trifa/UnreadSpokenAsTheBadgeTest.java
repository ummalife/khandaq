package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.LocaleList;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48, C; docs/PARITY.md APP-14): TalkBack says of the unread count of a row what its badge writes
 * (AirUi.countText): the count up to 99, "99+" past it, in the digits of the app's language, never a count past 99;
 * the words of every language take it as a text.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class UnreadSpokenAsTheBadgeTest
{
    private static final Pattern PLACEHOLDER = Pattern.compile("%(\\d+\\$)?[a-zA-Z]");

    @Test
    public void a_row_says_of_its_unread_count_what_its_badge_writes()
    {
        final Locale arabic = new Locale("ar");
        final Object[][] languages = {
                {"values", Locale.ENGLISH, "unread: "},
                {"values-ar", arabic, "\u063a\u064a\u0631 \u0645\u0642\u0631\u0648\u0621\u0629: "},
        };
        for (final Object[] language : languages)
        {
            final String folder = (String) language[0];
            final Locale locale = (Locale) language[1];
            final Context context = in(folder, locale);
            final NumberFormat digits = AppDigits.integerFormat(locale);
            for (final int count : new int[]{1, 99, 100, 1000})
            {
                final AirModel.Entry row = new AirModel.Entry("g1", AirModel.EntryKind.GROUP, "Bilal Rahman",
                                                              AirModel.Reach.group(6), "Are we on?",
                                                              AirModel.PreviewStyle.MESSAGE, null, "07:55", 0L, 0,
                                                              count, false, null, 0);
                final String spoken = AirUi.rowDescription(context, row);
                final String badge = AirUi.countText(context, count);
                assertEquals(folder + ", " + count, count > 99 ? digits.format(99) + "+" : digits.format(count), badge);
                assertTrue(folder + ", " + count + ": " + spoken, spoken.contains(language[2] + badge));
                if (count > 99)
                {
                    assertFalse(folder + " says the count: " + spoken, spoken.contains(digits.format(count)));
                }
            }
        }
        assertEquals("\u0669\u0669+", AirUi.countText(in("values-ar", arabic), 250));
    }

    @Test
    public void the_words_of_every_language_take_the_badge_as_a_text() throws Exception
    {
        final File[] folders = new File("src/main/res").listFiles((dir, name) -> name.startsWith("values"));
        assertNotNull(folders);
        int languages = 0;
        for (final File folder : folders)
        {
            final File file = new File(folder, "strings_air.xml");
            if (!file.isFile())
            {
                continue;
            }
            final NodeList strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                                                           .getElementsByTagName("string");
            for (int i = 0; i < strings.getLength(); i++)
            {
                final Element string = (Element) strings.item(i);
                if (!"air_unread_a11y".equals(string.getAttribute("name")))
                {
                    continue;
                }
                final Matcher placeholder = PLACEHOLDER.matcher(string.getTextContent());
                assertTrue(folder.getName(), placeholder.find());
                assertEquals(folder.getName(), "%1$s", placeholder.group());
                assertFalse(folder.getName() + " has a second placeholder", placeholder.find());
                languages++;
            }
        }
        assertTrue("the languages with the words: " + languages, languages >= 37);
    }

    /** A context with the words of {@code folder} over those of values/, in {@code locale}. */
    private static Context in(final String folder, final Locale locale)
    {
        final Map<String, String> words = AirNamesIsolatedTest.strings(folder);
        final Context base = ApplicationProvider.getApplicationContext();
        final Resources real = base.getResources();
        final Configuration configuration = new Configuration(real.getConfiguration());
        configuration.setLocales(new LocaleList(locale));
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), configuration)
        {
            @Override
            public CharSequence getText(final int id)
            {
                return word(words, id);
            }

            @Override
            public String getString(final int id)
            {
                return word(words, id);
            }

            @Override
            public String getString(final int id, final Object... args)
            {
                return String.format(locale, word(words, id), args);
            }

            @Override
            public Configuration getConfiguration()
            {
                return configuration;
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }

    private static String word(final Map<String, String> words, final int id)
    {
        final String name = BubbleTokens.name(R.string.class, id);
        final String word = name == null ? null : words.get(name);
        assertNotNull("no string " + name, word);
        return word;
    }
}
