package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * What a refused request says, by the error toxcore gives: each in its own words. TOX_ERR_FRIEND_ADD_BAD_CHECKSUM is
 * toxcore's answer to a failed check and to a key it refuses alike (Messenger.c, m_addfriend: public_key_valid), so
 * its words are true of both; it said "Invalid contact ID checksum" to an ID whose check New contact had found good.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FriendAddErrorWordsTest
{
    private Context before;

    /** The words come as the name of their resource: the unit tests run without the app's resources. */
    @Before
    public void setUp()
    {
        before = MainActivity.context_s;
        final Context app = RuntimeEnvironment.getApplication();
        final Resources named = new Resources(app.getAssets(), app.getResources().getDisplayMetrics(),
                                              app.getResources().getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                return "#" + id;
            }
        };
        MainActivity.context_s = new ContextWrapper(app)
        {
            @Override
            public Resources getResources()
            {
                return named;
            }
        };
    }

    @After
    public void tearDown()
    {
        MainActivity.context_s = before;
    }

    @Test
    public void each_refusal_of_toxcore_says_its_own_words()
    {
        assertEquals("#" + R.string.id_not_valid, words(ToxVars.TOX_ERR_FRIEND_ADD.TOX_ERR_FRIEND_ADD_BAD_CHECKSUM));
        assertEquals("#" + R.string.air_nc_message_too_long,
                     words(ToxVars.TOX_ERR_FRIEND_ADD.TOX_ERR_FRIEND_ADD_TOO_LONG));
        assertEquals("#" + R.string.add_friend_failed_own_key,
                     words(ToxVars.TOX_ERR_FRIEND_ADD.TOX_ERR_FRIEND_ADD_OWN_KEY));
        assertEquals("#" + R.string.add_friend_already_in_contacts,
                     words(ToxVars.TOX_ERR_FRIEND_ADD.TOX_ERR_FRIEND_ADD_ALREADY_SENT));
        assertEquals("#" + R.string.add_friend_failed_use_full_id,
                     words(ToxVars.TOX_ERR_FRIEND_ADD.TOX_ERR_FRIEND_ADD_SET_NEW_NOSPAM));
        assertEquals("#" + R.string.add_friend_failed_not_ready,
                     words(ToxVars.TOX_ERR_FRIEND_ADD.TOX_ERR_FRIEND_ADD_NULL));
    }

    /** The words of a refused key are the ones the desktop already says, so the TM holds them in every language. */
    @Test
    public void the_words_of_an_invalid_id_are_those_of_the_tm() throws IOException
    {
        final String air = new String(Files.readAllBytes(new File("src/main/res/values/strings_air.xml").toPath()),
                                      StandardCharsets.UTF_8);
        assertTrue(air.contains(
                "<string name=\"id_not_valid\">The ID is not valid: it has a typo or was not copied whole.</string>"));
        final String strings = new String(Files.readAllBytes(new File("src/main/res/values/strings.xml").toPath()),
                                          StandardCharsets.UTF_8);
        assertTrue("the checksum words go", !strings.contains("add_friend_failed_bad_checksum"));
        // New contact says them before Send, in the danger colour, and Send says to fix the ID.
        final String screen = new String(Files.readAllBytes(
                new File("src/main/java/com/zoffcc/applications/trifa/AirNewContactActivity.java").toPath()),
                                         StandardCharsets.UTF_8).replaceAll("//[^\n]*", "").replaceAll("\\s+", "");
        assertTrue(screen.contains("caseBAD_KEY:words=getString(R.string.id_not_valid);color=R.color.kq_danger;"));
        assertTrue(screen.contains("caseBAD_CHECK:caseBAD_KEY:reason=R.string.air_nc_why_fix;"));
    }

    /**
     * The command line's row says a refused key in words of its own, "the ID is not valid", and a failed check as "the
     * check does not match": the check of a refused key holds (CNT-13).
     */
    @Test
    public void the_command_line_says_a_refused_key_is_not_valid() throws IOException
    {
        assertEquals(R.string.air_cmd_id_not_valid, AirFragment.commandNoteWords(AirNewContactModel.CommandNote.NOT_VALID));
        assertEquals(R.string.air_cmd_id_bad, AirFragment.commandNoteWords(AirNewContactModel.CommandNote.BAD));
        final String air = new String(Files.readAllBytes(new File("src/main/res/values/strings_air.xml").toPath()),
                                      StandardCharsets.UTF_8);
        assertTrue(air.contains("<string name=\"air_cmd_id_not_valid\">the ID is not valid</string>"));
        assertTrue(air.contains("<string name=\"air_cmd_id_bad\">the check does not match</string>"));
    }

    /**
     * The JNI hands toxcore's own number of the error up, negated (jni-c-toxcore.c, tox_1friend_1add), and the words
     * are chosen by the place of a name in ToxVars: the two orders are the same as toxcore's tox.h.
     */
    @Test
    public void the_errors_stand_in_the_order_toxcore_numbers_them() throws IOException
    {
        final File header = new File("../../../khandaq-desktop/buildscripts/toxcore/toxcore/tox.h");
        assertTrue("toxcore's header at " + header.getAbsolutePath(), header.isFile());
        final String source = new String(Files.readAllBytes(header.toPath()), StandardCharsets.UTF_8);
        final int start = source.indexOf("typedef enum Tox_Err_Friend_Add {");
        final int end = source.indexOf("} Tox_Err_Friend_Add;", start);
        assertTrue(start >= 0 && end > start);
        final Matcher name = Pattern.compile("\\b(TOX_ERR_FRIEND_ADD_[A-Z_]+),").matcher(source.substring(start, end));
        final List<String> toxcore = new ArrayList<>();
        while (name.find())
        {
            toxcore.add(name.group(1));
        }
        final List<String> ours = new ArrayList<>();
        for (final ToxVars.TOX_ERR_FRIEND_ADD error : ToxVars.TOX_ERR_FRIEND_ADD.values())
        {
            ours.add(error.name());
        }
        assertEquals(toxcore, ours);
    }

    private static String words(final ToxVars.TOX_ERR_FRIEND_ADD error)
    {
        return HelperFriend.friend_add_error_text(-error.ordinal());
    }
}
