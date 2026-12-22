package com.zoffcc.applications.trifa;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (accessibility B, 22.12.2026, docs/SPOKEN.md): an Arabic, a Persian or an Urdu interface hears its own comma
 * between the parts TalkBack says of one thing, as its lines show it, not the Latin one.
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

    /** The app's strings are read from the folder of the language (AirNamesIsolatedTest.language). */
    private static Context in(final String folder)
    {
        return AirNamesIsolatedTest.language(folder);
    }
}
