package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (accessibility B, 22.12.2026, docs/SPOKEN.md): an Arabic, a Persian or an Urdu interface hears its own comma
 * between the parts TalkBack says of one thing, as its lines show it, not the Latin one; Japanese, Chinese, Urdu,
 * Bengali and Amharic hear their own full stop between two sentences.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SpokenPunctuationTest
{
    private static final String[] ARABIC_COMMA = {"values-ar", "values-fa", "values-ur"};
    private static final String COMMA = "\u060c ";

    @Test
    public void an_entry_of_the_chat_is_said_with_the_comma_of_the_language()
    {
        for (final String language : ARABIC_COMMA)
        {
            assertEquals(language, NameRules.isolate("Bilal Rahman") + COMMA + "9:41" + COMMA + "See you",
                         AirTranscript.spoken(in(language), "Bilal Rahman", "9:41", "", "See you", false,
                                              AirConversationModel.EntryStatus.NONE));
        }
        assertEquals(NameRules.isolate("Bilal Rahman") + ", 9:41, See you",
                     AirTranscript.spoken(in("values"), "Bilal Rahman", "9:41", "", "See you", false,
                                          AirConversationModel.EntryStatus.NONE));
    }

    @Test
    public void a_message_not_sent_is_said_with_the_comma_of_the_language()
    {
        for (final String language : ARABIC_COMMA)
        {
            final Context context = in(language);
            assertEquals(language, context.getString(R.string.air_delivery_failed) + COMMA + "See you",
                         AirChatSpeech.notSentWords(context, "See you"));
        }
        final Context english = in("values");
        assertEquals(english.getString(R.string.air_delivery_failed) + ", See you",
                     AirChatSpeech.notSentWords(english, "See you"));
    }

    @Test
    public void a_row_of_the_list_is_said_with_the_comma_of_the_language()
    {
        final AirModel.Entry row = new AirModel.Entry("g1", AirModel.EntryKind.GROUP, "Bilal Rahman",
                                                      AirModel.Reach.group(6), "Are we on?",
                                                      AirModel.PreviewStyle.MESSAGE, null, "07:55", 0L, 0, 0, false,
                                                      null, 0);
        for (final String language : ARABIC_COMMA)
        {
            final Context context = in(language);
            assertEquals(language, NameRules.isolate("Bilal Rahman") + COMMA + AirUi.reachText(context, row.reach)
                                   + COMMA + "Are we on?" + COMMA + "07:55",
                         AirUi.rowDescription(context, row));
        }
    }

    /** A language and its full stop, as its lines show it. */
    private static final String[][] FULL_STOPS = {
            {"values", ". "},
            {"values-ja", "\u3002"},
            {"values-zh-rCN", "\u3002"},
            {"values-ur", "\u06d4 "},
            {"values-bn", "\u0964 "},
            {"values-am", "\u1362 "},
    };

    /** The dot of a new version on Settings: the tab's name, then the offer as a sentence of its own. */
    @Test
    public void the_offer_on_settings_follows_its_name_with_the_full_stop_of_the_language()
    {
        for (final String[] language : FULL_STOPS)
        {
            final View settings = new View(in(language[0]));
            UpdateFlow.markSettings(settings, "Settings", "Version 0.3.0 is available", 0xff1c1b1f, 21, 53);
            assertEquals(language[0], "Settings" + language[1] + "Version 0.3.0 is available",
                         settings.getContentDescription().toString());
        }
    }

    /**
     * The band of a group says its name, then the line under it; a name that already ends a sentence of its own takes
     * no second stop, as before (the band's own rule, kept).
     */
    @Test
    public void the_band_of_a_group_ends_its_name_with_the_full_stop_of_the_language()
    {
        for (final String[] language : FULL_STOPS)
        {
            final StringBuilder band = new StringBuilder(NameRules.isolate("Study circle"));
            AirGroupPanel.appendSentence(band, "3 online", SpokenJoin.of(in(language[0])));
            assertEquals(language[0], NameRules.isolate("Study circle") + language[1] + "3 online", band.toString());

            final StringBuilder asks = new StringBuilder(NameRules.isolate("\u8ab0\u304c\u7b54\u3048\u308b\uff1f"));
            AirGroupPanel.appendSentence(asks, "3 online", SpokenJoin.of(in(language[0])));
            assertEquals(language[0], NameRules.isolate("\u8ab0\u304c\u7b54\u3048\u308b\uff1f") + " 3 online",
                         asks.toString());
        }
    }

    /** The hints under the field of a chat, said as one: a sentence, then the next; an empty one is left out. */
    @Test
    public void the_hints_under_the_field_are_said_with_the_full_stop_of_the_language()
    {
        for (final String[] language : FULL_STOPS)
        {
            final SpokenJoin join = SpokenJoin.of(in(language[0]));
            final StringBuilder hints = new StringBuilder();
            AirChatPanel.appendSentence(hints, "Edit the message", join);
            AirChatPanel.appendSentence(hints, " ", join);
            AirChatPanel.appendSentence(hints, "96 characters left", join);
            assertEquals(language[0], "Edit the message" + language[1] + "96 characters left", hints.toString());
        }
    }

    /** The app's strings are read from the folder of the language (AirNamesIsolatedTest.language). */
    private static Context in(final String folder)
    {
        return AirNamesIsolatedTest.language(folder);
    }
}
