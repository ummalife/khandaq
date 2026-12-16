package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (power, task 10, P1): the tox loop takes the economy pace in the background, with the screen off or
 * (PWR-01) on the chat list alone, and only while nothing needs it faster; every event that does brings the old
 * cadence back at once.
 */
public class IteratePacerTest
{
    private static final long TOX = 50L;
    private static final long T = 1_000_000L;

    private static IteratePacer.Facts quiet()
    {
        final IteratePacer.Facts f = new IteratePacer.Facts();
        f.toxIntervalMs = TOX;
        return f;
    }

    /** In the background with the screen off, the start's hold over. */
    private static IteratePacer background()
    {
        final IteratePacer pacer = new IteratePacer();
        pacer.setScreenOn(false, 0L);
        pacer.setUiVisible(false, 0L);
        return pacer;
    }

    // ------------------------------------------------------------------ full mode: the loop as it was

    @Test
    public void in_front_with_the_screen_on_it_is_the_loop_as_it_was()
    {
        final IteratePacer pacer = new IteratePacer();
        pacer.setUiVisible(true, 0L);
        pacer.setScreenOn(true, 0L);
        assertEquals(TOX, pacer.sleepMs(quiet(), T));
        assertEquals(IteratePacer.Mode.FULL, pacer.lastMode());

        final IteratePacer.Facts call = quiet();
        call.callActive = true;
        assertEquals(10L, pacer.sleepMs(call, T));
        call.groupAudio = true;
        assertEquals(5L, pacer.sleepMs(call, T));

        final IteratePacer.Facts groups = quiet();
        groups.fastGroups = true;
        assertEquals(20L, pacer.sleepMs(groups, T));
        groups.callActive = true;
        assertEquals("a call goes before the groups", 10L, pacer.sleepMs(groups, T));
    }

    @Test
    public void file_data_that_just_moved_is_iterated_at_five_ms_as_before()
    {
        final IteratePacer pacer = new IteratePacer();
        pacer.setUiVisible(true, 0L);
        final IteratePacer.Facts out = quiet();
        out.sinceOutgoingFileMs = 199L;
        assertEquals(5L, pacer.sleepMs(out, T));
        out.sinceOutgoingFileMs = 200L;
        assertEquals(TOX, pacer.sleepMs(out, T));
        // the outgoing timestamp, once there is one, decides alone, as it did
        out.sinceIncomingFileMs = 10L;
        assertEquals(TOX, pacer.sleepMs(out, T));

        final IteratePacer.Facts in = quiet();
        in.sinceIncomingFileMs = 0L;
        assertEquals(5L, pacer.sleepMs(in, T));
        in.sinceIncomingFileMs = 200L;
        assertEquals(TOX, pacer.sleepMs(in, T));

        final IteratePacer.Facts groups = quiet();
        groups.fastGroups = true;
        groups.sinceOutgoingFileMs = 0L;
        assertEquals("the groups go before the files, as they did", 20L, pacer.sleepMs(groups, T));
    }

    // ------------------------------------------------------------------ economy mode: entering

    @Test
    public void in_the_background_with_nothing_to_do_it_takes_the_economy_pace_with_the_screen_off_and_on()
    {
        final IteratePacer pacer = background();
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T));
        assertEquals(IteratePacer.Mode.ECONOMY, pacer.lastMode());

        pacer.setScreenOn(true, T);
        assertEquals("the screen coming on holds full mode", TOX, pacer.sleepMs(quiet(), T + 29_999L));
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T + IteratePacer.HOLD_MS));
        assertEquals(IteratePacer.Mode.ECONOMY, pacer.lastMode());
    }

    @Test
    public void the_economy_sleep_leaves_room_on_an_onion_path_of_phones_in_economy_mode()
    {
        assertEquals(200L, IteratePacer.ECO_MS);
        // the request passes three relays to the node it is for (ONION_PATH_LENGTH 3), the answer the same three back,
        // and we read it: every one of them may sleep (onion_client.h: ONION_PATH_FIRST_TIMEOUT 4 s)
        final long sleepsOnPath = 3L + 1L + 3L + 1L;
        final long onionPathFirstTimeoutMs = 4_000L;
        assertTrue(sleepsOnPath * IteratePacer.ECO_MS < onionPathFirstTimeoutMs);
    }

    @Test
    public void the_economy_sleep_is_short_enough_for_toxcore_to_acknowledge_a_lone_packet_at_once()
    {
        // PWR-01 (inbox #87): toxcore sends the request that acknowledges what came at once only when it counts more
        // than CRYPTO_PACKET_MIN_RATE packets a second (net_crypto.h, 4.0) over the time between two iterations
        // (net_crypto.c, send_crypto_packets); else that request goes once a second (CRYPTO_SEND_PACKET_INTERVAL)
        final double cryptoPacketMinRate = 4.0;
        final double onePacketBetweenTwoIterations = 1000.0 / IteratePacer.ECO_MS;
        assertTrue("ECO_MS must stay below 250 ms: toxcore acknowledges a packet at once only when it counts more than"
                   + " CRYPTO_PACKET_MIN_RATE (4 packets a second) over the time between two iterations, and one"
                   + " packet in 250 ms is 4.0; else the sender's receipt waits up to a second. ECO_MS is "
                   + IteratePacer.ECO_MS + " ms",
                   (IteratePacer.ECO_MS < 250L) && (onePacketBetweenTwoIterations > cryptoPacketMinRate));
    }

    @Test
    public void in_front_with_the_screen_off_it_is_economy_too()
    {
        final IteratePacer pacer = new IteratePacer();
        pacer.setUiVisible(true, 0L);
        pacer.setScreenOn(false, 0L);
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T));
    }

    @Test
    public void in_front_with_the_screen_on_away_from_the_list_alone_it_never_is()
    {
        final IteratePacer pacer = new IteratePacer();
        pacer.setUiVisible(true, 0L);
        pacer.setScreenOn(true, 0L);
        for (long t = T; t < T + 10 * IteratePacer.HOLD_MS; t += IteratePacer.HOLD_MS)
        {
            assertEquals(TOX, pacer.sleepMs(quiet(), t));
        }
    }

    @Test
    public void the_owners_switch_off_is_the_old_loop_always()
    {
        final IteratePacer pacer = background();
        pacer.setEnabled(false);
        assertEquals(TOX, pacer.sleepMs(quiet(), T));
        assertEquals(IteratePacer.Mode.FULL, pacer.lastMode());
        pacer.setEnabled(true);
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T));
        assertTrue(pacer.describe().startsWith("economy_loop=on mode=ECONOMY sleep_ms=200"));
        pacer.setEnabled(false);
        pacer.sleepMs(quiet(), T);
        assertTrue(pacer.describe().startsWith("economy_loop=off mode=FULL sleep_ms=50"));
    }

    @Test
    public void a_call_keeps_it_off_for_as_long_as_it_lasts()
    {
        final IteratePacer pacer = background();
        final IteratePacer.Facts call = quiet();
        call.callActive = true;
        assertEquals(10L, pacer.sleepMs(call, T));
        assertEquals(10L, pacer.sleepMs(call, T + 3_600_000L));
        final IteratePacer.Facts group = quiet();
        group.groupAudio = true;
        group.callActive = true;
        assertEquals(5L, pacer.sleepMs(group, T));
        final IteratePacer.Facts groupOnly = quiet();
        groupOnly.groupAudio = true;
        assertEquals("group audio alone is not economy", TOX, pacer.sleepMs(groupOnly, T));
    }

    @Test
    public void file_data_either_way_in_the_last_thirty_seconds_keeps_it_off()
    {
        final IteratePacer pacer = background();
        final IteratePacer.Facts out = quiet();
        out.sinceOutgoingFileMs = IteratePacer.HOLD_MS - 1L;
        assertEquals(TOX, pacer.sleepMs(out, T));
        out.sinceOutgoingFileMs = IteratePacer.HOLD_MS;
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(out, T));

        final IteratePacer.Facts in = quiet();
        in.sinceIncomingFileMs = IteratePacer.HOLD_MS - 1L;
        assertEquals(TOX, pacer.sleepMs(in, T));
        // an old outgoing one does not hide a recent incoming one
        in.sinceOutgoingFileMs = 10L * IteratePacer.HOLD_MS;
        assertEquals(TOX, pacer.sleepMs(in, T));
        in.sinceIncomingFileMs = IteratePacer.HOLD_MS;
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(in, T));
    }

    @Test
    public void a_group_file_of_ours_that_goes_keeps_it_off_as_a_friends_file_does_but_without_the_burst()
    {
        final IteratePacer pacer = background();
        final IteratePacer.Facts group = quiet();
        group.sinceGroupFileSentMs = IteratePacer.HOLD_MS - 1L;
        assertEquals(TOX, pacer.sleepMs(group, T));
        group.sinceGroupFileSentMs = IteratePacer.HOLD_MS;
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(group, T));

        final IteratePacer.Facts sent = quiet();
        sent.sinceGroupFileSentMs = 0L;
        assertEquals("on the calm list too", TOX, onTheList().sleepMs(sent, T));

        final IteratePacer front = new IteratePacer();
        front.setUiVisible(true, 0L);
        assertEquals("its packets go from their own thread: no burst of 5 ms", TOX, front.sleepMs(sent, T));
        sent.sinceIncomingFileMs = 0L;
        assertEquals("a file that comes keeps its burst after one went to a group", 5L, front.sleepMs(sent, T));
    }

    @Test
    public void something_of_ours_still_on_its_way_keeps_it_off()
    {
        final IteratePacer pacer = background();
        final IteratePacer.Facts sending = quiet();
        sending.sending = true;
        assertEquals(TOX, pacer.sleepMs(sending, T));
        assertEquals(IteratePacer.Mode.FULL, pacer.lastMode());
    }

    @Test
    public void a_group_connecting_does_not_keep_it_off_but_gets_its_twenty_ms_in_full_mode()
    {
        final IteratePacer pacer = background();
        final IteratePacer.Facts groups = quiet();
        groups.fastGroups = true;
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(groups, T));
        pacer.wake(IteratePacer.Wake.NETWORK, T);
        assertEquals(20L, pacer.sleepMs(groups, T));
    }

    // ------------------------------------------------------------------ economy mode: the chat list alone (PWR-01)

    /** In front with the screen on and the chat list alone on it, the holds of coming there over. */
    private static IteratePacer onTheList()
    {
        final IteratePacer pacer = new IteratePacer();
        pacer.setUiVisible(true, 0L);
        pacer.setScreenOn(true, 0L);
        pacer.setOnlyTheList(true, 0L);
        return pacer;
    }

    @Test
    public void the_chat_list_alone_on_the_screen_takes_the_economy_pace_once_nothing_holds()
    {
        final IteratePacer pacer = new IteratePacer();
        pacer.setUiVisible(true, T);
        pacer.setScreenOn(true, T);
        pacer.setOnlyTheList(true, T);
        assertEquals("coming to the list holds full mode", TOX, pacer.sleepMs(quiet(), T + IteratePacer.HOLD_MS - 1L));
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T + IteratePacer.HOLD_MS));
        assertEquals(IteratePacer.Mode.ECONOMY, pacer.lastMode());
        assertTrue(pacer.describe().contains(" only_the_list=true ui_visible=true screen_on=true"));
    }

    @Test
    public void an_open_chat_or_any_other_screen_is_full_mode_at_once_and_for_as_long_as_it_is_open()
    {
        final IteratePacer pacer = onTheList();
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T));
        pacer.setOnlyTheList(false, T);
        for (long t = T; t < T + 10 * IteratePacer.HOLD_MS; t += IteratePacer.HOLD_MS)
        {
            assertEquals(TOX, pacer.sleepMs(quiet(), t));
            assertEquals(IteratePacer.Mode.FULL, pacer.lastMode());
        }
    }

    @Test
    public void back_on_the_list_from_a_chat_holds_full_mode_half_a_minute()
    {
        final IteratePacer pacer = onTheList();
        pacer.setOnlyTheList(false, T);
        pacer.setOnlyTheList(true, T + 60_000L);
        assertEquals(TOX, pacer.sleepMs(quiet(), T + 60_000L));
        assertEquals(TOX, pacer.sleepMs(quiet(), T + 60_000L + IteratePacer.HOLD_MS - 1L));
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T + 60_000L + IteratePacer.HOLD_MS));
        // told again that it is alone, it does not hold again
        pacer.setOnlyTheList(true, T + 200_000L);
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T + 200_000L));
    }

    @Test
    public void on_the_list_what_keeps_the_background_at_full_speed_keeps_the_list_too()
    {
        final IteratePacer pacer = onTheList();
        final IteratePacer.Facts call = quiet();
        call.callActive = true;
        assertEquals(10L, pacer.sleepMs(call, T));
        final IteratePacer.Facts sending = quiet();
        sending.sending = true;
        assertEquals(TOX, pacer.sleepMs(sending, T));
        final IteratePacer.Facts file = quiet();
        file.sinceIncomingFileMs = IteratePacer.HOLD_MS - 1L;
        assertEquals(TOX, pacer.sleepMs(file, T));
        final IteratePacer.Facts written = quiet();
        written.messagesWritten = true;
        assertEquals("a text that came holds the full mode", TOX, pacer.sleepMs(written, T));
        assertEquals(TOX, pacer.sleepMs(quiet(), T + IteratePacer.HOLD_MS - 1L));
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T + IteratePacer.HOLD_MS));
        pacer.wake(IteratePacer.Wake.USER, T + IteratePacer.HOLD_MS);
        assertEquals(TOX, pacer.sleepMs(quiet(), T + IteratePacer.HOLD_MS));
        pacer.setEnabled(false);
        assertEquals("the owner's switch", TOX, pacer.sleepMs(quiet(), T + 10 * IteratePacer.HOLD_MS));
    }

    @Test
    public void the_list_in_the_background_is_no_list_on_the_screen()
    {
        // the app goes to the background from the list: the economy mode as before, and back on the list a hold
        final IteratePacer pacer = onTheList();
        pacer.setUiVisible(false, T);
        pacer.setOnlyTheList(false, T);
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T));
        pacer.setUiVisible(true, T + 1_000L);
        pacer.setOnlyTheList(true, T + 1_000L);
        assertEquals(TOX, pacer.sleepMs(quiet(), T + 1_000L + IteratePacer.HOLD_MS - 1L));
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T + 1_000L + IteratePacer.HOLD_MS));
    }

    // ------------------------------------------------------------------ economy mode: leaving

    @Test
    public void a_push_holds_full_mode_a_minute_and_the_other_wakes_half_a_minute()
    {
        for (final IteratePacer.Wake why : IteratePacer.Wake.values())
        {
            final IteratePacer pacer = background();
            assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T));
            pacer.wake(why, T);
            final long hold = (why == IteratePacer.Wake.PUSH) ? IteratePacer.PUSH_HOLD_MS : IteratePacer.HOLD_MS;
            assertEquals(why.name(), TOX, pacer.sleepMs(quiet(), T));
            assertEquals(why.name(), TOX, pacer.sleepMs(quiet(), T + hold - 1L));
            assertEquals(why.name(), IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T + hold));
        }
        assertEquals(60_000L, IteratePacer.PUSH_HOLD_MS);
        assertEquals(30_000L, IteratePacer.HOLD_MS);
    }

    @Test
    public void a_message_file_offer_or_receipt_written_holds_full_mode_from_that_tick()
    {
        final IteratePacer pacer = background();
        final IteratePacer.Facts written = quiet();
        written.messagesWritten = true;
        assertEquals(TOX, pacer.sleepMs(written, T));
        assertEquals(TOX, pacer.sleepMs(quiet(), T + IteratePacer.HOLD_MS - 1L));
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T + IteratePacer.HOLD_MS));
    }

    @Test
    public void a_text_from_a_friend_holds_full_mode_from_the_tick_that_reads_it()
    {
        // PWR-01 (inbox #87): its receipt goes out at the next tick, not one economy sleep later; the Message table is
        // written on another thread and would hold full mode only from a later tick
        final IteratePacer pacer = background();
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T));
        pacer.wake(IteratePacer.Wake.MESSAGE, T);
        assertEquals(TOX, pacer.sleepMs(quiet(), T));
        assertEquals(IteratePacer.Mode.FULL, pacer.lastMode());
        assertEquals(TOX, pacer.sleepMs(quiet(), T + IteratePacer.HOLD_MS - 1L));
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T + IteratePacer.HOLD_MS));
    }

    @Test
    public void a_group_message_holds_full_mode_only_in_a_private_group_addressed_to_us_or_replying_to_us()
    {
        assertFalse("any other message of a public group", IteratePacer.groupMessageHolds(false, false, false));
        assertTrue("a private group", IteratePacer.groupMessageHolds(true, false, false));
        assertTrue("a mention or a private message to us", IteratePacer.groupMessageHolds(false, true, false));
        assertTrue("a reply to our message", IteratePacer.groupMessageHolds(false, false, true));
        assertTrue(IteratePacer.groupMessageHolds(true, true, true));

        final IteratePacer pacer = background();
        pacer.wake(IteratePacer.Wake.GROUP_MESSAGE, T);
        assertEquals(TOX, pacer.sleepMs(quiet(), T + IteratePacer.HOLD_MS - 1L));
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T + IteratePacer.HOLD_MS));
    }

    @Test
    public void coming_to_the_front_holds_full_mode_and_going_away_does_not()
    {
        final IteratePacer pacer = background();
        pacer.setUiVisible(true, T);
        pacer.setScreenOn(false, T);
        assertEquals(TOX, pacer.sleepMs(quiet(), T + IteratePacer.HOLD_MS - 1L));
        pacer.setUiVisible(false, T + IteratePacer.HOLD_MS);
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T + IteratePacer.HOLD_MS));
    }

    @Test
    public void the_screen_going_off_does_not_hold()
    {
        final IteratePacer pacer = background();
        pacer.setScreenOn(false, T);
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T));
    }

    @Test
    public void a_shorter_hold_does_not_cut_a_longer_one()
    {
        final IteratePacer pacer = background();
        pacer.wake(IteratePacer.Wake.PUSH, T);
        pacer.wake(IteratePacer.Wake.NETWORK, T + 1_000L);
        assertEquals(TOX, pacer.sleepMs(quiet(), T + IteratePacer.PUSH_HOLD_MS - 1L));
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T + IteratePacer.PUSH_HOLD_MS));
    }

    @Test
    public void it_starts_with_the_screen_on_and_in_the_background()
    {
        final IteratePacer pacer = new IteratePacer();
        assertEquals(IteratePacer.ECO_MS, pacer.sleepMs(quiet(), T));
        assertTrue(pacer.describe().endsWith("ui_visible=false screen_on=true"));
    }
}
