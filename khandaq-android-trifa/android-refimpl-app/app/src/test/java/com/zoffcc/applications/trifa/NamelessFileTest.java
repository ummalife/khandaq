package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (12.12.2026, docs/NAMES.md section 8, MED-27): a file without a name, an empty one or only an extension,
 * shows the word File in place of its name, then its size, and TalkBack says the same. Android showed File for an
 * empty name already, but ".pdf" for a name that is only an extension, its type alone.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class NamelessFileTest
{
    private static final String VOICE = "Voice message";
    // The app's words, read from its sources: the resources of the app are not in the tests.
    private final Context context = new GroupRelayedHistoryTest.AppStrings(ApplicationProvider.getApplicationContext());

    private String file()
    {
        return context.getString(R.string.chat_ft_generic_file);
    }

    /** A person's file as its row keeps it: the offer's text (the name, then its size) and the path. */
    private static Message direct(final String text, final String path)
    {
        final Message m = new Message();
        m.text = text;
        m.filename_fullpath = path;
        return m;
    }

    private static GroupMessage group(final String name, final String path)
    {
        final GroupMessage m = new GroupMessage();
        m.file_name = name;
        m.filename_fullpath = path;
        m.text = name;
        return m;
    }

    @Test
    public void a_file_of_theirs_without_a_name_says_file()
    {
        // The offer of an empty name: the text is its size alone, the path the folder.
        assertEquals(file(), ChatMediaHelper.messageMediaDisplayLabel(context,
                                                                       direct("\n41000 bytes", "/vfs/files/K/")));
        assertEquals(file(), ChatMediaHelper.messageMediaDisplayLabel(context, direct(".pdf\n41000 bytes",
                                                                                       "/vfs/files/K/.pdf")));
        assertEquals(file(), ChatMediaHelper.messageMediaDisplayLabel(context, direct("...\n41000 bytes",
                                                                                       "/vfs/files/K/...")));
    }

    @Test
    public void a_file_of_ours_without_a_name_says_file()
    {
        final String text = HelperFiletransfer.buildOutgoingFileMessageText(context, "/sdcard/Download/.pdf", 41000);
        assertEquals(file(), ChatMediaHelper.messageMediaDisplayLabel(context, direct(text, "/sdcard/Download/.pdf")));
    }

    @Test
    public void a_file_of_a_group_without_a_name_says_file()
    {
        assertEquals(file(), ChatMediaHelper.groupMessageMediaDisplayLabel(context, group(".pdf", "/g/files/.pdf")));
        assertEquals(file(), ChatMediaHelper.groupMessageMediaDisplayLabel(context,
                                                                            group(" . .docx", "/g/files/ . .docx")));
        assertEquals(file(), ChatMediaHelper.groupMessageMediaDisplayLabel(context, group("", "")));
    }

    @Test
    public void a_name_stays_its_name()
    {
        final Message named = direct("report.pdf\n41000 bytes", "/vfs/files/K/report.pdf");
        assertEquals("report.pdf", ChatMediaHelper.messageMediaDisplayLabel(context, named));
        assertEquals(".tar.gz", ChatMediaHelper.groupMessageMediaDisplayLabel(context, group(".tar.gz", "/g/.tar.gz")));
        assertEquals("a.", ChatMediaHelper.groupMessageMediaDisplayLabel(context, group("a.", "/g/a.")));
    }

    @Test
    public void talkback_says_what_the_row_shows()
    {
        // An audio file under the player is called by its name; with none, as its row names it.
        assertEquals("Audio", AirFileEntry.spokenWhat(VOICE, false, true, ".mp3", "Audio"));
        assertEquals("Audio", AirFileEntry.spokenWhat(VOICE, false, true, "", "Audio"));
        // Its name as it is shown, display-safe (docs/NAMES.md section 8).
        assertEquals("song.mp3", AirFileEntry.spokenWhat(VOICE, false, true, "song‎.mp3", "Audio"));
        assertEquals("nasheed.m4a", AirFileEntry.spokenWhat(VOICE, false, true, "nasheed.m4a", "Audio"));
    }
}
