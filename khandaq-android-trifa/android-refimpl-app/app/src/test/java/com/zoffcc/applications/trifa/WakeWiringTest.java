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
 * KHANDAQ (NOT-03, docs/WAKE.md section 10): where the app tells WakeService what changed. The service checks only when
 * told (a poke, a call, an address, a start) and at the plan's own times, so a text written without a poke would wait
 * without a wake until something else happened; and the loops of before, which woke by themselves, are gone.
 */
public class WakeWiringTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void every_text_that_begins_to_wait_pokes_the_service_after_its_row_is_written()
    {
        // The queue of texts that cannot go yet (before Tox runs, the parts of a long text).
        final String queue = method(read("AirChatPanel.java"), "static long queueUnsentText(final String friendPublicKey, "
                                                               + "final String text, final long sentTimestamp,\n"
                                                               + "                                final boolean showInList, "
                                                               + "final String captionId)");
        assertTrue(queue.indexOf("WakeService.get().poke();") > queue.indexOf("HelperMessage.insert_into_message_db(m,"));
        // A part sent now: after its row.
        final String part = read("MessageListActivity.java");
        final int row = part.indexOf("long row_id = insert_into_message_db(m, showInList);");
        assertTrue(row >= 0);
        assertTrue(part.indexOf("WakeService.get().poke();", row) > row);
        // The wrapper, where its text could not go: four places, none of them a wake of its own.
        final String generic = read("HelperGeneric.java");
        assertEquals(4, count(generic, "WakeService.get().poke();"));
        assertFalse(generic.contains("friend_call_push_url("));
    }

    @Test
    public void a_link_our_node_a_start_an_address_and_a_removal_reach_the_service()
    {
        final String main = read("MainActivity.java");
        assertEquals("our node's status and a friend's link", 2, count(main, "WakeService.get().poke();"));
        final String service = read("TrifaToxService.java");
        final int started = service.indexOf("is_tox_started = true;");
        assertTrue(started >= 0);
        assertTrue("W9: the schedule starts again with Tox",
                   service.indexOf("WakeService.get().restart();", started) > started);
        final String friend = read("HelperFriend.java");
        assertTrue(method(friend, "static boolean read_wake_address_packet(")
                           .contains("WakeService.get().addressCame(friend_pubkey, changed);"));
        assertTrue(method(friend, "static void delete_friend(final String friend_pubkey)")
                           .contains("WakeService.get().forget(friend_pubkey);"));
        final String waiting = read("CallingWaitingActivity.java");
        final int start = waiting.indexOf("WakeService.get().startCall(waiting_for);");
        final int stop = waiting.indexOf("WakeService.get().stopCall(waiting_for);");
        assertTrue(start >= 0 && stop > start);
        assertTrue("the wait's wakes end however the thread ends", waiting.lastIndexOf("finally", stop) > start);
    }

    @Test
    public void a_file_counts_its_one_wake_as_it_starts_and_the_loops_of_before_are_gone()
    {
        final String friend = read("HelperFriend.java");
        assertTrue(method(friend, "static void wake_for_outgoing_file(")
                           .contains("() -> orma.updateMessage().idEq(message_id).sent_push(1).execute());"));
        assertTrue(read("TrifaToxService.java").contains("HelperFriend.wake_for_outgoing_file(m_resend_ft.tox_friendpubkey,"
                                                         + " m_resend_ft.id,"));
        final String transfer = read("HelperFiletransfer.java");
        assertTrue(transfer.contains("HelperFriend.wake_for_outgoing_file(m.tox_friendpubkey, m.id, m.sent_timestamp);"));
        assertFalse("the row is no longer counted before its wake starts", transfer.contains(".sent_push(1)"));

        final String service = read("TrifaToxService.java");
        assertFalse(service.contains("resend_push_for_v3_messages"));
        assertFalse(service.contains("woken_this_round"));
        assertFalse(service.contains("PUSH_WAKE_BACKOFF_MS"));
        assertFalse(friend.contains("friend_call_push_url_for_due_messages"));
        assertFalse(friend.contains("friend_do_actual_weburl_call"));
        assertFalse(new File(root() + TRIFA + "PushBackoffPolicy.java").exists());
    }

    private static int count(final String text, final String part)
    {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    /** The text of the method that starts with signature, up to its closing brace at class level. */
    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String root()
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        return new File(TRIFA).isDirectory() ? "" : "app/";
    }

    private static String read(final String name)
    {
        try
        {
            return new String(Files.readAllBytes(new File(root() + TRIFA + name).toPath()), StandardCharsets.UTF_8)
                    .replace("\r\n", "\n");
        }
        catch (IOException e)
        {
            throw new AssertionError(name, e);
        }
    }
}
