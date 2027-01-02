package com.zoffcc.applications.trifa;

import android.app.Application;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1c): the log of the app goes into the crash files and out with a crash report
 * (MainApplication.save_error_msg, CrashReportFiles), and a release build keeps every call of android.util.Log. None
 * of these names a contact there: by its key or a part of it, by its name, or by the words of its message. The name of
 * a row of g_opts keeps its kind (draft_f_*), each run of hex in it shown as "*".
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class LogsWithoutContactsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String PEER = "4C7E19A2D05B83F6E21C9A4D7B0E53F8C6A19D2E74B05C8F3A6E1D94B27C05E8";
    private static final String NAME = "Night Shift";
    private static final Pattern LOG_CALL = Pattern.compile("\\bLog\\s*\\.\\s*(v|d|i|w|e|wtf)\\s*\\(");

    private OrmaDatabase ormaBefore;
    private InMemoryOrma db;

    @Before
    public void setUp()
    {
        ormaBefore = TrifaToxService.orma;
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        MainActivity.cache_fnum_pubkey.clear();
        ShadowLog.clear();
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = ormaBefore;
        MainActivity.cache_fnum_pubkey.clear();
    }

    /** Each line logged since the last clear that names the contact: by its key, eight characters of it, or name. */
    private static List<String> naming(final String key, final String name)
    {
        final List<String> found = new ArrayList<>();
        for (final ShadowLog.LogItem item : ShadowLog.getLogs())
        {
            final String line = String.valueOf(item.msg);
            final String upper = line.toUpperCase(Locale.ROOT);
            boolean names = (name != null) && line.contains(name);
            for (int at = 0; !names && (at + 8 <= key.length()); at++)
            {
                names = upper.contains(key.substring(at, at + 8).toUpperCase(Locale.ROOT));
            }
            if (names)
            {
                found.add(item.tag + ": " + line);
            }
        }
        return found;
    }

    @Test
    public void a_row_of_g_opts_named_after_a_contact_is_logged_by_its_kind()
    {
        HelperGeneric.set_g_opts("draft_f_" + PEER, "half a line");
        HelperGeneric.set_g_opts("draft_f_" + PEER, "a whole line");
        HelperGeneric.del_g_opts("draft_f_" + PEER);
        assertEquals(Collections.emptyList(), naming(PEER, null));
        int kinds = 0;
        for (final ShadowLog.LogItem item : ShadowLog.getLogs())
        {
            if (String.valueOf(item.msg).contains("key=draft_f_*"))
            {
                kinds++;
            }
        }
        assertEquals("the insert, the update and the delete, each by the kind of the row", 3, kinds);
    }

    @Test
    public void the_transfers_of_a_removed_contact_go_without_its_key_in_the_log()
    {
        HelperFriend.delete_friend_all_filetransfers(PEER);
        assertEquals(Collections.emptyList(), naming(PEER, null));
    }

    @Test
    public void a_change_of_what_a_contact_can_do_is_logged_by_its_number()
    {
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = PEER;
        friend.name = NAME;
        friend.msgv3_capability = 0;
        db.friends.insert(friend);
        MainActivity.cache_fnum_pubkey.put(7L, PEER);

        HelperFriend.update_friend_msgv3_capability(7L, 1);
        assertEquals("the change is made", 1L,
                     TrifaToxService.orma.selectFromFriendList().tox_public_key_stringEq(PEER).get(0).msgv3_capability);
        assertEquals(Collections.emptyList(), naming(PEER, NAME));
    }

    // The calls below run on toxcore or on a screen, which a unit test does not have: their code is read.

    @Test
    public void a_member_taken_out_of_a_conference_is_not_named_in_the_log() throws IOException
    {
        assertNoneNames(logCalls("ConferenceMessageListActivity.java", "synchronized void remove_group_user("),
                        "peer_pubkey");
    }

    @Test
    public void a_friend_chosen_for_a_conference_is_not_named_in_the_log() throws IOException
    {
        assertNoneNames(logCalls("ConferenceMessageListActivity.java",
                                 "public void onActivityResult(int requestCode, int resultCode, Intent data)"),
                        "result_friend_pubkey");
    }

    @Test
    public void a_friend_added_to_toxcore_again_is_logged_by_its_number() throws IOException
    {
        assertNoneNames(logCalls("HelperFriend.java",
                                 "static long ensure_friend_in_tox_core(final String friend_public_key)"),
                        "pk", "friend_public_key");
    }

    @Test
    public void the_state_of_a_friend_put_right_is_logged_by_its_number() throws IOException
    {
        assertNoneNames(logCalls("HelperFriend.java", "static void reconcile_friend_connection_state("),
                        "friend_pubkey");
    }

    @Test
    public void the_end_of_a_file_that_was_here_already_is_logged_by_its_numbers() throws IOException
    {
        assertNoneNames(logCalls("HelperFiletransfer.java", "static boolean incoming_chunk_of_file_already_here("),
                        "key");
    }

    @Test
    public void a_message_received_is_not_written_to_the_log() throws IOException
    {
        assertNoneNames(logCalls("HelperGeneric.java", "static void receive_incoming_message("), "raw_message",
                        "friend_message_text_utf8");
    }

    /** No call names any of {@code names}, as a whole word outside its string literals. */
    private static void assertNoneNames(final List<String> calls, final String... names)
    {
        assertFalse("the method logs", calls.isEmpty());
        for (final String call : calls)
        {
            for (final String name : names)
            {
                assertFalse("a call of the log names a contact: " + call,
                            Pattern.compile("\\b" + name + "\\b").matcher(call).find());
            }
        }
    }

    /**
     * Each call of android.util.Log in the body of the method of {@code file} that {@code signature} begins, whole, its
     * string literals emptied and its spaces made one. HelperGeneric.logI, which a release build does not log, is none.
     */
    private static List<String> logCalls(final String file, final String signature) throws IOException
    {
        final String code = blank(new String(Files.readAllBytes(Paths.get(JAVA + file)), StandardCharsets.UTF_8));
        final int start = code.indexOf(signature);
        assertTrue(signature, start >= 0);
        assertEquals("one method begins so: " + signature, start, code.lastIndexOf(signature));
        final int open = code.indexOf('{', start);
        final String body = code.substring(open, closing(code, open, '{', '}') + 1);
        final List<String> calls = new ArrayList<>();
        final Matcher call = LOG_CALL.matcher(body);
        while (call.find())
        {
            final int paren = call.end() - 1;
            calls.add(body.substring(call.start(), closing(body, paren, '(', ')') + 1).replaceAll("\\s+", " "));
        }
        return calls;
    }

    /** Where the bracket {@code at} opens closes, in code whose literals and comments {@link #blank} took away. */
    private static int closing(final String code, final int at, final char open, final char close)
    {
        int depth = 0;
        for (int i = at; i < code.length(); i++)
        {
            final char c = code.charAt(i);
            if (c == open)
            {
                depth++;
            }
            else if ((c == close) && (--depth == 0))
            {
                return i;
            }
        }
        throw new AssertionError("not closed: " + code.substring(at, Math.min(code.length(), at + 80)));
    }

    /** The code without its comments, each string and character literal emptied ("" and ''). */
    private static String blank(final String code)
    {
        final StringBuilder out = new StringBuilder(code.length());
        int i = 0;
        while (i < code.length())
        {
            final char c = code.charAt(i);
            if ((c == '"') || (c == '\''))
            {
                int j = i + 1;
                while ((j < code.length()) && (code.charAt(j) != c))
                {
                    j += (code.charAt(j) == '\\') ? 2 : 1;
                }
                out.append(c).append(c);
                i = j + 1;
            }
            else if (code.startsWith("//", i))
            {
                final int end = code.indexOf('\n', i);
                i = (end < 0) ? code.length() : end;
            }
            else if (code.startsWith("/*", i))
            {
                final int end = code.indexOf("*/", i + 2);
                i = (end < 0) ? code.length() : end + 2;
                out.append(' ');
            }
            else
            {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }
}
