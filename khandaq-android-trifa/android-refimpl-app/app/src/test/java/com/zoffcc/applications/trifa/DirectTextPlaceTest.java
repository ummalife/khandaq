package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Message;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (16.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3): a photo of the desktop came to an Android phone, then its
 * caption, a text whose msgV3 trailer says the whole second its author's client sent it in. The log read the text at
 * the start of that second, before the photo that had come within it, so the caption stood over its photo, a text of
 * its own. The cases of OwnCaptionOrderTests on iOS for the person's side: a text that came live stands where it came,
 * a late one at the second it says, and the bubble of each says the time it said before. A part of a long text that
 * came past its window stands after a part of its second that stands where it came, by what the phone keeps in memory
 * of the parts that came, never by a read of the log.
 *
 * <p>The rows are stored as the phone stores them: a text of the person as HelperGeneric.receive_incoming_message does,
 * a file of theirs as MainActivity.android_tox_callback_file_recv_cb_method does, a text of ours with the sent time the
 * send gave it. The log is read as MessageListFragment.get_messages reads it: by sent time, then each at its place.
 */
public class DirectTextPlaceTest
{
    private static final String PERSON = "D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4DDDD0016";
    private static final String OTHER = "E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5EEEE0017";
    /** A whole second, and its start in ms. */
    private static final long S = 1_765_000_000L;
    private static final long MS = S * 1000L;
    /** KHANDAQ (version 11): how long the link had stood in the tester's report. */
    private static final long STOOD = 5L * 60_000L;
    /** The tail of our own key, and of the person's (MessageReplyHelper.pubkeyTail). */
    private static final String OUR_TAIL = "0A0B0C0D";
    private static final String PERSON_TAIL = "DDDD0016";

    /** What this run of the app keeps of the texts that came (DirectTextPlace.INCOMING). */
    private DirectTextPlace incoming = new DirectTextPlace();
    private final List<Message> stored = new ArrayList<>();

    @Test
    public void his_caption_in_the_second_of_his_photo_stands_under_it()
    {
        final Message photo = hisFile(MS + 400L);
        final Message caption = hisText("Dates from Medina", S, MS + 600L);

        assertEquals(Arrays.asList(photo, caption), log());
        assertTrue("it stands where it came", DirectTextPlace.standsWhereItCame(caption));
        assertEquals("its bubble says the second it said", MS, MessageClock.shownMs(caption));
    }

    @Test
    public void his_caption_that_crosses_into_the_next_second_stands_under_his_photo()
    {
        // main, 16.12.2026: a photo at 12:00:00.9 and its caption at 12:00:01.1, saying 12:00:00.
        final Message photo = hisFile(MS + 850L);
        final Message caption = hisText("Dates from Medina", S, MS + 1100L);

        assertEquals(Arrays.asList(photo, caption), log());
        assertEquals("its row says its second", MS, caption.sent_timestamp);
        assertEquals("its bubble says the second it said", MS, MessageClock.shownMs(caption));
    }

    @Test
    public void a_late_text_stands_at_the_second_it_says()
    {
        // #H5, unchanged: held on the way, it came past its window and stands before a photo that came before it.
        final Message photo = hisFile(MS + 300L);
        final Message late = hisText("Held on the way", S - 5L, MS + 500L);

        assertEquals(Arrays.asList(late, photo), log());
        assertFalse(DirectTextPlace.standsWhereItCame(late));
        assertEquals((S - 5L) * 1000L, DirectTextPlace.placeMs(late));
        assertEquals((S - 5L) * 1000L, MessageClock.shownMs(late));
    }

    @Test
    public void a_text_from_while_he_was_away_stands_among_the_texts_of_then()
    {
        final long anHourAgo = S - 3600L;
        final Message before = ourText("Before his", anHourAgo * 1000L - 60_000L);
        final Message after = ourText("After his", anHourAgo * 1000L + 60_000L);
        final Message now = ourText("Now", MS);
        final Message away = hisText("Written while away", anHourAgo, MS + 200L);

        assertEquals(Arrays.asList(before, away, after, now), log());
        assertEquals(anHourAgo * 1000L, DirectTextPlace.placeMs(away));
    }

    @Test
    public void the_parts_of_his_long_text_stay_in_order_across_the_window()
    {
        // The first part came live, a photo of his after it, the next part of the same second past the window.
        final Message first = hisText("Part one", S, MS + 700L);
        final Message photo = hisFile(MS + 1500L);
        final Message second = hisText("Part two", S, MS + 2050L);

        assertFalse("the second part came past the window", DirectTextPlace.cameLive(S, second.rcvd_timestamp));
        assertTrue("it stands after the part that came live", DirectTextPlace.standsWhereItCame(second));
        assertEquals(Arrays.asList(first, photo, second), log());
    }

    @Test
    public void a_part_stands_after_the_part_before_it_for_ten_seconds()
    {
        // Each part counts from the part of its second before it that stands where it came, so the parts of a long
        // text that came slowly stay in order.
        final Message first = hisText("Part one", S, MS + 700L);
        final Message second = hisText("Part two", S, MS + 700L + DirectTextPlace.PART_WINDOW_MS);
        final Message third = hisText("Part three", S, second.rcvd_timestamp + 8_000L);
        final Message fourth = hisText("Part four", S, third.rcvd_timestamp + DirectTextPlace.PART_WINDOW_MS + 1L);

        assertTrue(DirectTextPlace.standsWhereItCame(first));
        assertTrue("ten seconds after the part before it", DirectTextPlace.standsWhereItCame(second));
        assertTrue("8 s after the part before it, 18 s after the first", DirectTextPlace.standsWhereItCame(third));
        assertFalse("past ten seconds it is late", DirectTextPlace.standsWhereItCame(fourth));
        assertEquals(Arrays.asList(fourth, first, second, third), log());
    }

    @Test
    public void a_part_after_a_late_part_of_its_second_is_late_too()
    {
        final Message first = hisText("Part one", S, MS + 2500L);
        final Message second = hisText("Part two", S, MS + 2600L);

        assertFalse(DirectTextPlace.standsWhereItCame(first));
        assertFalse(DirectTextPlace.standsWhereItCame(second));
        assertEquals(Arrays.asList(first, second), log());
    }

    @Test
    public void a_live_part_counts_for_its_own_second_and_person_only()
    {
        hisText("Live", S, MS + 500L);
        final Message otherSecond = hisText("Of the second before", S - 1L, MS + 1500L);
        final Message otherPerson = store(row(OTHER, "Of another person", S, MS + 2500L), S);

        assertFalse(DirectTextPlace.standsWhereItCame(otherSecond));
        assertFalse(DirectTextPlace.standsWhereItCame(otherPerson));
        // A key in another case is the same person.
        final Message lower = store(row(PERSON.toLowerCase(java.util.Locale.ROOT), "Part two", S, MS + 2600L), S);
        assertTrue(DirectTextPlace.standsWhereItCame(lower));
    }

    @Test
    public void after_a_restart_a_part_past_its_window_stands_at_its_second()
    {
        // What the app keeps of the parts that came is in memory: a restart between the parts forgets the first.
        final Message first = hisText("Part one", S, MS + 700L);
        incoming = new DirectTextPlace();
        final Message second = hisText("Part two", S, MS + 2050L);

        assertTrue(DirectTextPlace.standsWhereItCame(first));
        assertFalse(DirectTextPlace.standsWhereItCame(second));
        assertEquals(Arrays.asList(second, first), log());
    }

    @Test
    public void where_a_text_stands_by_when_it_came()
    {
        // The numbers of testWhereATextStandsByWhenItCame (OwnCaptionOrderTests, iOS), in ms, with no part before.
        check(MS + 400L, S, MS + 400L, "in its second");
        check(MS + 1100L, S, MS + 1100L, "in the next second");
        check(MS + 2000L, S, MS + 2000L, "at the end of the window");
        check(MS + 2010L, S, MS, "just past the window");
        check(MS + 3_600_000L, S, MS, "an hour late");
        check(MS - 30_000L, S, MS - 30_000L, "an author's clock ahead");
        check(MS + 400L, 0L, MS + 400L, "no second said");
    }

    @Test
    public void his_text_from_a_clock_ahead_of_ours_stands_where_it_came()
    {
        final Message text = hisText("From a clock ahead", S + 30L, MS);
        final Message photo = hisFile(MS + 500L);

        assertEquals(Arrays.asList(text, photo), log());
        assertEquals("its bubble says when it came, as before", MS, MessageClock.shownMs(text));
    }

    @Test
    public void only_a_text_of_a_person_that_came_live_is_marked()
    {
        final Message ours = ourText("Ours", MS + 100L);
        final Message file = hisFile(MS + 200L);
        final Message noSecond = hisText("No second", 0L, MS + 300L);
        final Message late = hisText("Late", S - 10L, MS + 400L);
        final Message live = hisText("Live", S, MS + 500L);

        assertFalse(DirectTextPlace.standsWhereItCame(ours));
        assertFalse(DirectTextPlace.standsWhereItCame(file));
        assertFalse(DirectTextPlace.standsWhereItCame(noSecond));
        assertFalse(DirectTextPlace.standsWhereItCame(late));
        assertTrue(DirectTextPlace.standsWhereItCame(live));
        assertEquals(MS + 300L, DirectTextPlace.placeMs(noSecond));
        assertFalse(DirectTextPlace.holdsATextWhereItCame(Arrays.asList(ours, file, noSecond, late)));
        assertTrue(DirectTextPlace.holdsATextWhereItCame(Arrays.asList(late, live)));
        assertFalse(DirectTextPlace.holdsATextWhereItCame(null));
    }

    @Test
    public void rows_stored_before_stay_where_they_stood()
    {
        // No migration: a caption stored before the rule has no mark and stays over its photo, and a log of such rows
        // is the read itself.
        final Message photo = hisFile(MS + 400L);
        final Message caption = hisText("Dates from Medina", S, MS + 600L);
        caption.rcvd_timestamp_ms = 0L;
        final List<Message> read = read();
        assertSame(read, DirectTextPlace.inLogOrder(read));
        assertEquals(Arrays.asList(caption, photo), read);

        // A row a backup restored (AndroidBackupImport) says the one time of its line, in Saved its rcvd in seconds.
        final Message restored = restored(MS + 100L, MS + 100L);
        final Message restoredInSaved = restored(MS + 200L, (MS + 200L) / 1000L);
        assertEquals(MS + 100L, DirectTextPlace.placeMs(restored));
        assertEquals(MS + 200L, DirectTextPlace.placeMs(restoredInSaved));
    }

    @Test
    public void rows_of_one_place_keep_the_order_of_the_read()
    {
        final Message caption = hisText("Dates from Medina", S, MS + 600L);
        final Message ours = ourText("Same moment", MS + 600L);
        final Message other = ourText("Other", MS + 600L);
        other.sent_timestamp_ms = 1L;

        // Two rows of one moment keep the order the read gave them; a later extra ms stands after them.
        final List<Message> read = new ArrayList<>(Arrays.asList(other, ours, caption));
        assertEquals(Arrays.asList(ours, caption, other), DirectTextPlace.inLogOrder(read));
        final List<Message> turned = new ArrayList<>(Arrays.asList(caption, ours, other));
        assertEquals(Arrays.asList(caption, ours, other), DirectTextPlace.inLogOrder(turned));
    }

    @Test
    public void the_chat_stores_and_reads_its_rows_at_their_places() throws Exception
    {
        // The text of a person is placed once its row says its times and before it is stored, by what the app keeps
        // in memory: the class reads nothing from the database.
        final String helper = code("HelperGeneric.java");
        final String receive = body(helper, "static void receive_incoming_message(");
        final int said = receive.indexOf("m.sent_timestamp = message_timestamp * 1000;");
        // KHANDAQ (version 11): with how long the person's link had stood, and where the message it quotes stands.
        final int link = receive.indexOf(
                "final long link_ms = HelperFiletransfer.friend_online_for_ms(m.tox_friendpubkey);");
        final int placed = receive.indexOf(
                "DirectTextPlace.INCOMING.place(m, message_timestamp, link_ms, () -> HelperReply.quotedPlaceMs(m));");
        assertTrue(said >= 0);
        assertTrue(link > said);
        assertTrue(placed > link);
        assertTrue(placed > receive.indexOf("m.rcvd_timestamp = System.currentTimeMillis();"));
        assertTrue(placed < receive.indexOf("insert_into_message_db(m", said));
        final String place = code("DirectTextPlace.java");
        assertFalse(place.contains("orma"));
        assertFalse(place.contains("selectFrom"));
        // The message a reply quotes is looked for only for a text that opens with a head, among the last rows of the
        // chat alone.
        final String quoted = body(code("HelperReply.java"), "static long quotedPlaceMs(");
        assertTrue(quoted.contains("MessageReplyHelper.headTimeMs(m.text) <= 0L"));
        assertTrue(quoted.contains(".orderByIdDesc().limit(QUOTED_PLACE_ROWS)"));
        // The log is read in the order of places, and a row given while it is read is kept at its place.
        final String messages = body(code("MessageListFragment.java"),
                                     "private List<com.zoffcc.applications.sorm.Message> get_messages()");
        assertTrue(messages.contains("ml = DirectTextPlace.inLogOrder(ml);"));
        final String after = body(code("MessagelistAdapter.java"),
                                  "private static boolean sent_after(final Message one, final Message other)");
        assertTrue(after.contains("DirectTextPlace.LOG_ORDER.compare(one, other) > 0"));
    }

    @Test
    public void a_text_on_a_link_that_stood_stands_where_it_came_whatever_its_clock_says()
    {
        // KHANDAQ (version 11, a tester's report): the person's clock runs a minute behind ours, on a link that had
        // stood for 5 min. Their reply came a minute after the second it says, past the window, and stood over the
        // texts written before it, dated a minute back.
        final Message first = ourText("Written before", MS - 50_000L);
        final Message quoted = ourText("On top", MS - 3_000L);
        final Message reply = onLink("Haha", S - 60L, MS + 400L, STOOD);

        assertEquals(Arrays.asList(first, quoted, reply), log());
        assertTrue(DirectTextPlace.standsWhereItCame(reply));
        assertEquals("its row keeps its second", (S - 60L) * 1000L, reply.sent_timestamp);
        assertEquals("dated 2 s before it came", MS + 400L - DirectTextPlace.LIVE_WINDOW_MS,
                     MessageClock.shownMs(reply));
    }

    @Test
    public void the_link_counts_once_it_has_stood_a_minute()
    {
        assertFalse("just short of a minute", DirectTextPlace.standsWhereItCame(
                onLink("Short of a minute", S - 60L, MS, DirectTextPlace.LINK_STOOD_MS - 1L)));
        assertTrue("a minute", DirectTextPlace.standsWhereItCame(
                onLink("A minute", S - 61L, MS + 1L, DirectTextPlace.LINK_STOOD_MS)));
        assertFalse("a link not known counts for nothing", DirectTextPlace.standsWhereItCame(
                onLink("Not known", S - 62L, MS + 2L, -1L)));
    }

    @Test
    public void a_text_that_waited_stands_at_its_second_in_the_first_minute_of_the_link()
    {
        // What waited on the person's device goes in the first moments of the link, and was written then.
        final Message now = ourText("Now", MS);
        final Message waited = onLink("Written an hour ago", S - 3600L, MS + 300L, 3_000L);

        assertFalse(DirectTextPlace.standsWhereItCame(waited));
        assertEquals(Arrays.asList(waited, now), log());
        assertEquals("dated by its second", (S - 3600L) * 1000L, MessageClock.shownMs(waited));
    }

    @Test
    public void a_reply_in_the_first_minute_of_the_link_never_stands_over_what_it_quotes()
    {
        // Version 11, rule 5: the link came up 10 s before, the person's clock runs a minute behind ours, and the reply
        // quotes our text, which stands 30 s before it came.
        final Message quoted = ourText("On top", MS - 30_000L);
        final Message reply = onLink(reply(OUR_TAIL, MS - 30_000L, "On top", "Haha"), S - 60L, MS, 10_000L);

        assertTrue(DirectTextPlace.standsWhereItCame(reply));
        assertEquals(Arrays.asList(quoted, reply), log());
        assertEquals("dated as a text that came live", MS - DirectTextPlace.LIVE_WINDOW_MS,
                     MessageClock.shownMs(reply));
    }

    @Test
    public void a_reply_to_a_message_before_its_second_stays_at_its_second()
    {
        final Message quoted = ourText("Long ago", MS - 7_200_000L);
        final Message now = ourText("Now", MS - 1_000L);
        final Message reply = onLink(reply(OUR_TAIL, MS - 7_200_000L, "Long ago", "Answer"), S - 3600L, MS, 10_000L);

        assertFalse(DirectTextPlace.standsWhereItCame(reply));
        assertEquals(Arrays.asList(quoted, reply, now), log());
    }

    @Test
    public void the_place_of_a_quoted_message_is_read_off_the_rows_as_the_chat_finds_it()
    {
        final Message ours = ourText("On top", MS - 30_000L);
        final Message live = onLink("Live words", S - 20L, MS - 20_000L + 300L, STOOD);
        final List<Message> rows = new ArrayList<>(stored);

        assertEquals("by the time of its head", MS - 30_000L, DirectTextPlace.quotedPlaceMs(
                row(PERSON, reply(OUR_TAIL, MS - 30_000L, "On top", "One"), S, MS), rows, OUR_TAIL));
        assertEquals("by its words, the head a minute away", MS - 30_000L, DirectTextPlace.quotedPlaceMs(
                row(PERSON, reply(OUR_TAIL, MS - 90_000L, "On top", "Two"), S, MS), rows, OUR_TAIL));
        assertEquals("a text of the person where it came", live.rcvd_timestamp, DirectTextPlace.quotedPlaceMs(
                row(PERSON, reply(PERSON_TAIL, (S - 20L) * 1000L, "Live words", "Three"), S, MS), rows, OUR_TAIL));
        assertEquals("no head", 0L, DirectTextPlace.quotedPlaceMs(row(PERSON, "Four", S, MS), rows, OUR_TAIL));
        assertEquals("nothing here", 0L, DirectTextPlace.quotedPlaceMs(
                row(PERSON, reply(OUR_TAIL, MS - 600_000L, "Not here", "Five"), S, MS), rows, OUR_TAIL));
        assertEquals("no rows", 0L, DirectTextPlace.quotedPlaceMs(
                row(PERSON, reply(OUR_TAIL, MS - 30_000L, "On top", "Six"), S, MS), new ArrayList<>(), OUR_TAIL));
        assertEquals(MS - 30_000L, ours.sent_timestamp);
    }

    @Test
    public void a_text_that_stands_where_it_came_is_dated_within_the_window_before_it_came()
    {
        // Version 11, 2.4, 2: by the second it says, never more than 2 s before it came, nor after it.
        final Message inWindow = onLink("In its window", S, MS + 1_500L, STOOD);
        // A part of its second that came past the window stands after it (2.4.3, 3), and is dated so too.
        final Message part = store(row(PERSON, "And a part of it", S, MS + 5_000L), S);
        final Message behind = onLink("A clock behind", S - 120L, MS + 2_500L, STOOD);
        final Message ahead = onLink("A clock ahead", S + 120L, MS + 3_500L, STOOD);

        assertEquals(MS, MessageClock.shownMs(inWindow));
        assertTrue(DirectTextPlace.standsWhereItCame(part));
        assertEquals(MS + 3_000L, MessageClock.shownMs(part));
        assertEquals(MS + 500L, MessageClock.shownMs(behind));
        assertEquals(MS + 3_500L, MessageClock.shownMs(ahead));
        // A row a screen shows as ours, as in Saved Messages, by its own time as before.
        assertEquals((S - 120L) * 1000L, MessageClock.shownMs(true, behind));
    }

    // ---- helpers ----

    private void check(final long arrivedMs, final long sentSec, final long placeMs, final String why)
    {
        final Message m = row(PERSON, "Words", sentSec, arrivedMs);
        new DirectTextPlace().place(m, sentSec);
        assertEquals(why, placeMs, DirectTextPlace.placeMs(m));
        // The bubble says what it said before the rule: the second it says, never later than it came.
        assertEquals(why, (sentSec > 0L) ? Math.min(sentSec * 1000L, arrivedMs) : arrivedMs, MessageClock.shownMs(m));
    }

    /** A text of the person as receive_incoming_message stores it, placed by what this run of the app keeps. */
    private Message hisText(final String words, final long sentSec, final long arrivedMs)
    {
        return store(row(PERSON, words, sentSec, arrivedMs), sentSec);
    }

    private static Message row(final String person, final String words, final long sentSec, final long arrivedMs)
    {
        final Message m = row(person, 0, TRIFA_MSG_TYPE_TEXT.value);
        m.rcvd_timestamp = arrivedMs;
        m.rcvd_timestamp_ms = 0;
        m.sent_timestamp = (sentSec > 0L) ? sentSec * 1000L : arrivedMs;
        m.sent_timestamp_ms = 0;
        m.text = words;
        return m;
    }

    private Message store(final Message m, final long sentSec)
    {
        incoming.place(m, sentSec);
        m.id = stored.size() + 1;
        stored.add(m);
        return m;
    }

    /**
     * A text of the person as receive_incoming_message stores it, on a link that had stood for linkMs (-1: not known),
     * placed by what this run of the app keeps; the message it quotes is looked for among the rows stored before it.
     */
    private Message onLink(final String words, final long sentSec, final long arrivedMs, final long linkMs)
    {
        final Message m = row(PERSON, words, sentSec, arrivedMs);
        final List<Message> before = new ArrayList<>(stored);
        incoming.place(m, sentSec, linkMs, () -> DirectTextPlace.quotedPlaceMs(m, before, OUR_TAIL));
        m.id = stored.size() + 1;
        stored.add(m);
        return m;
    }

    /** The words of a reply as a client writes them: the head that names the quoted message, then its own. */
    private static String reply(final String tail, final long headMs, final String quoted, final String words)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.senderPubkeyTail = tail;
        meta.sortTimestampMs = headMs;
        meta.senderName = "Self";
        meta.previewText = quoted;
        return MessageReplyHelper.encode(meta, words);
    }

    /** A file of the person as the file callback stores it, at the moment it came. */
    private Message hisFile(final long arrivedMs)
    {
        final Message m = row(PERSON, 0, TRIFA_MSG_FILE.value);
        m.rcvd_timestamp = arrivedMs;
        m.sent_timestamp = arrivedMs;
        m.text = "dates.jpg\n6266 bytes";
        m.id = stored.size() + 1;
        stored.add(m);
        return m;
    }

    /** A text of ours, at the sent time the send gave it, not received yet. */
    private Message ourText(final String words, final long sentMs)
    {
        final Message m = row(PERSON, 1, TRIFA_MSG_TYPE_TEXT.value);
        m.sent_timestamp = sentMs;
        m.text = words;
        m.id = stored.size() + 1;
        stored.add(m);
        return m;
    }

    /** A text of the person a backup restored: AndroidBackupImport's times. */
    private static Message restored(final long t, final long rcvd)
    {
        final Message m = row(PERSON, 0, TRIFA_MSG_TYPE_TEXT.value);
        m.sent_timestamp = t;
        m.sent_timestamp_ms = t;
        m.rcvd_timestamp = rcvd;
        m.rcvd_timestamp_ms = t;
        m.text = "Restored";
        return m;
    }

    private static Message row(final String person, final int direction, final int type)
    {
        final Message m = new Message();
        m.tox_friendpubkey = person;
        m.direction = direction;
        m.TRIFA_MESSAGE_TYPE = type;
        return m;
    }

    /** The rows as the database gives them to get_messages: by sent time, its extra ms, then as they were stored. */
    private List<Message> read()
    {
        final List<Message> rows = new ArrayList<>(stored);
        Collections.sort(rows, Comparator.<Message>comparingLong(m -> m.sent_timestamp)
                .thenComparingLong(m -> m.sent_timestamp_ms).thenComparingLong(m -> m.id));
        return rows;
    }

    /** The log as the chat shows it (get_messages). */
    private List<Message> log()
    {
        return DirectTextPlace.inLogOrder(read());
    }

    private static String code(final String name) throws java.io.IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final java.io.File file = new java.io.File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return AntispamOnRequestTest.code(new String(java.nio.file.Files.readAllBytes(file.toPath()),
                                                             java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        throw new AssertionError(name + " not found from " + new java.io.File("").getAbsolutePath());
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError("unbalanced braces");
    }
}
