package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48): where the Tox profile is saved, read from the source. What toxcore says of a group again at each
 * connection, and what the network repeats, asks for a save within 3 s (ToxSaveWindow); our own actions and
 * invitations ask the tox thread for their save (update_savedata_file_wrapper_async), and so does a stop; the self
 * join, a conference that connects and a start save at once, on the tox thread. The tox thread's loop writes what
 * waits, between two of its tox_iterate calls, before its long sleep to save the battery and at its end; a save takes
 * what waits under the save's semaphore, right before the native call. No save at once runs beside the tox thread's
 * tox_iterate: each is on a list, with why, and so is each that waits instead.
 */
public class ToxProfileSaveSitesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String DEBUG = "src/debug/java/com/zoffcc/applications/trifa/";
    private static final String AT_ONCE = "update_savedata_file_wrapper();";
    private static final String SOON = "HelperGeneric.update_savedata_file_wrapper_soon();";
    private static final String ASYNC = "update_savedata_file_wrapper_async();";

    /** The saves at once made on the tox thread: its start, its loop, and toxcore's callbacks in its tox_iterate. */
    private static final String[][] AT_ONCE_ON_THE_TOX_THREAD = {
            {JAVA + "MainActivity.java",
             "static void android_tox_callback_group_self_join_cb_method(long group_number)", "1"},
            {JAVA + "MainActivity.java",
             "static void android_tox_callback_conference_connected_cb_method(long conference_number)", "1"},
            // The run of its thread, after its queue opened (both checked below).
            {JAVA + "TrifaToxService.java", "void tox_thread_start_fg()", "2"},
            // Its start (TrifaToxService.tox_thread_start_fg).
            {JAVA + "HelperFriend.java", "static void remove_legacy_echobot_contact_if_present()", "1"},
            // TrifaToxService.load_and_add_all_groups, at its start and as it wakes from the sleep to save the battery.
            {JAVA + "HelperGroup.java", "static void remove_legacy_public_community_group()", "1"},
            {JAVA + "HelperGroup.java", "static void prune_stale_tox_groups()", "1"},
            // Its loop, and the end of its loop.
            {JAVA + "HelperGroup.java", "static void run_pending_group_leaves()", "1"},
            {JAVA + "HelperGroup.java", "static void flush_pending_group_leaves()", "1"},
            {JAVA + "HelperGeneric.java", "private static void update_savedata_file_wrapper_in_loop()", "1"},
    };

    /**
     * What the network repeats, which saved at once beside the tox thread's tox_iterate before: within the window, as
     * what toxcore says of a group again at each connection. In a bad network each round of reconnects saved the whole
     * profile.
     */
    private static final String[][] SOON_INSTEAD_OF_AT_ONCE = {
            // A group toxcore lost, joined again at a start or a reconnect.
            {JAVA + "HelperGroup.java", "static long ensure_group_in_tox(", "1"},
            // The reconnects of a group that does not connect, from its maintenance and from a screen.
            {JAVA + "HelperGroup.java", "static void kickstart_group_connection(", "1"},
            {JAVA + "HelperGroup.java",
             "static boolean reconnect_group_if_disconnected(final long group_num, final String group_identifier, "
             + "final boolean hard_reset)", "2"},
            // A group that refused us, asked again (GroupRefusals.retryDue).
            {JAVA + "HelperGroup.java", "public void reconnect(final String chatId)", "1"},
            // An invitation that waited for its friend, sent as the friend comes online.
            {JAVA + "HelperGroup.java", "static void retry_pending_manual_group_invites(", "1"},
            // A friend toxcore lost, added again.
            {JAVA + "HelperFriend.java", "static long ensure_friend_in_tox_core(", "1"},
    };

    /**
     * Our own actions and invitations, which saved at once beside the tox thread's tox_iterate before: the tox thread
     * writes their save at its next pass. A screen no longer waits for the save (its key's derivation, its encryption
     * and two fsyncs; three of them for a group made with members).
     */
    private static final String[][] ASYNC_INSTEAD_OF_AT_ONCE = {
            // Our own action on a screen, which calls toxcore on that thread as well.
            {JAVA + "AirFragment.java",
             "public void onActivityResult(final int requestCode, final int resultCode, @Nullable final Intent data)",
             "1"},
            {JAVA + "ConferenceInfoActivity.java", "protected void onPause()", "1"},
            {JAVA + "FriendListHolder.java", "static void delete_friend_now(final String pubkey)", "1"},
            {JAVA + "FriendListHolder.java",
             "private static void show_row_menu_now(final View v, final FriendList f2, final boolean conversation, "
             + "@Nullable final Runnable select, final List<AirRowActions.InviteGroup> groups)", "4"},
            {JAVA + "ProfileContentFragment.java", "void saveProfileChanges(boolean showToast)", "1"},
            {JAVA + "HelperGeneric.java", "static void set_new_random_nospam_value()", "1"},
            {JAVA + "HelperGroup.java",
             "static String create_new_group_id(final int privacy_state, final String raw_group_name, "
             + "final int success_string_id, final int failure_string_id, final String system_message, "
             + "@Nullable final String founder_password, @Nullable final java.util.function.Consumer<String> "
             + "say_failure)", "2"},
            {JAVA + "HelperGroup.java", "static int invite_friends_to_new_group(", "1"},
            {JAVA + "HelperGroup.java", "static boolean save_group_title_if_changed(", "1"},
            {JAVA + "HelperGroup.java",
             "static boolean invite_friend_to_group(@NonNull String group_identifier, @NonNull String "
             + "friend_public_key, @Nullable final java.util.function.Consumer<String> say_failure)", "1"},
            {JAVA + "MainActivity.java", "static String join_conference_invite(", "2"},
            {JAVA + "MainActivity.java", "static String join_group_invite(", "2"},
            {JAVA + "HelperConference.java", "static void add_conference_wrapper(", "1"},
            {JAVA + "HelperRelay.java", "static void invite_to_all_groups_own_relay(", "1"},
            {JAVA + "HelperRelay.java", "static int invite_to_group_own_relay(", "1"},
            // Reached from a screen or another thread as well as from the tox thread.
            {JAVA + "HelperGroup.java", "static void add_group_wrapper(", "1"},
            {JAVA + "HelperGroup.java", "static boolean finish_public_group_join(", "1"},
            {JAVA + "HelperGroup.java",
             "static boolean join_public_group_by_id(final String group_id, @Nullable final String password, "
             + "final boolean show_toast, @Nullable final java.util.function.Consumer<String> failures, "
             + "@Nullable final java.util.function.BooleanSupplier still_wanted)", "1"},
            // On a thread of its own.
            {JAVA + "HelperFriend.java", "static void add_friend_to_system(", "1"},
            // The demo world of the debug build: your name and status, as saveProfileChanges.
            {DEBUG + "AirDemoWorld.java",
             "private static void setSelf(@Nullable final Context app, final String name, final String status)", "1"},
    };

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
    public void a_stop_asks_the_tox_thread_for_its_save_and_a_start_saves_on_it_before_its_first_tox_iterate()
    {
        final String service = read(JAVA + "TrifaToxService.java");
        // Asked for before the loop is told to stop: the tox thread writes it at its next pass, at the latest at the
        // end of its loop (above), and the stop's own thread writes nothing beside its tox_iterate.
        final String stop = bare(method(service, "void stop_tox_fg(final boolean want_exit)"));
        assertEquals(0, count(stop, AT_ONCE));
        assertEquals(1, count(stop, "HelperGeneric.tox_save_window.now();"));
        assertTrue(at(stop, "HelperGeneric.tox_save_window.now();", 0) < at(stop, "stop_me=true;", 0));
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
        // An interrupt that cut the tox thread's sleep short does not keep the save from its semaphore, and stays.
        final String inLoop = bare(method(generic, "private static void update_savedata_file_wrapper_in_loop()"));
        assertTrue(inLoop.startsWith("privatestaticvoidupdate_savedata_file_wrapper_in_loop(){"
                                     + "finalbooleaninterrupted=Thread.interrupted();"
                                     + "try{update_savedata_file_wrapper();}catch(Throwablet){"));
        assertTrue(inLoop.endsWith("finally{if(interrupted){Thread.currentThread().interrupt();}}"));
        assertEquals("staticvoidupdate_savedata_file_wrapper_soon(){tox_save_window.soon();",
                     bare(method(generic, "static void update_savedata_file_wrapper_soon()")));
    }

    @Test
    public void our_own_action_asks_the_tox_thread_for_its_save_and_writes_nothing_itself()
    {
        // Its callers, on a screen or on another thread, are as they were.
        final String generic = flat(code(read(JAVA + "HelperGeneric.java")));
        // On the tox thread itself it wakes nothing: a wakeup there interrupts that thread (ToxProfileSavesTest).
        assertEquals("staticvoidupdate_savedata_file_wrapper_async(){tox_save_window.now();"
                     + "if(!HelperGroup.on_tox_thread()){TrifaToxService.wakeup_tox_thread();}}",
                     block(generic, "static void update_savedata_file_wrapper_async()"));
        assertEquals("staticbooleanon_tox_thread(){returnThread.currentThread()==TrifaToxService.ToxServiceThread;}",
                     block(flat(code(read(JAVA + "HelperGroup.java"))), "static boolean on_tox_thread()"));
    }

    @Test
    public void what_the_network_repeats_waits_the_window_and_our_own_action_asks_the_tox_thread()
    {
        assertEquals(7, asksOf(SOON_INSTEAD_OF_AT_ONCE, SOON));
        assertEquals(26, asksOf(ASYNC_INSTEAD_OF_AT_ONCE, ASYNC));
    }

    /** Each method listed asks as many times as listed with ask, and saves nothing at once; how many asks in all. */
    private static int asksOf(final String[][] list, final String ask)
    {
        int all = 0;
        for (final String[] site : list)
        {
            final String body = block(flat(code(read(site[0]))), site[1]);
            final int asks = Integer.parseInt(site[2]);
            assertEquals(site[0] + ": " + site[1], asks, count(body, ask));
            assertEquals(site[0] + ": " + site[1], 0, count(body, AT_ONCE));
            all += asks;
        }
        return all;
    }

    @Test
    public void every_save_at_once_is_on_the_tox_thread()
    {
        final Map<String, Integer> listed = new TreeMap<>();
        for (final String[] site : AT_ONCE_ON_THE_TOX_THREAD)
        {
            final int saves = Integer.parseInt(site[2]);
            assertEquals(site[0] + ": " + site[1], saves, count(block(flat(code(read(site[0]))), site[1]), AT_ONCE));
            listed.merge(site[0], saves, Integer::sum);
        }
        // And no other: in each file of the app, its saves at once are those listed.
        int all = 0;
        for (final String file : sources())
        {
            final int saves = count(code(read(file)), AT_ONCE);
            assertEquals(file, (int) listed.getOrDefault(file, 0), saves);
            all += saves;
        }
        assertEquals(10, all);
        // The two of the start come after the queue of the tox thread opened, on its thread.
        final String service = flat(code(read(JAVA + "TrifaToxService.java")));
        final String start = block(service, "void tox_thread_start_fg()");
        final int open = at(start, "ToxServiceThread=newThread(){", 0);
        assertTrue(start.indexOf(AT_ONCE) > at(start, "tox_thread_tasks.open();", open));
        // What the window holds is written by the loop of the tox thread alone (where in it: above).
        for (final String file : sources())
        {
            final String code = flat(code(read(file)));
            final boolean loop = file.equals(JAVA + "TrifaToxService.java");
            assertEquals(file, loop ? 1 : 0, count(code, "update_savedata_file_wrapper_if_due();"));
            assertEquals(file, loop ? 2 : 0, count(code, "update_savedata_file_wrapper_if_waiting();"));
            assertEquals(file, file.equals(JAVA + "HelperGeneric.java") ? 2 : 0,
                         count(code, "update_savedata_file_wrapper_in_loop();"));
        }
    }

    @Test
    public void the_native_save_is_called_by_the_wrapper_and_by_the_opening_of_a_profile_alone()
    {
        // MainActivity.init_tox_with_heal writes a profile that an older key opened under the key of now, as it opens,
        // before its tox thread iterates.
        int all = 0;
        for (final String file : sources())
        {
            final String code = flat(code(read(file)));
            final int calls = count(code, "update_savedata_file(") - count(code, "nativevoidupdate_savedata_file(");
            if (file.endsWith("/HelperGeneric.java"))
            {
                assertEquals(1, count(block(code, "static void update_savedata_file_wrapper()"),
                                      "MainActivity.update_savedata_file("));
            }
            else if (file.endsWith("/MainActivity.java"))
            {
                assertEquals(1, count(block(code, "private static boolean init_tox_with_heal("),
                                      "update_savedata_file("));
            }
            else
            {
                assertEquals(file, 0, calls);
            }
            all += calls;
        }
        assertEquals(2, all);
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

    /** The method or block whose head starts with signature, to its closing brace, in code without white space. */
    private static String block(final String flatCode, final String signature)
    {
        final String head = flat(signature);
        final int start = flatCode.indexOf(head);
        assertTrue(signature, start >= 0);
        assertEquals(signature, -1, flatCode.indexOf(head, start + 1));
        int depth = 0;
        for (int i = flatCode.indexOf('{', start); (i >= 0) && (i < flatCode.length()); i++)
        {
            final char c = flatCode.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if ((c == '}') && (--depth == 0))
            {
                return flatCode.substring(start, i + 1);
            }
        }
        throw new AssertionError(signature + ": no end");
    }

    /** The code without its comments, its strings and characters left empty: what the compiler runs, to count in. */
    private static String code(final String source)
    {
        final StringBuilder out = new StringBuilder(source.length());
        final int n = source.length();
        int i = 0;
        while (i < n)
        {
            final char c = source.charAt(i);
            if (source.startsWith("//", i))
            {
                final int end = source.indexOf('\n', i);
                i = (end < 0) ? n : end;
            }
            else if (source.startsWith("/*", i))
            {
                final int end = source.indexOf("*/", i + 2);
                i = (end < 0) ? n : (end + 2);
                out.append(' ');
            }
            else if ((c == '"') || (c == '\''))
            {
                int j = i + 1;
                while ((j < n) && (source.charAt(j) != c))
                {
                    j += (source.charAt(j) == '\\') ? 2 : 1;
                }
                out.append(c).append(c);
                i = j + 1;
            }
            else
            {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static String flat(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    /** The Java sources of the app, its debug build's included, by their names from the module directory. */
    private static List<String> sources()
    {
        for (final String root : new String[]{"", "app/"})
        {
            if (new File(root + JAVA).isDirectory())
            {
                final List<String> names = new ArrayList<>();
                for (final String set : new String[]{"src/main/java", "src/debug/java"})
                {
                    final Path base = new File(root).getAbsoluteFile().toPath();
                    try (Stream<Path> files = Files.walk(new File(root + set).toPath()))
                    {
                        names.addAll(files.filter(f -> f.toString().endsWith(".java"))
                                          .map(f -> base.relativize(f.toAbsolutePath()).toString().replace('\\', '/'))
                                          .sorted()
                                          .collect(Collectors.toList()));
                    }
                    catch (IOException e)
                    {
                        throw new AssertionError(set, e);
                    }
                }
                assertTrue(names.size() > 500);
                assertTrue(names.contains(DEBUG + "AirDemoWorld.java"));
                return names;
            }
        }
        throw new AssertionError(JAVA + " not found from " + new File("").getAbsolutePath());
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
