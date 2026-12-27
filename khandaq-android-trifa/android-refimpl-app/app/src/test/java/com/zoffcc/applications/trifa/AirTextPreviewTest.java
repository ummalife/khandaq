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

import androidx.annotation.Nullable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Font settings"): the preview of the text settings on Android is the
 * conversation of iOS's (AirTypePreview), the same words, times and quote (since 19.12.2026 PersonA's Arabic alone, then
 * our two messages in the interface's language), drawn by the entries of a conversation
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

    /** The 37 languages of the apps: Android's folder of values and iOS's folder of strings. */
    private static final String[][] LANGUAGES = {
            {"values", "en"}, {"values-ru", "ru"}, {"values-ar", "ar"}, {"values-tr", "tr"}, {"values-in", "id"},
            {"values-ms", "ms"}, {"values-ur", "ur"}, {"values-fa", "fa"}, {"values-hi", "hi"}, {"values-bn", "bn"},
            {"values-uz", "uz"}, {"values-kk", "kk"}, {"values-ky", "ky"}, {"values-tg", "tg"}, {"values-az", "az"},
            {"values-tk", "tk"}, {"values-uk", "uk"}, {"values-bs", "bs"}, {"values-sq", "sq"}, {"values-fr", "fr"},
            {"values-de", "de"}, {"values-es", "es"}, {"values-pt", "pt"}, {"values-it", "it"}, {"values-nl", "nl"},
            {"values-sw", "sw"}, {"values-am", "am"}, {"values-so", "so"}, {"values-ha", "ha"}, {"values-ps", "ps"},
            {"values-zh-rCN", "zh"}, {"values-ja", "ja"}, {"values-ku", "ku"}, {"values-pa-rPK", "pa-Arab"},
            {"values-sd", "sd"}, {"values-ug", "ug"}, {"values-yo", "yo"}};
    /** The words of the preview in the interface's language: Android's string, iOS's key. */
    private static final String[][] WORDS = {{"air_settings_text_preview_reply", "settings_text_preview_reply"},
                                             {"air_settings_text_preview_ask", "settings_text_preview_ask"}};

    @Nullable
    private static String android(final String folder, final String name) throws Exception
    {
        final Matcher found = Pattern.compile("<string name=\"" + name + "\">([^<]*)</string>")
                                     .matcher(read("src/main/res/" + folder + "/strings_air.xml"));
        return found.find() ? found.group(1) : null;
    }

    @Nullable
    private static String ios(final String lproj, final String key) throws Exception
    {
        final Matcher found = Pattern.compile("\n\"" + key + "\" = \"([^\"]*)\";")
                                     .matcher(read("../../../khandaq-ios/Antidote/" + lproj + ".lproj/Localizable.strings"));
        return found.find() ? found.group(1) : null;
    }

    /**
     * KHANDAQ (19.12.2026): the conversation of iOS's AirTypePreview, the same sides, times and quote: PersonA's Arabic,
     * the same words on both, then our two messages under the same strings. The times as the log writes them on both
     * (iOS AirTypePreview.time, the RTL audit 19.12.2026).
     */
    @Test
    public void the_conversation_is_the_one_of_ios() throws Exception
    {
        final String ios = read("../../../khandaq-ios/Antidote/AirTypeSettings.swift");
        final Matcher arabic = Pattern.compile("static let arabic = \"([^\"]*)\"").matcher(ios);
        assertTrue(arabic.find());
        assertEquals(AirTextPreview.ARABIC, arabic.group(1));
        final Matcher line = Pattern.compile(
                "\\(\\.(other|own), (AirTypePreview\\.arabic|String\\(localized: \"([a-z_]+)\"\\)), "
                + "AirTypePreview\\.time\\((\\d+), (\\d+)\\)")
                                    .matcher(ios);
        int i = 0;
        while (line.find())
        {
            assertTrue("more lines on iOS", i < AirTextPreview.LINES.length);
            final AirTextPreview.Line ours = AirTextPreview.LINES[i];
            assertEquals(line.group(1).equals("own"), ours.ours);
            if (line.group(3) == null)
            {
                assertEquals("the Arabic sample", 0, ours.words);
            }
            else
            {
                assertTrue(ours.words != 0);
                final String key = line.group(3);
                assertEquals(key, WORDS[i - 1][1]);
            }
            assertEquals(Integer.parseInt(line.group(4)), ours.hour);
            assertEquals(Integer.parseInt(line.group(5)), ours.minute);
            i++;
        }
        assertEquals(AirTextPreview.LINES.length, i);
        assertEquals(org.khandaq.messenger.R.string.air_settings_text_preview_reply, AirTextPreview.LINES[1].words);
        assertEquals(org.khandaq.messenger.R.string.air_settings_text_preview_ask, AirTextPreview.LINES[2].words);
        assertTrue(ios.contains("quoted.senderName = \"" + AirTextPreview.QUOTED + "\""));
    }

    /**
     * KHANDAQ (19.12.2026, main): PersonA's line is Arabic alone, with its marks and nothing of another script after it,
     * everyday words (no greeting of a faith): "I will send the packing list tonight" of the site's chat scene.
     */
    @Test
    public void the_arabic_sample_is_arabic_alone_with_its_marks()
    {
        assertTrue("with its marks", AirTextPreview.ARABIC.contains("\u064E"));
        assertTrue("Arabic letters, marks and spaces only",
                   AirTextPreview.ARABIC.matches("[\\u0621-\\u064A\\u064B-\\u0652 ]+"));
        final String bare = AirTextPreview.ARABIC.replaceAll("[\\u064B-\\u0652]", "");
        assertEquals("the site's Arabic of the scene's first line", "سأرسل قائمة الأغراض مساء", bare);
    }

    /** Our two messages in every language of the apps, the same words on Android and iOS, in the language's script. */
    @Test
    public void our_words_are_in_the_interfaces_language_on_both_clients() throws Exception
    {
        for (final String[] language : LANGUAGES)
        {
            for (final String[] words : WORDS)
            {
                final String android = android(language[0], words[0]);
                assertNotNull(language[0] + " " + words[0], android);
                assertEquals(language[1] + " " + words[1], android, ios(language[1], words[1]));
            }
        }
        assertEquals("Fine, thanks!", android("values", WORDS[0][0]));
        assertEquals("And remind me how much water to take", android("values", WORDS[1][0]));
        assertEquals("Хорошо, спасибо!", android("values-ru", WORDS[0][0]));
        assertEquals("И напомни, сколько брать воды", android("values-ru", WORDS[1][0]));
        for (final String[] words : WORDS)
        {
            assertFalse("no Latin in Russian", android("values-ru", words[0]).matches(".*[A-Za-z].*"));
            assertFalse("no Latin in Arabic", android("values-ar", words[0]).matches(".*[A-Za-z].*"));
            assertFalse("no Cyrillic in English", android("values", words[0]).matches(".*[\\u0400-\\u04FF].*"));
        }
    }

    @Test
    public void its_messages_are_never_stored_and_ours_shows_its_mark()
    {
        for (int i = 0; i < AirTextPreview.LINES.length; i++)
        {
            final AirTextPreview.Line line = AirTextPreview.LINES[i];
            final Message m = AirTextPreview.message(i, line, "words " + i);
            assertEquals("words " + i, m.text);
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
        assertNull(AirTextPreview.parsed(AirTextPreview.LINES[0], AirTextPreview.ARABIC).reply);
        final MessageReplyHelper.ParsedMessage answer = AirTextPreview.parsed(AirTextPreview.LINES[1], "Fine, thanks!");
        assertEquals("Fine, thanks!", answer.bodyText);
        final MessageReplyHelper.ReplyMeta quote = answer.reply;
        assertNotNull("ours answers the first with its quote", quote);
        assertEquals(AirTextPreview.QUOTED, MessageReplyHelper.shownName(quote));
        assertEquals("Ample's Arabic", AirTextPreview.ARABIC, quote.previewText);
        assertNull(AirTextPreview.parsed(AirTextPreview.LINES[2], "x").reply);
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
