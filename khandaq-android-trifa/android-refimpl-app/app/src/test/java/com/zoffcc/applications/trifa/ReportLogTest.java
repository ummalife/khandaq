package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1d): the log of the app where it leaves logcat, into a crash file, a crash report,
 * the log of the network and its export. A crash file and a report take the lines of logcat from the opening of the
 * profile in use only (logcat -T, at the mark the opening writes, ReportLog.SINCE), never the lines of a profile
 * deleted, erased, set aside or imported over; with no mark they can read, they take no line of it, only the stack. In
 * each line of the log that goes out, the message loses what names a profile: each run of eight hex characters or
 * more, the name after the last slash of a path, and each content:// and file:// uri; the head of the line (the time,
 * the process, the thread, the level and the tag) stays as it is. In the source, no call of the log in release names
 * a group, a file or a hash of a profile, and the logs that only debug builds write stay off.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ReportLogTest
{
    /** The folders of the app are those of the test (DeleteGuard). */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private static final String MAIN = "src/main/java/";
    private static final String JAVA = MAIN + "com/zoffcc/applications/trifa/";
    /** The id of a group, as the store of encrypted files names the folder of a chat by the key of it. */
    private static final String KEY = "4C7E19A2D05B83F6E21C9A4D7B0E53F8C6A19D2E74B05C8F3A6E1D94B27C05E8";
    /** The name of a file a contact sent. */
    private static final String NAME = "Night Shift.jpg";
    /** The opening of the profile: 2026-01-02 10:33:20.123 UTC. */
    private static final long OPENED = 1_767_350_000_123L;
    /** The filter of the crash report (Logging.PopulateLogcatAsyncTask). */
    private static final String[] FILTER = {"System.out:I", "AndroidRuntime:E", "*:S"};

    private Context context;
    private SharedPreferences device;
    private ReportLog.Reader readerBefore;
    private final List<String[]> ran = new ArrayList<>();
    private String logcat = "";

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        device = Spaces.devicePreferences(context);
        device.edit().clear().commit();
        readerBefore = ReportLog.reader;
        ReportLog.reader = argv -> {
            ran.add(argv);
            return logcat;
        };
        NetworkDiagnosticsLog.clear();
        ShadowLog.clear();
    }

    @After
    public void tearDown()
    {
        ReportLog.reader = readerBefore;
        device.edit().clear().commit();
        NetworkDiagnosticsLog.clear();
    }

    private static String[] logcatSince(final String since, final String... filter)
    {
        final String[] head = {"logcat", "-d", "-v", "threadtime", "-T", since};
        final String[] argv = new String[head.length + filter.length];
        System.arraycopy(head, 0, argv, 0, head.length);
        System.arraycopy(filter, 0, argv, head.length, filter.length);
        return argv;
    }

    // ---- the command: from the mark of the opening, as seconds and milliseconds of the epoch ----

    @Test
    public void the_log_is_read_from_the_opening_of_the_profile_in_use()
    {
        device.edit().putLong(ReportLog.SINCE, OPENED).commit();
        assertArrayEquals(logcatSince("1767350000.123"), ReportLog.command(device, OPENED + 60_000L));
        assertArrayEquals("the filter after the time", logcatSince("1767350000.123", FILTER),
                          ReportLog.command(device, OPENED + 60_000L, FILTER));
        device.edit().putLong(ReportLog.SINCE, 1_767_350_000_007L).commit();
        assertArrayEquals("three digits of milliseconds", logcatSince("1767350000.007"),
                          ReportLog.command(device, OPENED));
    }

    /** The clock went back since the opening: the mark is later than now, and no line is read, never all of them. */
    @Test
    public void a_mark_later_than_now_reads_no_log()
    {
        device.edit().putLong(ReportLog.SINCE, OPENED).commit();
        assertNotNull("at the moment of the mark itself", ReportLog.command(device, OPENED));
        assertNull(ReportLog.command(device, OPENED - 1L));
    }

    @Test
    public void a_mark_that_does_not_read_reads_no_log()
    {
        device.edit().putLong(ReportLog.SINCE, OPENED).commit();
        assertNotNull(ReportLog.command(device, OPENED + 1L));
        device.edit().putString(ReportLog.SINCE, "1767350000.123").commit();
        assertNull("a mark of another kind", ReportLog.command(device, OPENED + 1L));
        device.edit().putLong(ReportLog.SINCE, 0L).commit();
        assertNull("no moment", ReportLog.command(device, OPENED + 1L));
        device.edit().putLong(ReportLog.SINCE, -OPENED).commit();
        assertNull("before the epoch", ReportLog.command(device, OPENED + 1L));
    }

    @Test
    public void no_mark_reads_no_log()
    {
        device.edit().putLong(ReportLog.SINCE, OPENED).commit();
        assertNotNull(ReportLog.command(device, OPENED + 1L));
        device.edit().remove(ReportLog.SINCE).commit();
        assertNull(ReportLog.command(device, OPENED + 1L));
    }

    // ---- what is read ----

    @Test
    public void the_log_read_is_its_lines_since_the_mark_with_what_they_name_taken_out()
    {
        final long mark = System.currentTimeMillis() - 1_000L;
        device.edit().putLong(ReportLog.SINCE, mark).commit();
        logcat = "01-02 10:33:21.456  4321  4390 W trifa.HelperGeneric: read failed path=/datadir/files/" + KEY + "/"
                 + NAME + " pos=0\n";
        final String read = ReportLog.read(context, FILTER);
        assertEquals("01-02 10:33:21.456  4321  4390 W trifa.HelperGeneric: read failed path=/datadir/files/*/*"
                     + " pos=0\n", read);
        assertEquals("one command", 1, ran.size());
        assertArrayEquals(logcatSince(String.format(Locale.ROOT, "%d.%03d", mark / 1000L, mark % 1000L), FILTER),
                          ran.get(0));
    }

    @Test
    public void with_no_mark_it_can_read_a_report_takes_no_line_of_the_log()
    {
        logcat = "01-02 10:33:21.456  4321  4390 I trifa.MainActivity: anything\n";
        device.edit().putLong(ReportLog.SINCE, System.currentTimeMillis() - 1_000L).commit();
        assertEquals("with a mark", logcat, ReportLog.read(context));
        ran.clear();
        device.edit().remove(ReportLog.SINCE).commit();
        assertEquals("no mark", ReportLog.NO_LOG, ReportLog.read(context));
        device.edit().putLong(ReportLog.SINCE, System.currentTimeMillis() + 3_600_000L).commit();
        assertEquals("a mark later than now", ReportLog.NO_LOG, ReportLog.read(context));
        device.edit().putString(ReportLog.SINCE, "soon").commit();
        assertEquals("a mark that does not read", ReportLog.NO_LOG, ReportLog.read(context));
        assertEquals("logcat is not run", 0, ran.size());
        device.edit().putLong(ReportLog.SINCE, System.currentTimeMillis() - 1_000L).commit();
        ReportLog.reader = argv -> {
            throw new IOException("not run");
        };
        assertEquals("logcat that fails", ReportLog.NO_LOG, ReportLog.read(context));
    }

    // ---- what a line of the log loses ----

    @Test
    public void each_run_of_eight_hex_characters_or_more_goes()
    {
        assertEquals("key=* part=* ft_id=12 short=1234567",
                     ReportLog.message("key=" + KEY + " part=" + KEY.substring(0, 8) + " ft_id=12 short=1234567"));
        assertEquals("draft_f_*", ReportLog.message("draft_f_" + KEY.toLowerCase(Locale.ROOT)));
        assertEquals("null", ReportLog.message(null));
    }

    @Test
    public void the_name_after_the_last_slash_of_a_path_goes()
    {
        assertEquals("open failed: /storage/emulated/0/Download/*: ENOENT (No such file or directory)",
                     ReportLog.message("open failed: /storage/emulated/0/Download/report.pdf: ENOENT (No such file or"
                                       + " directory)"));
        assertEquals("a name with spaces, to what follows it", "path=/storage/emulated/0/Download/* pos=0 len=10",
                     ReportLog.message("path=/storage/emulated/0/Download/" + NAME + " pos=0 len=10"));
        assertEquals("copy:/a/* -> /b/*", ReportLog.message("copy:/a/" + NAME + " -> /b/" + NAME));
        assertEquals("a folder stays", "dir=/storage/emulated/0/Download/", ReportLog.message(
                "dir=/storage/emulated/0/Download/"));
        assertEquals("each line of a text on its own", "at /a/*\nnext line",
                     ReportLog.message("at /a/" + NAME + "\nnext line"));
        final String frame = "\tat com.zoffcc.applications.trifa.HelperGeneric.copy(HelperGeneric.java:1249)";
        assertEquals("a frame of a stack stays", frame, ReportLog.message(frame));
    }

    @Test
    public void a_content_or_file_uri_goes()
    {
        assertEquals("uri=content://* sent", ReportLog.message(
                "uri=content://com.android.providers.media.documents/document/image%3A1234 sent"));
        assertEquals("uri=file://* sent", ReportLog.message("uri=file:///storage/emulated/0/DCIM/IMG_1.jpg sent"));
    }

    /** A path in the store of encrypted files names the chat by its key and the file by its name: neither stays. */
    @Test
    public void a_path_of_the_encrypted_store_goes_without_its_key_and_its_name()
    {
        final String said = ReportLog.message("export:missing:/datadir/files/" + KEY + "/" + NAME);
        assertEquals("export:missing:/datadir/files/*/*", said);
        final String upper = said.toUpperCase(Locale.ROOT);
        for (int at = 0; at + 8 <= KEY.length(); at++)
        {
            assertFalse(said, upper.contains(KEY.substring(at, at + 8)));
        }
        assertFalse(said, said.contains("Night") || said.contains("Shift"));
    }

    /** The head of a line of logcat -v threadtime stays as it is: a report with no time, process or tag is not read. */
    @Test
    public void only_the_message_of_a_line_of_logcat_loses_what_it_names()
    {
        // A process and a thread whose numbers the rule of hex would take, were it the head's.
        final String head = "01-02 10:33:21.456 10012345 10012399 W trifa.HelperGeneric: ";
        assertEquals(head + "path=/datadir/files/*/* pos=0",
                     ReportLog.lines(head + "path=/datadir/files/" + KEY + "/" + NAME + " pos=0"));
        assertEquals("each line on its own, the line that is no line of a message whole",
                     "--------- beginning of main\n" + head + "key=*\njava.io.FileNotFoundException: /data/*\n",
                     ReportLog.lines("--------- beginning of main\n" + head + "key=" + KEY
                                     + "\njava.io.FileNotFoundException: /data/" + NAME + "\n"));
        assertEquals("", ReportLog.lines(null));
    }

    /** The name of a row of g_opts in the log is as any text of the log: one rule, not two (HelperGeneric). */
    @Test
    public void the_name_of_a_row_of_g_opts_is_shown_as_any_text_of_the_log() throws IOException
    {
        for (final String key : new String[]{"draft_f_" + KEY, "ngc_cancel_" + KEY + "_" + KEY, null})
        {
            assertEquals(ReportLog.message(key), HelperGeneric.g_opts_key_for_log(key));
        }
        assertEquals("draft_f_*", HelperGeneric.g_opts_key_for_log("draft_f_" + KEY));
        assertFalse("no rule of hex of its own", code(JAVA + "HelperGeneric.java").contains("{8,}"));
    }

    // ---- where the log goes out ----

    /** The log of the network: its lines in memory, the same lines in logcat, and the file it exports of them. */
    @Test
    public void the_log_of_the_network_keeps_what_it_is_told_without_what_that_names()
    {
        NetworkDiagnosticsLog.log("file", "path=/datadir/files/" + KEY + "/" + NAME + " pos=0");
        final String kept = NetworkDiagnosticsLog.snapshot();
        assertTrue(kept, kept.endsWith(" [file] path=/datadir/files/*/* pos=0\n"));
        boolean logged = false;
        for (final ShadowLog.LogItem item : ShadowLog.getLogsForTag("trifa.NetDiagLog"))
        {
            logged = true;
            assertTrue(item.msg, item.msg.endsWith(" [file] path=/datadir/files/*/* pos=0"));
        }
        assertTrue("logged", logged);
    }

    /** No code reads logcat but ReportLog: not the crash file, not a report, not with a filter of its own. */
    @Test
    public void the_log_leaves_logcat_through_one_reader_only() throws IOException
    {
        final Pattern logcatCommand = Pattern.compile("\"logcat\\b");
        final TreeSet<String> reading = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Paths.get(MAIN)))
        {
            files.filter(p -> p.toString().endsWith(".java")).forEach(p -> {
                if (logcatCommand.matcher(code(p.toString())).find())
                {
                    reading.add(p.getFileName().toString());
                }
            });
        }
        assertEquals("[ReportLog.java]", reading.toString());
        assertTrue("the crash file", bare(body(code(JAVA + "MainApplication.java"), "void save_error_msg()"))
                .contains("=ReportLog.read(this);"));
        assertTrue("the report, with its filter", bare(code(MAIN + "com/zoffcc/applications/logging/Logging.java"))
                .contains("ReportLog.read(context,\"System.out:I\",\"AndroidRuntime:E\",\"*:S\")"));
    }

    /** The stack of a crash goes into the crash file and out with a report: without what it names of a profile. */
    @Test
    public void the_stack_of_a_crash_loses_what_it_names_before_it_is_written() throws IOException
    {
        final String crash = bare(body(code(JAVA + "MainApplication.java"),
                                       "private void handleUncaughtException(Thread thread, Throwable e)"));
        final String scrub = "last_stack_trace_as_string=ReportLog.message(last_stack_trace_as_string);";
        final int at = crash.indexOf(scrub);
        assertTrue(crash, at > crash.lastIndexOf("last_stack_trace_as_string=Log.getStackTraceString(e);"));
        assertTrue(at < crash.indexOf("save_error_msg();"));
        assertEquals("once", at, crash.lastIndexOf(scrub));
    }

    /**
     * An import over the profile: its lines from the wipe of the tables on are of the profile it brings. W8b: the
     * import wipes no table, the start after it does (ImportSwap); the mark comes before its save takes the place of
     * the live one.
     */
    @Test
    public void an_import_over_the_profile_marks_its_opening_before_it_wipes() throws IOException
    {
        final String code = bare(code(JAVA + "HelperGeneric.java"));
        final int at = code.indexOf("ReportLog.opened(context);");
        assertTrue(at > 0);
        assertTrue(at < code.indexOf("ImportSwap.swapIn(context,", at));
        assertEquals("once", at, code.lastIndexOf("ReportLog.opened(context);"));
    }

    /** Erase everything clears the device's preferences as it begins: the mark goes with them. */
    @Test
    public void erase_everything_takes_the_mark()
    {
        device.edit().putLong(ReportLog.SINCE, OPENED).commit();
        assertTrue(AppLockHelper.beginErase(context));
        assertFalse(Spaces.devicePreferences(context).contains(ReportLog.SINCE));
    }

    // ---- the source: what the calls of the log in release name ----

    /**
     * Each method whose calls of android.util.Log named a group, a file or a hash of a profile, with the names they
     * are not to name (as whole words outside their string literals): a release build keeps each of these calls, and
     * logcat keeps what they write beyond Delete profile, Erase everything and set aside.
     */
    private static final String[][] CALLS = {
            // A group: its id or a part of it, a topic's id, a key of g_opts made of them, a conference's id.
            {"MessageDeliveryRetryHelper.java", "static void retryGroupMessage(", "group_identifier"},
            {"OutgoingAttachmentQueue.java", "private static void stageGroupBatch(", "groupId", "uri"},
            {"HelperGroup.java", "private static boolean escalate_if_alone_too_long(", "group_identifier_short",
             "group_identifier"},
            {"MessageDeliveryWatchdog.java", "private static void watch_undelivered_group_messages(",
             "group_identifier_short", "group_identifier"},
            {"ForumTopicBook.java", "static synchronized boolean mute(", "topicId", "groupId"},
            {"HelperGroup.java", "static void cancel_ngc_file_send_by_user(", "key", "groupId", "msgIdHash"},
            {"HelperGroup.java", "private static void clear_ngc_user_cancel(", "key", "groupId", "msgIdHash"},
            {"ConfGroupAudioPlayer.java", "protected void onCreate(", "conf_id"},
            // A file: its name, its path, its uri, a hash of its path.
            {"FileTransferDebug.java", "static void logUserSelectedFile(", "path"},
            {"FileTransferDebug.java", "static void logFileRecv(", "filename"},
            {"GlideUtils.java", "public static boolean loadVideoFromUri(", "filename_with_path"},
            {"GlideUtils.java", "public static void loadImageFromUri(", "uri"},
            {"HelperFiletransfer.java", "static void handle_outgoing_chunk_send_result(", "file_name"},
            {"HelperFiletransfer.java", "static void log_filetransfer_cancel(", "file_name"},
            {"HelperFiletransfer.java", "static void fail_incoming_filetransfer(", "file_name"},
            {"HelperGeneric.java", "static void copy_real_file_to_vfs_file(", "src_path_name", "src_file_name",
             "dst_path_name", "dst_file_name", "uniq_temp_filename"},
            {"HelperGeneric.java",
             "export_vfs_file_to_public_storage(Context context, String src_path_name, String src_file_name,",
             "vfs_file", "src_path_name", "src_file_name", "preferred_display_name"},
            {"HelperGeneric.java", "static byte[] read_chunk_from_SD_file(", "file_name_with_path"},
            {"OutgoingAttachmentQueue.java", "private static void stageFriendBatch(", "uri"},
            {"ProfileContentFragment.java", "static int save_own_avatar(", "filepath_wrapped", "filename_wrapped",
             "uri"},
            // A hash: of a message or of a file, whole or a part of it.
            {"HelperFiletransfer.java", "static void start_outgoing_ft(", "file_id_buffer_hex"},
            {"HelperGeneric.java", "static void receive_incoming_message(", "msg_id_as_hex_string"},
            {"GroupFileRecordClient.java", "static void onPacket(", "fileIdHex"},
            {"GroupFileSignature.java", "private static void check(", "shortId", "msg_id_hash"},
            {"GroupFileHolderServe.java", "static void onPacket(", "shortId", "msg_id_hash"},
            {"GroupFileHolderServe.java", "private static void handle(", "shortId", "msg_id_hash"},
            {"GroupFileHolderServe.java", "private static void hashThenHandle(", "shortId", "msg_id_hash"},
    };

    @Test
    public void no_call_of_the_log_in_release_names_a_group_a_file_or_a_hash_of_a_profile() throws IOException
    {
        for (final String[] entry : CALLS)
        {
            final List<String> found = LogsWithoutContactsTest.logCalls(entry[0], entry[1]);
            assertFalse("the method logs: " + entry[1], found.isEmpty());
            for (final String call : found)
            {
                for (int i = 2; i < entry.length; i++)
                {
                    assertFalse(entry[0] + ": a call of the log names " + entry[i] + ": " + call,
                                Pattern.compile("\\b" + entry[i] + "\\b").matcher(call).find());
                }
            }
        }
    }

    /** The logs only a debug build writes: the native one, the one of the database, and the others a flag turns on. */
    @Test
    public void the_logs_of_debug_builds_stay_off() throws IOException
    {
        final String[][] flags = {
                {JAVA + "MainActivity.java", "CTOXCORE_NATIVE_LOGGING"},
                {JAVA + "MainActivity.java", "NDK_STDOUT_LOGGING"},
                {JAVA + "MainActivity.java", "DEBUG_BATTERY_OPTIMIZATION_LOGGING"},
                {JAVA + "MainActivity.java", "DEBUG_USE_LOGFRIEND"},
                {JAVA + "MainActivity.java", "DEBUG_BSN_ON_PROFILE"},
                {MAIN + "com/zoffcc/applications/sorm/OrmaDatabase.java", "ORMA_TRACE"},
                {MAIN + "com/zoffcc/applications/sorm/OrmaDatabase.java", "ORMA_LONG_RUNNING_TRACE"},
                {MAIN + "org/secuso/privacyfriendlynetmonitor/Assistant/Const.java", "IS_DEBUG"},
        };
        for (final String[] flag : flags)
        {
            final Matcher off = Pattern.compile("\\bboolean\\s+" + flag[1] + "\\s*=\\s*false\\s*;")
                                       .matcher(code(flag[0]));
            assertTrue(flag[1], off.find());
            assertFalse(flag[1] + " once", off.find());
        }
        final String logI = body(code(JAVA + "HelperGeneric.java"),
                                 "static void logI(final String tag, final String msg)");
        assertEquals("HelperGeneric.logI writes in a debug build only", "{if(BuildConfig.DEBUG){Log.i(tag,msg);}}",
                     bare(logI));
    }

    // ---- helpers ----

    private static String code(final String path)
    {
        try
        {
            return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new AssertionError(path, e);
        }
    }

    /** The body of the one method {@code signature} begins, from its brace to the brace that closes it. */
    private static String body(final String code, final String signature)
    {
        final int start = code.indexOf(signature);
        assertTrue(signature, start >= 0);
        assertEquals("one method begins so: " + signature, start, code.lastIndexOf(signature));
        final int open = code.indexOf('{', start);
        int depth = 0;
        for (int i = open; i < code.length(); i++)
        {
            final char c = code.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if ((c == '}') && (--depth == 0))
            {
                return code.substring(open, i + 1);
            }
        }
        throw new AssertionError("not closed: " + signature);
    }

    /** The code without its spaces. */
    private static String bare(final String code)
    {
        return code.replaceAll("\\s+", "");
    }
}
