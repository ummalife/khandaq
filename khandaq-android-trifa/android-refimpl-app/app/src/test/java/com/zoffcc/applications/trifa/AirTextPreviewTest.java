package com.zoffcc.applications.trifa;

import android.app.Application;

import com.zoffcc.applications.sorm.Message;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Calendar;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Font settings"): the preview of the text settings on Android is the
 * conversation of iOS's (AirTypePreview), the same words, times and quote, drawn by the entries of a conversation
 * (air_entry_text, AirTranscript) over the message size, and drawn again after every choice. Unit tests have no app
 * resources, so the drawing is read in the source; its messages are built here.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AirTextPreviewTest
{
    private static String read(final String path) throws Exception
    {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void the_conversation_is_the_one_of_ios() throws Exception
    {
        final String ios = read("../../../khandaq-ios/Antidote/AirTypeSettings.swift");
        final Matcher line = Pattern.compile("\\(\\.(other|own), \"([^\"]*)\", \"(\\d+):(\\d+)\"").matcher(ios);
        int i = 0;
        while (line.find())
        {
            assertTrue("more lines on iOS", i < AirTextPreview.LINES.length);
            final AirTextPreview.Line ours = AirTextPreview.LINES[i];
            assertEquals(line.group(1).equals("own"), ours.ours);
            assertEquals(line.group(2), ours.words);
            assertEquals(Integer.parseInt(line.group(3)), ours.hour);
            assertEquals(Integer.parseInt(line.group(4)), ours.minute);
            i++;
        }
        assertEquals(AirTextPreview.LINES.length, i);
        assertTrue("Arabic with its marks", AirTextPreview.LINES[0].words.contains("َ"));
        assertTrue("the Arabic comma, never a period after the Latin", AirTextPreview.LINES[0].words.contains("،"));
        assertTrue(ios.contains("quoted.senderName = \"" + AirTextPreview.QUOTED + "\""));
    }

    @Test
    public void its_messages_are_never_stored_and_ours_shows_its_mark()
    {
        for (int i = 0; i < AirTextPreview.LINES.length; i++)
        {
            final AirTextPreview.Line line = AirTextPreview.LINES[i];
            final Message m = AirTextPreview.message(i, line);
            assertTrue("an id no message has", m.id < 0);
            assertEquals(line.ours ? 1 : 0, m.direction);
            assertEquals(TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value, m.TRIFA_MESSAGE_TYPE);
            assertFalse("not a call", HelperMessageEdit.isLocalCallLogRow(m));
            assertFalse("not Saved Messages", FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey));
            final Calendar at = Calendar.getInstance();
            at.setTimeInMillis(m.sent_timestamp);
            assertEquals(line.hour, at.get(Calendar.HOUR_OF_DAY));
            assertEquals(line.minute, at.get(Calendar.MINUTE));
            assertEquals(line.ours ? AirConversationModel.EntryStatus.DELIVERED : AirConversationModel.EntryStatus.NONE,
                         AirTranscript.statusOf(m));
        }
        assertNull(AirTextPreview.parsed(AirTextPreview.LINES[0]).reply);
        final MessageReplyHelper.ReplyMeta quote = AirTextPreview.parsed(AirTextPreview.LINES[1]).reply;
        assertNotNull("ours answers the first with its quote", quote);
        assertEquals(AirTextPreview.QUOTED, MessageReplyHelper.shownName(quote));
        assertEquals(AirTextPreview.LINES[0].words, quote.previewText);
    }

    @Test
    public void it_stands_over_the_message_size_and_is_drawn_as_a_conversation_draws_its_entries() throws Exception
    {
        final String tab = read("src/main/java/com/zoffcc/applications/trifa/SettingsTabFragment.java");
        // KHANDAQ (redesign v2, C11): between the presets, under the heading with no card, and the size's card.
        assertTrue(tab.contains("getString(R.string.air_settings_message_size), null,\n"
                                + "                                        text.messagePresets(), text.preview(), "
                                + "text.messagePlate());"));
        final String preview = read("src/main/java/com/zoffcc/applications/trifa/AirTextPreview.java");
        assertTrue(preview.contains("inflater.inflate(R.layout.air_entry_text, this, false);"));
        assertTrue(preview.contains("AirTranscript.beforeText(text, m, parsed);"));
        assertTrue(preview.contains("AirTranscript.bindText(entry, m, parsed, false);"));
        // Drawn again when a choice comes in, checked before a frame: no work at rest.
        assertTrue(preview.contains("if (shown == ProfileAppearance.generation())"));
        for (final String folder : new String[]{"values", "values-ru", "values-ar", "values-zh-rCN"})
        {
            assertTrue(folder, read("src/main/res/" + folder + "/strings_air.xml")
                    .contains("<string name=\"air_settings_text_preview\">"));
        }
    }
}
