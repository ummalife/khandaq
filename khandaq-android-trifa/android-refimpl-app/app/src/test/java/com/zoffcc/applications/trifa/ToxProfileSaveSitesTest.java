package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48): where the Tox profile is saved, read from the source. What toxcore says of a group again at each
 * connection asks for a save within 3 s (ToxSaveWindow); the self join, a conference that connects, a stop and a start
 * save at once; the tox thread's loop writes what waits, between two of its tox_iterate calls, before its long sleep
 * to save the battery and at its end; a save takes what waits under the save's semaphore, right before the native
 * call.
 */
public class ToxProfileSaveSitesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String AT_ONCE = "update_savedata_file_wrapper();";
    private static final String SOON = "HelperGeneric.update_savedata_file_wrapper_soon();";

    /** The callbacks of what toxcore says of a group again at each connection. */
    private static final String[] WINDOWED = {
            "static void android_tox_callback_group_peer_join_cb_method(",
            "static void android_tox_callback_group_peer_exit_cb_method(",
            "static void android_tox_callback_group_peer_name_cb_method(",
            "static void android_tox_callback_group_join_fail_cb_method(",
            "static void android_tox_callback_group_moderation_cb_method(",
            "static void android_tox_callback_group_connection_status_cb_method(",
            "static void android_tox_callback_group_topic_cb_method(",
            "static void android_tox_callback_group_privacy_state_cb_method(",
    };

    @Test
    public void what_toxcore_says_of_a_group_at_each_connection_saves_within_the_window()
    {
        final String main = read(JAVA + "MainActivity.java");
        for (final String callback : WINDOWED)
        {
            final String body = method(main, callback);
            assertEquals(callback, 1, count(body, SOON));
            assertEquals(callback, 0, count(body, AT_ONCE));
            assertFalse(callback, body.contains("update_savedata_file_wrapper_throttled"));
        }
    }

    @Test
    public void the_self_join_and_a_conference_that_connects_save_at_once()
    {
        final String main = read(JAVA + "MainActivity.java");
        final String selfJoin = method(main, "static void android_tox_callback_group_self_join_cb_method(");
        assertEquals(1, count(selfJoin, AT_ONCE));
        assertFalse(selfJoin.contains("_soon"));
        final String conference = method(main, "static void android_tox_callback_conference_connected_cb_method(");
        assertEquals(1, count(conference, "HelperGeneric." + AT_ONCE));
        assertFalse(conference.contains("_soon"));
    }

    @Test
    public void the_tox_thread_writes_what_waits_after_its_passes_before_its_long_sleep_and_at_its_end()
    {
        final String service = read(JAVA + "TrifaToxService.java");
        final int loop = at(service, "append_logger_msg(TAG + \"::\" + \"tox main loop START\");", 0);
        final int loopEnd = at(service, "append_logger_msg(TAG + \"::\" + \"tox main loop stop\");", loop);
        final String inLoop = service.substring(loop, loopEnd);
        // After the work other threads asked for, between two tox_iterate calls, at each pass.
        assertTrue(bare(inLoop).contains("tox_iterate_unless_held();HelperGroup.run_pending_group_leaves();"
                                         + "HelperGroup.maintain_all_groups();"));
        assertTrue(bare(inLoop).contains("tox_thread_tasks.drain();ConnectionHealthMonitor.tick();"
                                         + "HelperGeneric.update_savedata_file_wrapper_if_due();"));
        assertEquals(1, count(inLoop, "HelperGeneric.update_savedata_file_wrapper_if_due();"));
        // Before the long sleep to save the battery, first thing.
        assertTrue(bare(inLoop).contains("if((PREF__X_battery_saving_mode)&&(battery_saving_can_sleep())){"
                                         + "HelperGeneric.update_savedata_file_wrapper_if_waiting();"));
        assertEquals(1, count(inLoop, "update_savedata_file_wrapper_if_waiting();"));
        // At its end: after the groups being left are left, while the queue of the tox thread is still open, and
        // before the tox instance goes.
        final String end = service.substring(loopEnd, at(service, "MainActivity.tox_kill();", loopEnd));
        assertTrue(bare(end).contains("HelperGroup.flush_pending_group_leaves();"
                                      + "HelperGeneric.update_savedata_file_wrapper_if_waiting();"));
        assertTrue(end.indexOf("update_savedata_file_wrapper_if_waiting();")
                   < end.indexOf("tox_thread_tasks.close();"));
        assertEquals(1, count(service, "update_savedata_file_wrapper_if_due();"));
        assertEquals(2, count(service, "update_savedata_file_wrapper_if_waiting();"));
    }

    @Test
    public void a_stop_saves_at_once_and_a_start_saves_on_the_tox_thread_before_its_first_tox_iterate()
    {
        final String service = read(JAVA + "TrifaToxService.java");
        final String stop = method(service, "void stop_tox_fg(final boolean want_exit)");
        assertTrue(stop.indexOf("HelperGeneric.update_savedata_file_wrapper(); // save on tox shutdown")
                   < at(stop, "stop_me = true;", 0));
        // What waits while no tox thread runs is held by this save of the start: the queue of the tox thread is open,
        // and toxcore has not iterated yet.
        final String all = bare(service);
        final int open = at(all, "tox_thread_tasks.open();", 0);
        final int startSave = at(all, "HelperGeneric.logI(TAG,\"AAA:011\");HelperGeneric.update_savedata_file_wrapper();",
                                 open);
        assertTrue(startSave < at(all, "tox_iterate_unless_held();", open));
        assertTrue("toxcore iterates nowhere before the queue opens", at(all, "tox_iterate_unless_held();", 0) > open);
    }

    @Test
    public void a_save_takes_what_waits_under_its_semaphore_right_before_the_native_call()
    {
        final String generic = read(JAVA + "HelperGeneric.java");
        final String save = bare(method(generic, "static void update_savedata_file_wrapper()\n"));
        final int blocked = at(save, "if(MainActivity.identity_load_blocked)", 0);
        final int acquired = at(save, "MainActivity.semaphore_tox_savedata.acquire();", blocked);
        assertTrue(save.contains("try{tox_save_window.taken();MainActivity.update_savedata_file("));
        assertTrue(at(save, "tox_save_window.taken();", 0) > acquired);
        assertTrue(save.contains("finally{MainActivity.semaphore_tox_savedata.release();}"));
        assertEquals(1, count(save, "tox_save_window.taken();"));
        // The loop's two write what the window gives them, once, and the loop goes on whatever the save throws; an
        // ask only marks it.
        assertEquals("staticvoidupdate_savedata_file_wrapper_if_due(){if(tox_save_window.takeIfDue())"
                     + "{update_savedata_file_wrapper_in_loop();}",
                     bare(method(generic, "static void update_savedata_file_wrapper_if_due()")));
        assertEquals("staticvoidupdate_savedata_file_wrapper_if_waiting(){if(tox_save_window.takeWaiting())"
                     + "{update_savedata_file_wrapper_in_loop();}",
                     bare(method(generic, "static void update_savedata_file_wrapper_if_waiting()")));
        assertTrue(bare(method(generic, "private static void update_savedata_file_wrapper_in_loop()")).startsWith(
                "privatestaticvoidupdate_savedata_file_wrapper_in_loop(){try{update_savedata_file_wrapper();}"
                + "catch(Throwablet){"));
        assertEquals("staticvoidupdate_savedata_file_wrapper_soon(){tox_save_window.soon();",
                     bare(method(generic, "static void update_savedata_file_wrapper_soon()")));
    }

    private static int at(final String text, final String part, final int from)
    {
        final int i = text.indexOf(part, from);
        assertTrue(part, i >= 0);
        return i;
    }

    /** The code without its comments and without white space. */
    private static String bare(final String source)
    {
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "").replaceAll("\\s+", "");
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            n++;
        }
        return n;
    }

    /** The text of the method that starts with signature, up to its closing brace at class level. */
    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        assertEquals(signature, -1, source.indexOf(signature, start + 1));
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name, e);
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
