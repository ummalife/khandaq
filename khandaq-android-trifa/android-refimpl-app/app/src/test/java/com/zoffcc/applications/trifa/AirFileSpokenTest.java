package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.DELIVERED;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.FAILED;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.NONE;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.SENT;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (12.12.2026, found by the autoplay agent on 11.12): TalkBack called every audio file under the voice player
 * "Voice message", a song as a voice note, because the player takes any audio/*. Only a voice note by the rule of its
 * name is one (HelperFiletransfer.isVoiceMessage, the label the row shows; iOS's VoiceMessageHelper and the desktop's
 * Air::isVoiceNote go by the name too); an audio file is called by its name, as a file is.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirFileSpokenTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String VOICE = "Voice message";

    @Rule
    public final Screens screens = new Screens();

    @Test
    public void a_voice_note_under_the_player_is_a_voice_message()
    {
        assertEquals(VOICE, AirFileEntry.spokenWhat(VOICE, true, true, "voice_7d41c2a9.file.m4a", VOICE));
        // A group's voice note from Android: the group's id and a number.
        assertEquals(VOICE, AirFileEntry.spokenWhat(VOICE, true, true, "d101_3.file.m4a", VOICE));
    }

    @Test
    public void an_audio_file_under_the_player_is_called_by_its_name()
    {
        assertEquals("Lecture 3, part 2.mp3",
                     AirFileEntry.spokenWhat(VOICE, false, true, "Lecture 3, part 2.mp3", "Audio"));
        assertEquals("nasheed.m4a", AirFileEntry.spokenWhat(VOICE, false, true, "nasheed.m4a", "Audio"));
        // No name to say: as its row names it.
        assertEquals("Audio", AirFileEntry.spokenWhat(VOICE, false, true, null, "Audio"));
        assertEquals("Audio", AirFileEntry.spokenWhat(VOICE, false, true, "  ", "Audio"));
    }

    @Test
    public void without_the_player_a_file_is_what_its_row_names_it()
    {
        // A voice note still coming: its label says Voice message already.
        assertEquals(VOICE, AirFileEntry.spokenWhat("x", true, false, "voice_1.file.m4a", VOICE));
        assertEquals("report.pdf", AirFileEntry.spokenWhat(VOICE, false, false, "report.pdf", "report.pdf"));
    }

    @Test
    public void the_rule_of_the_name_tells_a_voice_note_from_an_audio_file()
    {
        assertTrue(HelperFiletransfer.isVoiceMessagePath("voice_7d41c2a9.file.m4a"));
        assertTrue(HelperFiletransfer.isVoiceMessagePath("/data/x/VOICE_1.FILE.M4A"));
        assertFalse(HelperFiletransfer.isVoiceMessagePath("nasheed.m4a"));
        assertFalse(HelperFiletransfer.isVoiceMessagePath("Lecture 3, part 2.mp3"));
        assertFalse(HelperFiletransfer.isVoiceMessagePath(null));
    }

    @Test
    public void the_sentence_of_a_file_takes_the_rule_of_the_name_in_a_chat_and_in_a_group()
    {
        final String entry = read(JAVA + "AirFileEntry.java");
        assertTrue(bare(body(entry, "private static void describe(final Context context, final Views v, final Entry e)"))
                           .contains("append(sentence,spokenWhat(context,v,e),join);"));
        // KHANDAQ (accessibility A-06): the same words when one of ours is not sent (FileNotSentTest).
        assertTrue(bare(body(entry, "private static CharSequence spokenWhat(final Context context, final Views v,"))
                           .contains("returnspokenWhat(context.getString(R.string.air_voice_spoken),e.voiceNote,"
                                     + "e.voice&&visible(v.player),e.fileName,e.name);"));
        assertTrue(bare(entry).contains("e.voiceNote=HelperFiletransfer.isVoiceMessage(m);"));
        assertTrue(bare(entry).contains("e.voiceNote=HelperFiletransfer.isGroupVoiceMessage(m);"));
    }

    // ---- the state of one of ours not sent, said once ----

    /**
     * KHANDAQ (accessibility A-06, 22.12.2026): one of ours not sent was said "Not sent, not sent", its
     * note (sayFailed) and the word of its mark one after the other. The word goes when the note says it already. A
     * circle's sentence is made here as its entry ends (CircleEntry.draw), with the app's words read from its sources.
     */
    @Test
    public void ours_not_sent_says_it_once_in_the_sentence_of_a_circle()
    {
        final Activity activity = screens.build(Activity.class).setup().get();
        final FrameLayout container = new FrameLayout(activity);
        activity.setContentView(container, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                      ViewGroup.LayoutParams.MATCH_PARENT));
        final CircleTileView tile = new CircleTileView(activity);
        container.addView(tile, new FrameLayout.LayoutParams(200, 200));
        final CircleTileView.Binding b = new CircleTileView.Binding();
        b.rowId = 7L;
        // Not here: nothing to play, the sentence is the same.
        b.here = false;
        b.durationMs = 3_000;
        tile.bind(b);
        final VideoMessages.Shown circle = new VideoMessages.Shown(VideoMessages.Kind.CIRCLE, 3_000);
        final Context words = new GroupRelayedHistoryTest.AppStrings(activity);
        final String note = words.getString(R.string.air_file_failed_outgoing);
        final String word = AirTranscript.statusWord(words, FAILED);

        CircleEntry.describe(words, container, container, tile, circle, b, FAILED, note, true, null);
        final String said = String.valueOf(container.getContentDescription());
        assertEquals(said, 1, times(said, word));
        assertTrue(said, said.endsWith(note));

        // With no note its mark says it, once; a state the note does not say keeps the word of its mark.
        CircleEntry.describe(words, container, container, tile, circle, b, FAILED, null, true, null);
        final String marked = String.valueOf(container.getContentDescription());
        assertEquals(marked, 1, times(marked, word));
        assertTrue(marked, marked.endsWith(word));
        CircleEntry.describe(words, container, container, tile, circle, b, SENT, null, true, null);
        assertTrue(String.valueOf(container.getContentDescription()),
                   String.valueOf(container.getContentDescription()).endsWith(AirTranscript.statusWord(words, SENT)));
    }

    /**
     * The note of ours not sent and the word of its mark are the same words in English and Russian, and the same in
     * another form in Arabic, Pashto, Portuguese and Swahili: in every language of the app the state is said once
     * when the note says it, and the word stays when there is no note or the note says something else.
     */
    @Test
    public void every_language_of_the_app_says_ours_not_sent_once()
    {
        final Context base = ApplicationProvider.getApplicationContext();
        final List<String> checked = new ArrayList<>();
        for (final File folder : languageFolders())
        {
            final Context words = folderWords(base, folder);
            final String note = words.getString(R.string.air_file_failed_outgoing);
            final String word = AirTranscript.statusWord(words, FAILED);
            final String where = folder.getName() + ": " + note + " / " + word;
            assertFalse(where, word.trim().isEmpty());
            assertEquals(where, "", AirFileEntry.spokenState(words, FAILED, note));
            assertEquals(where, word, AirFileEntry.spokenState(words, FAILED, null));
            assertEquals(where, word, AirFileEntry.spokenState(words, FAILED, "report.pdf"));
            checked.add(folder.getName());
        }
        for (final String folder : new String[]{"values", "values-ru", "values-ar", "values-pt", "values-sw",
                                                "values-ps"})
        {
            assertTrue(folder + " in " + checked, checked.contains(folder));
        }
    }

    /** Another state, or a note that says something else, keeps the word of the mark; no mark, no word. */
    @Test
    public void another_state_or_another_note_keeps_the_word_of_the_mark()
    {
        final Context words = new GroupRelayedHistoryTest.AppStrings(ApplicationProvider.getApplicationContext());
        final String failed = words.getString(R.string.air_file_failed_outgoing);
        final String sent = AirTranscript.statusWord(words, SENT);
        assertEquals(sent, AirFileEntry.spokenState(words, SENT, failed));
        assertEquals(sent, AirFileEntry.spokenState(words, SENT, "report.pdf"));
        assertEquals(sent, AirFileEntry.spokenState(words, SENT, "  "));
        assertEquals("the note says it already", "",
                     AirFileEntry.spokenState(words, SENT, " " + sent.toUpperCase(Locale.ROOT) + " "));
        assertEquals(AirTranscript.statusWord(words, DELIVERED), AirFileEntry.spokenState(words, DELIVERED, failed));
        assertEquals("", AirFileEntry.spokenState(words, NONE, failed));
        assertEquals("", AirFileEntry.spokenState(words, NONE, null));
    }

    /** The sentence of a file's entry cannot be drawn here (the app's resources are not loaded): it is read. */
    @Test
    public void the_sentences_of_a_file_and_of_a_circle_say_the_state_through_spoken_state()
    {
        final String describe = "private static void describe(final Context context, final Views v, final Entry e)";
        final String entry = bare(body(read(JAVA + "AirFileEntry.java"), describe));
        assertTrue(entry.contains("append(sentence,e.note,join);append(sentence,spokenState(context,e.status,e.note),"
                                  + "join);"));
        assertFalse(entry.contains("AirTranscript.statusWord("));
        final String circle = bare(body(read(JAVA + "CircleEntry.java"),
                                        "static void describe(final Context context, final View root,"));
        assertTrue(circle.contains("append(sentence,note,join);append(sentence,AirFileEntry.spokenState(context,status,"
                                   + "note),join);"));
        assertFalse(circle.contains("AirTranscript.statusWord("));
    }

    // ---- helpers ----

    /** How many times {@code words} stand in {@code text}, letter case aside. */
    private static int times(final String text, final String words)
    {
        final String in = text.toLowerCase(Locale.ROOT);
        final String what = words.trim().toLowerCase(Locale.ROOT);
        int count = 0;
        for (int at = in.indexOf(what); at >= 0; at = in.indexOf(what, at + what.length()))
        {
            count++;
        }
        return count;
    }

    /** The app's values folder and those of its languages (values-ru, values-pt-rBR), none of a screen or a version. */
    private static List<File> languageFolders()
    {
        for (final String root : new String[]{"src/main/res", "app/src/main/res"})
        {
            final File[] folders = new File(root).listFiles(
                    (dir, name) -> name.equals("values") || name.matches("values-[a-z]{2,3}(-r[A-Z]{2})?"));
            if (folders != null && folders.length > 1)
            {
                Arrays.sort(folders);
                return Arrays.asList(folders);
            }
        }
        throw new AssertionError("no values folders from " + new File("").getAbsolutePath());
    }

    /**
     * {@code base} with the words of the mark and of the note of one values folder, those it lacks from the default
     * folder, as Android resolves them.
     */
    private static Context folderWords(final Context base, final File folder)
    {
        final File fallback = new File(folder.getParentFile(), "values");
        // The tests load none of the app's resources: the names of the ids are written here.
        final Map<Integer, String> names = new HashMap<>();
        names.put(R.string.air_file_failed_outgoing, "air_file_failed_outgoing");
        names.put(R.string.air_delivery_failed, "air_delivery_failed");
        names.put(R.string.air_delivery_sent, "air_delivery_sent");
        final Map<Integer, String> words = new HashMap<>();
        for (final Map.Entry<Integer, String> name : names.entrySet())
        {
            final String value = stringIn(folder, name.getValue());
            words.put(name.getKey(), value != null ? value : stringIn(fallback, name.getValue()));
        }
        final Resources system = base.getResources();
        final Resources resources = new Resources(system.getAssets(), system.getDisplayMetrics(),
                                                  system.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                final String text = words.get(id);
                return text != null ? text : super.getString(id);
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

    /** The string {@code name} of the xml files of {@code folder}, unescaped; null when none of them has it. */
    private static String stringIn(final File folder, final String name)
    {
        final Pattern string = Pattern.compile("<string\\s+name=\"" + Pattern.quote(name) + "\"[^>]*>(.*?)</string>",
                                               Pattern.DOTALL);
        final File[] files = folder.listFiles((dir, file) -> file.endsWith(".xml"));
        if (files == null)
        {
            return null;
        }
        Arrays.sort(files);
        for (final File xml : files)
        {
            try
            {
                final Matcher m = string.matcher(new String(Files.readAllBytes(xml.toPath()), StandardCharsets.UTF_8));
                if (m.find())
                {
                    String value = m.group(1).trim();
                    if (value.length() > 1 && value.startsWith("\"") && value.endsWith("\""))
                    {
                        value = value.substring(1, value.length() - 1);
                    }
                    return value.replace("\\'", "'").replace("\\\"", "\"").replace("&lt;", "<").replace("&gt;", ">")
                                .replace("&amp;", "&");
                }
            }
            catch (IOException e)
            {
                throw new AssertionError(xml.getPath(), e);
            }
        }
        return null;
    }
}
