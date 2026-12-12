package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Message;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The length of a call in its transcript entry (redesign stage 3, E9): "Call, 4:12", minutes and seconds,
 * and the hours once there are any, as the iOS entry writes it. A stored entry is read back from its
 * words in any language the app ships, so it can be said again in the language of the app now.
 * KHANDAQ (01.12.2026, #102): an entry keeps who called, in a column nothing else goes by.
 */
public class CallEntryTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/";
    private static final long NOW = 1_796_126_400_000L;

    @Test
    public void a_call_is_minutes_and_two_digit_seconds()
    {
        assertEquals("0:00", HelperCall.callDuration(0));
        assertEquals("0:07", HelperCall.callDuration(7));
        assertEquals("4:12", HelperCall.callDuration(252));
        assertEquals("59:59", HelperCall.callDuration(3599));
    }

    @Test
    public void an_hour_and_more_shows_the_hours()
    {
        assertEquals("1:00:00", HelperCall.callDuration(3600));
        assertEquals("1:02:03", HelperCall.callDuration(3723));
        assertEquals("12:00:01", HelperCall.callDuration(43201));
    }

    @Test
    public void a_clock_that_went_back_is_no_time_at_all()
    {
        assertEquals("0:00", HelperCall.callDuration(-30));
    }

    /** {missed, no answer, entry format} as the four string files have them. */
    private static final String[][] WORDS = {
            {"Missed call", "No answer", "Call, %1$s"},
            {"Пропущенный звонок", "Без ответа", "Звонок, %1$s"},
            {"مكالمة فائتة", "لم يتم الرد", "مكالمة، %1$s"},
            {"未接来电", "无人接听", "通话，%1$s"},
    };

    @Test
    public void a_stored_entry_is_read_back_in_any_language()
    {
        assertEquals(HelperCall.StoredCall.MISSED, HelperCall.readStoredCall("Пропущенный звонок", WORDS).kind);
        assertEquals(HelperCall.StoredCall.NO_ANSWER, HelperCall.readStoredCall("无人接听", WORDS).kind);
        assertEquals(HelperCall.StoredCall.MISSED, HelperCall.readStoredCall("Missed call", WORDS).kind);
        final HelperCall.StoredCall call = HelperCall.readStoredCall("Звонок, 0:47", WORDS);
        assertEquals(HelperCall.StoredCall.ANSWERED, call.kind);
        assertEquals("0:47", call.length);
        assertEquals("4:12", HelperCall.readStoredCall("通话，4:12", WORDS).length);
    }

    @Test
    public void a_length_in_arabic_digits_comes_back_in_ascii()
    {
        final HelperCall.StoredCall call = HelperCall.readStoredCall(
                "مكالمة، \u0661:\u0660\u0662:\u0660\u0663", WORDS);
        assertEquals(HelperCall.StoredCall.ANSWERED, call.kind);
        assertEquals("1:02:03", call.length);
    }

    @Test
    public void other_words_are_not_a_call_entry()
    {
        assertNull(HelperCall.readStoredCall("Outgoing voice call", WORDS));
        assertNull(HelperCall.readStoredCall("Incoming voice call", WORDS));
        assertNull(HelperCall.readStoredCall("Call, soon", WORDS));
        assertNull(HelperCall.readStoredCall("Call, ", WORDS));
        assertNull(HelperCall.readStoredCall("Call, :47", WORDS));
        assertNull(HelperCall.readStoredCall("Call, 0:47 and more", WORDS));
        assertNull(HelperCall.readStoredCall(null, WORDS));
        assertNull(HelperCall.readStoredCall("Missed call", null));
    }

    // ---- who called ----

    /** An entry as the builds before 0.2.99 wrote it. */
    private static Message writtenBefore()
    {
        final Message m = new Message();
        m.tox_friendpubkey = "A1";
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.message_id = -1;
        m.resend_count = 99;
        m.sent_timestamp = NOW;
        m.sent_timestamp_ms = NOW;
        m.text = "Call, 4:12";
        m.read = true;
        m.is_new = false;
        m.sent_push = 0;
        return m;
    }

    @Test
    public void an_entry_is_written_as_before_and_with_it_who_called()
    {
        final Message ours = HelperCall.callEntry("A1", "Call, 4:12", false, NOW);
        final Message theirs = HelperCall.callEntry("A1", "Call, 4:12", true, NOW);
        assertEquals(HelperCall.CALLED_BY_US, ours.filetransfer_kind);
        assertEquals(HelperCall.CALLED_BY_THEM, theirs.filetransfer_kind);
        // An older entry has neither, and no file's row has either.
        assertEquals(0, writtenBefore().filetransfer_kind);
        for (final ToxVars.TOX_FILE_KIND kind : ToxVars.TOX_FILE_KIND.values())
        {
            assertNotEquals(kind.value, ours.filetransfer_kind);
            assertNotEquals(kind.value, theirs.filetransfer_kind);
        }
        for (final Message entry : new Message[]{ours, theirs})
        {
            // No message to report as seen, and none to send again.
            assertTrue(HelperMessageEdit.isLocalCallLogRow(entry));
            assertNull(HelperMessageSeen.Candidate.of(entry));
            assertFalse(MessageDeliveryRetryHelper.isDirectFailed(entry));
            // Every other column is as it was, so whatever goes by them finds the entry as before.
            entry.filetransfer_kind = 0;
            assertEquals(writtenBefore().toString(), entry.toString());
        }
    }

    @Test
    public void every_entry_is_told_who_called()
    {
        final String call = code("trifa/HelperCall.java");
        assertTrue(call.contains(bare("incoming = callEntryIncoming;")));
        assertTrue(call.contains(bare("logCallEntry(pubkey, callEntryText(context_s, incoming,"
                                      + " Callstate.call_start_timestamp, System.currentTimeMillis()), incoming);")));
        // The other entry is of a call of ours that did not begin.
        assertTrue(call.contains(bare("logCallEntry(friend_pubkey, context_s.getString(string_id), false);")));
        assertEquals(3, call.split("logCallEntry\\(", -1).length - 1);
        assertTrue(call.contains(bare("insert_into_message_db(callEntry(friend_pubkey, text, incoming,"
                                      + " System.currentTimeMillis()), true);")));
        assertTrue(code("trifa/MessageListActivity.java").contains(
                bare("HelperCall.logCallEvent(friend_pk, R.string.call_log_failed);")));
    }

    /**
     * The search, the export of the chats, the unread count, the order of the log, the retries, the seen reports, the
     * list of chats and the lists of media all go by other columns.
     */
    @Test
    public void nothing_goes_by_the_column_an_entry_keeps_it_in()
    {
        final String[] known = {
                // Set in the rows of files,
                "update_message_in_db_filetransfer_kind", "filetransfer_kind(m.filetransfer_kind)",
                "m.filetransfer_kind=TOX_FILE_KIND_DATA.value;", "m.filetransfer_kind=TOX_FILE_KIND_FTV2.value;",
                "filetransfer_kind(kind)",
                // where an old table left it empty,
                "`filetransfer_kind`INTEGERDEFAULT0", "\"onCreate:filetransfer_kind",
                "\"updateMessagesetfiletransfer_kind='0'wherefiletransfer_kindisNULL\"",
                // and compared between two states of one row.
                "a.filetransfer_kind!=b.filetransfer_kind"};
        for (final String name : sources())
        {
            final String path = "trifa/" + name;
            if (name.equals("HelperCall.java")
                || !BubbleTokens.read(JAVA + path).toLowerCase(Locale.ROOT).contains("filetransfer_kind"))
            {
                continue;
            }
            String code = code(path);
            for (final String use : known)
            {
                code = code.replace(use, "");
            }
            assertFalse(name, code.toLowerCase(Locale.ROOT).contains("filetransfer_kind"));
        }
    }

    /**
     * A backup of version 1 carried the database byte for byte; version 2 (PRF-02) carries a call as a line whose
     * "from" is who called, and a restore writes it back with that column. No row is copied without it.
     */
    @Test
    public void who_called_comes_along_with_the_history() throws IOException
    {
        assertTrue(BackupHelper.selfTest());
        assertTrue(code("trifa/AndroidBackupSource.java").contains(
                bare("line.put(\"from\", HelperCall.weCalled(m) ? \"me\" : key);")));
        assertTrue(code("trifa/AndroidBackupImport.java").contains(
                bare("final Message m = HelperCall.callEntry(chatId, words, !ours, t);")));
        final String row = code("sorm/Message.java");
        assertTrue(row.contains(bare("out.filetransfer_kind = in.filetransfer_kind;")));
        assertTrue(row.contains(bare("out.filetransfer_kind = rs.getInt(\"filetransfer_kind\");")));
        assertTrue(row.contains(bare("+ \",filetransfer_kind\"")));
        assertTrue(row.contains(bare(", this.filetransfer_kind);")));
        // The table was rebuilt, column by column, for the last time when this one came; 0 is what its rows got.
        final String screen = code("trifa/MainActivity.java");
        final int came = screen.indexOf("`filetransfer_kind`INTEGERDEFAULT0");
        assertTrue(came > 0);
        assertEquals(-1, screen.indexOf("CREATETABLE`__temp_Message`", came));
    }

    private static String[] sources()
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final String[] names = new File(root + JAVA + "trifa").list(
                    (dir, name) -> name.endsWith(".java") || name.endsWith(".kt"));
            if (names != null)
            {
                return names;
            }
        }
        throw new AssertionError("no sources from " + new File("").getAbsolutePath());
    }

    private static String code(final String path)
    {
        return bare(AntispamOnRequestTest.code(BubbleTokens.read(JAVA + path)));
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }
}
