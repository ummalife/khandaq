package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (QA live 0.2.61): TalkBack read a reply as a message of its own. An entry speaks as one sentence, the
 * description of its container, and the quote over it was not in that sentence. The sentence now says what the
 * entry answers, as ChatBubbleUiHelper.bind_reply_quote shows it, between the time and the entry's own words.
 * UX-1: the names in it stand between FSI and PDI (docs/NAMES.md §6.2).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirSpokenReplyTest
{
    /**
     * The app's own strings are not in Robolectric's resources here (the unit tests do not include the Android
     * resources), so those the sentence takes are given as values/strings.xml has them.
     */
    private static Context context()
    {
        final Context base = ApplicationProvider.getApplicationContext();
        final Resources real = base.getResources();
        final Resources strings = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                if (id == R.string.chat_reply_unknown_sender)
                {
                    return "Unknown";
                }
                if (id == R.string.air_group_author_unconfirmed)
                {
                    return "Author not confirmed";
                }
                if (id == R.string.chat_reply_header_self)
                {
                    return "In reply to yourself";
                }
                if (id == R.string.chat_reply_header_message)
                {
                    return "Reply to a message";
                }
                if (id == R.string.chat_reply_deleted)
                {
                    return "Deleted message";
                }
                if (id == R.string.chat_location_title)
                {
                    return "Location";
                }
                if (id == R.string.voice_message_label)
                {
                    return "Voice message";
                }
                if (id == R.string.air_spoken_parts_format)
                {
                    return "%1$s, %2$s";
                }
                if (id == R.string.air_spoken_label_format)
                {
                    return "%1$s: %2$s";
                }
                if (id == R.string.air_spoken_sentences_format)
                {
                    return "%1$s. %2$s";
                }
                return super.getString(id);
            }

            @Override
            public String getString(final int id, final Object... args)
            {
                if (id == R.string.chat_reply_header)
                {
                    return String.format("In reply to %1$s", args);
                }
                return super.getString(id, args);
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return strings;
            }
        };
    }

    private static MessageReplyHelper.ReplyMeta reply(final String name, final String preview)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.senderName = name;
        meta.previewText = preview;
        return meta;
    }

    @Test
    public void theQuoteIsSpokenAsItIsShown()
    {
        assertEquals("In reply to \u2068QA A\u2069, hello from Windows",
                     AirTranscript.spokenQuote(context(), reply("QA A", "hello\nfrom Windows ")));
    }

    /** KHANDAQ (inbox #115): a quote that says no name is heard with what it says instead (ReplyHeads). */
    @Test
    public void aQuoteThatNamesNobodyIsSpokenAsItIsShown()
    {
        assertEquals("Reply to a message, Unknown, hello", AirTranscript.spokenQuote(context(), reply("", "hello")));
        assertEquals("Reply to a message, Unknown, hello", AirTranscript.spokenQuote(context(), reply(null, "hello")));
        assertEquals("Reply to a message, Unknown, hello",
                     AirTranscript.spokenQuote(context(), reply("Unknown", "hello")));

        final MessageReplyHelper.ReplyMeta unconfirmed = reply("", "hello");
        unconfirmed.shownName = "";
        unconfirmed.authorUnconfirmed = true;
        assertEquals("Reply to a message, Author not confirmed, hello",
                     AirTranscript.spokenQuote(context(), unconfirmed));

        // Ours, whatever name came with it; the bar above the field says the same.
        final MessageReplyHelper.ReplyMeta ours = reply("QA A", "hello");
        ours.shownName = "";
        ours.authorIsSelf = true;
        assertEquals("In reply to yourself, hello", AirTranscript.spokenQuote(context(), ours));

        // As this device knows them, not by the name that came.
        final MessageReplyHelper.ReplyMeta known = reply("QA A", "hello");
        known.shownName = "Amina";
        assertEquals("In reply to \u2068Amina\u2069, hello", AirTranscript.spokenQuote(context(), known));
    }

    @Test
    public void aLongQuoteIsCutWhereTheScreenCutsIt()
    {
        final StringBuilder words = new StringBuilder();
        while (words.length() < 200)
        {
            words.append("word ");
        }
        final String spoken = AirTranscript.spokenQuote(context(), reply("QA A", words.toString()));
        assertEquals("In reply to \u2068QA A\u2069, "
                     + MessageReplyHelper.previewForDisplay(context(), words.toString(), 160), spoken);
        assertEquals('…', spoken.charAt(spoken.length() - 1));
    }

    /** KHANDAQ (inbox #10, 27.11): a quote of a message deleted here is heard as it is shown, without its words. */
    @Test
    public void theQuoteOfADeletedMessageSaysItWasDeleted()
    {
        final MessageReplyHelper.ReplyMeta deleted = reply("QA A", "Lunch at one?");
        deleted.targetDeleted = true;
        assertEquals("In reply to \u2068QA A\u2069, Deleted message", AirTranscript.spokenQuote(context(), deleted));
    }

    /**
     * KHANDAQ (owner, 28.11): a reply to a place quotes it by name and coordinates, not by the wire text
     * "khandaq-location:...", on the screen and to TalkBack; a list and a notification call it by name.
     */
    @Test
    public void aQuotedPlaceIsNamedWithItsCoordinates()
    {
        final String place = HelperLocationMessage.encode(41.0082, 28.9784);
        assertEquals("Location \u00B7 41.00820, 28.97840", MessageReplyHelper.quoteForDisplay(context(), place, 160));
        assertEquals("In reply to \u2068QA A\u2069, Location \u00B7 41.00820, 28.97840",
                     AirTranscript.spokenQuote(context(), reply("QA A", place)));
        assertEquals("Location", HelperLocationMessage.previewText(context(), place));
        assertEquals("Lunch at one?", HelperLocationMessage.previewText(context(), "Lunch at one?"));
    }

    /**
     * KHANDAQ (inbox #84): iOS and the desktop up to 0.2.93 quote a voice note by the name of its file; the quote
     * reads "Voice message" on the screen and to TalkBack, as a reply from Android quotes one. Words that only end
     * like such a name, and other files, stay as they are.
     */
    @Test
    public void aVoiceNoteQuotedByItsFileReadsVoiceMessage()
    {
        assertEquals("Voice message", MessageReplyHelper.quoteForDisplay(context(), "voice_E4954286.file.m4a", 160));
        assertEquals("Voice message", MessageReplyHelper.quoteForDisplay(context(), " 1763571600.FILE.M4A ", 160));
        assertEquals("In reply to \u2068QA A\u2069, Voice message",
                     AirTranscript.spokenQuote(context(), reply("QA A", "voice_E4954286.file.m4a")));
        assertEquals(".file.m4a", MessageReplyHelper.quoteForDisplay(context(), ".file.m4a", 160));
        assertEquals("listen to voice_1.file.m4a",
                     MessageReplyHelper.quoteForDisplay(context(), "listen to voice_1.file.m4a", 160));
        assertEquals("song.m4a", MessageReplyHelper.quoteForDisplay(context(), "song.m4a", 160));
        assertEquals("IMG_0412.jpg", MessageReplyHelper.quoteForDisplay(context(), "IMG_0412.jpg", 160));
    }

    @Test
    public void anEntryThatShowsNoQuoteSaysNoneEither()
    {
        assertEquals("", AirTranscript.spokenQuote(context(), null));
        assertEquals("", AirTranscript.spokenQuote(context(), reply("QA A", "   ")));
        assertEquals("", AirTranscript.spokenQuote(context(), reply("QA A", null)));
    }

    @Test
    public void aReplySaysWhatItAnswersBetweenItsTimeAndItsWords()
    {
        final String quote = AirTranscript.spokenQuote(context(), reply("Yusuf", "Are we still on for tonight?"));
        assertEquals("\u2068Amina\u2069, 9:41, In reply to \u2068Yusuf\u2069, Are we still on for tonight?, "
                     + "See you at the gate",
                     AirTranscript.spoken(context(), "Amina", "9:41", quote, "See you at the gate", false,
                                          AirConversationModel.EntryStatus.NONE));
    }

    @Test
    public void anEntryWithoutAQuoteReadsAsBefore()
    {
        assertEquals("\u2068Amina\u2069, 9:41, See you at the gate",
                     AirTranscript.spoken(context(), "Amina", "9:41", "", "See you at the gate", false,
                                          AirConversationModel.EntryStatus.NONE));
    }
}
