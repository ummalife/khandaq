package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1 and 4.2): a whole text to a friend remembered as putting chunks together
 * waits for their first keepalive, 10 s from their link, with the texts written after it, and goes in chunks when it
 * says so, in parts when it says no or does not come. It was cut into parts as the friend's link came up, before their
 * keepalive could say anything. What their last keepalive said is remembered by their key, in the profile.
 *
 * <p>The paths run as they are, their database in memory; toxcore is ReturnResendTest's stand-in: PersonD, whose link
 * is up, and what it took.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {ReturnResendTest.Tox.class})
public class DirectTextRouteTest
{
    private static final long PERSON_D = 5L;
    private static final String PERSON_D_KEY = "5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E";
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
    private static final int TEXT = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
    private static final byte[] SAYS_YES = {(byte) ConnectionHealthMonitor.PKT_CONN_KEEPALIVE,
            (byte) ConnectionHealthMonitor.KEEPALIVE_FLAG_REASSEMBLES_CHUNKS};
    private static final byte[] SAYS_NO = {(byte) ConnectionHealthMonitor.PKT_CONN_KEEPALIVE};

    private InMemoryOrma db;
    private Executor appWriter;
    private int appSelfConnection;
    private boolean appStarted;
    private boolean appInternet;
    private long now;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        appWriter = DirectTextRoute.WRITER;
        DirectTextRoute.WRITER = Runnable::run;
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        appStarted = TrifaToxService.is_tox_started;
        appInternet = TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
        TRIFAGlobals.global_self_connection_status = UDP;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = true;
        TrifaToxService.is_tox_started = true;
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.cache_fnum_pubkey.clear();
        ReturnResendTest.Tox.reset();
        ConnectionHealthMonitor.noteFriendOffline(PERSON_D);
        now = System.currentTimeMillis();

        final FriendList personD = new FriendList();
        personD.tox_public_key_string = PERSON_D_KEY;
        personD.name = "Yucca";
        personD.TOX_CONNECTION = UDP;
        personD.TOX_CONNECTION_real = UDP;
        personD.TOX_CONNECTION_on_off = 1;
        personD.TOX_CONNECTION_on_off_real = 1;
        personD.msgv3_capability = 1;
        personD.capabilities = ToxVars.TOX_CAPABILITY_MSGV3;
        personD.is_relay = false;
        db.insertIntoFriendList(personD);
    }

    @After
    public void tearDown()
    {
        ConnectionHealthMonitor.noteFriendOffline(PERSON_D);
        DirectTextRoute.WRITER = appWriter;
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = appInternet;
        TrifaToxService.is_tox_started = appStarted;
        TrifaToxService.orma = null;
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.cache_fnum_pubkey.clear();
        ReturnResendTest.Tox.reset();
    }

    @Test
    public void a_whole_text_waits_for_his_first_keepalive_with_the_texts_after_it_and_goes_in_chunks_when_it_comes()
    {
        DirectTextRoute.remember(PERSON_D_KEY, true);
        final String whole = longText();
        final long first = waiting(whole, now - 20_000L);
        final long after = waiting("See you at six", now - 10_000L);

        // His link comes up, and the texts that wait are sent at once: his keepalive has not come yet.
        ConnectionHealthMonitor.onFriendConnectionChanged(PERSON_D, UDP);
        TrifaToxService.resend_unsent_text_messages();
        assertEquals(0, ReturnResendTest.Tox.chunks());
        assertTrue("the text written after it waits with it", sentTexts().isEmpty());
        assertEquals("not cut", whole, row(first).text);
        assertEquals(2, ourTexts().size());
        assertEquals(-1L, row(after).message_id);

        // It says he puts chunks together: the whole text goes in chunks, then the one after it.
        assertTrue(ConnectionHealthMonitor.onKeepaliveReceived(PERSON_D, SAYS_YES, SAYS_YES.length));
        DirectTextRoute.keepaliveAnswered(PERSON_D);
        assertTrue(ReturnResendTest.Tox.chunks() > 1);
        assertEquals(Collections.singletonList("See you at six"), sentTexts());
        assertEquals(whole, row(first).text);
        assertTrue(row(first).message_id > 0L);
        assertEquals(64, row(first).msg_idv3_hash.length());
        assertTrue(row(after).message_id >= 100L);
    }

    @Test
    public void a_keepalive_that_says_no_lets_the_whole_text_go_in_parts_at_once_and_is_remembered()
    {
        DirectTextRoute.remember(PERSON_D_KEY, true);
        final String whole = longText();
        final long first = waiting(whole, now - 20_000L);
        waiting("See you at six", now - 10_000L);
        ConnectionHealthMonitor.onFriendConnectionChanged(PERSON_D, UDP);
        TrifaToxService.resend_unsent_text_messages();
        assertTrue(sentTexts().isEmpty());

        // His app moved to a build that does not put chunks together.
        assertTrue(ConnectionHealthMonitor.onKeepaliveReceived(PERSON_D, SAYS_NO, SAYS_NO.length));
        DirectTextRoute.keepaliveAnswered(PERSON_D);
        assertEquals(Boolean.FALSE, DirectTextRoute.remembered(PERSON_D_KEY));
        assertEquals(DirectTextRoute.SAYS_NO, global(DirectTextRoute.FRIEND_ROW + PERSON_D_KEY));
        assertEquals(0, ReturnResendTest.Tox.chunks());
        final List<String> sent = sentTexts();
        assertTrue("in parts", sent.size() >= 3);
        for (final String part : sent)
        {
            assertTrue(part.getBytes(StandardCharsets.UTF_8).length <= ToxVars.TOX_MSGV3_MAX_MESSAGE_LENGTH);
        }
        assertEquals("the text after it goes after its parts", "See you at six", sent.get(sent.size() - 1));
        assertEquals(whole.replaceAll("\\s+", ""), String.join("", sent.subList(0, sent.size() - 1))
                                                         .replaceAll("\\s+", ""));
        assertTrue(row(first).message_id >= 100L);
    }

    @Test
    public void with_no_keepalive_ten_seconds_after_his_link_the_whole_text_goes_in_parts()
    {
        DirectTextRoute.remember(PERSON_D_KEY, true);
        final String whole = longText();
        waiting(whole, now - 20_000L);
        waiting("See you at six", now - 10_000L);

        // The monitor saw his link up 11 s ago, and nothing of his came since: it says so, and the texts that wait go.
        ConnectionHealthMonitor.tickFriendKeepalives(now - 11_000L, new LinkUp());
        assertEquals(11_000L, ConnectionHealthMonitor.linkedForMs(PERSON_D, now), 1_000L);
        DirectTextRoute.keepaliveGraceOver(PERSON_D);
        assertEquals(0, ReturnResendTest.Tox.chunks());
        final List<String> sent = sentTexts();
        assertTrue("in parts", sent.size() >= 3);
        assertEquals("See you at six", sent.get(sent.size() - 1));
        // What is remembered of him stays: silence says nothing.
        assertEquals(Boolean.TRUE, DirectTextRoute.remembered(PERSON_D_KEY));
    }

    @Test
    public void a_friend_never_heard_gets_parts_as_his_link_comes_up_and_one_remembered_away_keeps_it_whole()
    {
        final String whole = longText();
        // Never heard: in parts, at once.
        waiting(whole, now - 20_000L);
        ConnectionHealthMonitor.onFriendConnectionChanged(PERSON_D, UDP);
        TrifaToxService.resend_unsent_text_messages();
        assertTrue(sentTexts().size() >= 3);

        // Away and remembered: a new text waits whole; never heard, it is cut.
        final DirectTextRoute.Friend away = DirectTextRoute.friend(PERSON_D_KEY, -1L, false, now);
        assertFalse(away.goesWhole(whole));
        DirectTextRoute.remember(PERSON_D_KEY, true);
        assertTrue(DirectTextRoute.friend(PERSON_D_KEY, -1L, false, now).goesWhole(whole));
        assertEquals(DirectTextRoute.Goes.ONE, DirectTextRoute.friend(PERSON_D_KEY, -1L, false, now).goes(1334));
    }

    @Test
    public void what_his_keepalive_said_is_kept_by_his_key_in_the_profile()
    {
        assertNull(DirectTextRoute.remembered(PERSON_D_KEY));
        DirectTextRoute.remember(PERSON_D_KEY.toLowerCase(java.util.Locale.ROOT), true);
        assertEquals(DirectTextRoute.SAYS_YES, global(DirectTextRoute.FRIEND_ROW + PERSON_D_KEY));
        assertEquals(Boolean.TRUE, DirectTextRoute.remembered(PERSON_D_KEY));

        // Another profile remembers nothing of him; his own is read again from its rows.
        TrifaToxService.orma = new InMemoryOrma();
        assertNull(DirectTextRoute.remembered(PERSON_D_KEY));
        TrifaToxService.orma = db;
        assertEquals(Boolean.TRUE, DirectTextRoute.remembered(PERSON_D_KEY));

        // The same answer again writes nothing; another one is kept.
        final int rows = db.globals.all().size();
        DirectTextRoute.remember(PERSON_D_KEY, true);
        assertEquals(rows, db.globals.all().size());
        DirectTextRoute.remember(PERSON_D_KEY, false);
        assertEquals(DirectTextRoute.SAYS_NO, global(DirectTextRoute.FRIEND_ROW + PERSON_D_KEY));
        assertEquals(rows, db.globals.all().size());
    }

    @Test
    public void a_new_text_waits_behind_a_whole_text_that_waits_and_goes_now_when_none_does()
    {
        DirectTextRoute.remember(PERSON_D_KEY, true);
        ConnectionHealthMonitor.onFriendConnectionChanged(PERSON_D, UDP);
        // Nothing waits: a short text goes now.
        assertEquals(DirectTextRoute.GOES_NOW,
                     DirectTextRoute.writeIfWholeWaits(PERSON_D_KEY, "Salam", whole("Salam"), now, false, null));

        // A long one of its own waits, and so does the next one.
        final String whole = longText();
        assertEquals(-1, DirectTextRoute.writeIfWholeWaits(PERSON_D_KEY, whole, whole(whole), now + 1_000L, false, null));
        assertEquals(-1, DirectTextRoute.writeIfWholeWaits(PERSON_D_KEY, "See you at six", whole("See you at six"),
                                                            now + 2_000L, false, null));
        assertEquals(Arrays.asList(whole, "See you at six"), ourTexts());
        assertTrue(sentTexts().isEmpty());

        // His keepalive comes: both go, in their order.
        assertTrue(ConnectionHealthMonitor.onKeepaliveReceived(PERSON_D, SAYS_YES, SAYS_YES.length));
        DirectTextRoute.keepaliveAnswered(PERSON_D);
        assertTrue(ReturnResendTest.Tox.chunks() > 1);
        assertEquals(Collections.singletonList("See you at six"), sentTexts());
        // Now that he takes chunks, nothing waits for him.
        assertEquals(DirectTextRoute.GOES_NOW,
                     DirectTextRoute.writeIfWholeWaits(PERSON_D_KEY, whole, whole(whole), now + 3_000L, false, null));
    }

    /** toxcore with PersonD's link up, for the monitor's tick. */
    private static final class LinkUp implements ConnectionHealthMonitor.FriendLinks
    {
        @Override
        public long[] friendNumbers()
        {
            return new long[]{PERSON_D};
        }

        @Override
        public int connectionStatus(final long friendNumber)
        {
            return UDP;
        }

        @Override
        public boolean sendKeepalive(final long friendNumber)
        {
            return true;
        }

        @Override
        public void rebootstrap(final long friendNumber, final int missed)
        {
            throw new AssertionError("no rebootstrap");
        }

        @Override
        public void keepaliveGraceOver(final long friendNumber)
        {
            throw new AssertionError("first seen up now");
        }
    }

    /** A text of about 3000 bytes, of sentences: more than one Tox message, less than 4096 characters. */
    private static String longText()
    {
        final StringBuilder text = new StringBuilder();
        while (text.length() < 3_000)
        {
            text.append("A long text that goes whole when it may. ");
        }
        return text.toString().trim();
    }

    private long waiting(final String text, final long sentMs)
    {
        final Message m = new Message();
        m.tox_friendpubkey = PERSON_D_KEY;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TEXT;
        m.read = false;
        m.is_new = false;
        m.text = text;
        m.sent_timestamp = sentMs;
        m.rcvd_timestamp = 0L;
        m.msg_version = 0;
        m.message_id = -1L;
        m.resend_count = 0;
        m.sent_push = 0;
        m.msg_idv3_hash = "";
        m.msg_id_hash = "";
        m.raw_msgv2_bytes = "";
        return db.insertIntoMessage(m);
    }

    private Message row(final long id)
    {
        for (final Message m : db.messages.all())
        {
            if (m.id == id)
            {
                return m;
            }
        }
        throw new AssertionError("no message " + id);
    }

    /** Our texts, in the order they were written. */
    private List<String> ourTexts()
    {
        final List<String> texts = new ArrayList<>();
        for (final Message m : db.messages.all())
        {
            if ((m.direction == 1) && (m.TRIFA_MESSAGE_TYPE == TEXT))
            {
                texts.add(m.text);
            }
        }
        return texts;
    }

    private String global(final String key)
    {
        for (final TRIFADatabaseGlobalsNew row : db.globals.all())
        {
            if (key.equals(row.key))
            {
                return row.value;
            }
        }
        return null;
    }

    private static List<int[]> whole(final String text)
    {
        return Collections.singletonList(new int[]{0, text.length()});
    }

    private static List<String> sentTexts()
    {
        final List<String> texts = new ArrayList<>();
        for (final String text : ReturnResendTest.Tox.texts())
        {
            // A receipt of ours (a high level ACK) is no text that went.
            if (!text.startsWith("_"))
            {
                texts.add(text);
            }
        }
        return texts;
    }
}
