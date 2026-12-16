package com.zoffcc.applications.trifa;

import android.os.Looper;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out"): a chat's open read its draft and the reply it answers
 * from g_opts on the main thread, and its leave wrote both there, a DELETE each also for a field left empty; the
 * database's one connection made each of them wait for any long write. The drafts are kept in memory now (read once on
 * ChatDraftHelper.WRITER), a change is written on WRITER in the order made, and an open whose draft is not in memory
 * yet waits FIRST_DRAFT_WAIT_MS at most for its read there.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatDraftsOffMainTest
{
    private static final String PEER = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";
    private static final String GROUP = "b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b20002";
    private static final String PEER_TEXT = "draft_f_" + PEER;
    private static final String PEER_REPLY = "draft_reply_f_" + PEER;
    private static final String GROUP_TEXT = "draft_g_" + GROUP;
    private static final String GROUP_REPLY = "draft_reply_g_" + GROUP;

    /** The profile's g_opts in memory, each ask of it kept with the thread that made it. */
    private static final class AskedOrma extends InMemoryOrma
    {
        final List<Thread> askedOn = new CopyOnWriteArrayList<>();
        final List<String> asks = new CopyOnWriteArrayList<>();

        private void asked(final String what)
        {
            askedOn.add(Thread.currentThread());
            asks.add(what);
        }

        @Override
        public TRIFADatabaseGlobalsNew selectFromTRIFADatabaseGlobalsNew()
        {
            asked("select g_opts");
            return super.selectFromTRIFADatabaseGlobalsNew();
        }

        @Override
        public long insertIntoTRIFADatabaseGlobalsNew(final TRIFADatabaseGlobalsNew obj)
        {
            asked("insert g_opts");
            return super.insertIntoTRIFADatabaseGlobalsNew(obj);
        }

        @Override
        public TRIFADatabaseGlobalsNew updateTRIFADatabaseGlobalsNew()
        {
            asked("update g_opts");
            return super.updateTRIFADatabaseGlobalsNew();
        }

        @Override
        public TRIFADatabaseGlobalsNew deleteFromTRIFADatabaseGlobalsNew()
        {
            asked("delete g_opts");
            return super.deleteFromTRIFADatabaseGlobalsNew();
        }

        /** The asks made on {@code thread}. */
        List<String> on(final Thread thread)
        {
            final List<String> found = new ArrayList<>();
            for (int i = 0; i < asks.size(); i++)
            {
                if (askedOn.get(i) == thread)
                {
                    found.add(asks.get(i));
                }
            }
            return found;
        }

        /** The asks that wrote. */
        List<String> writes()
        {
            final List<String> found = new ArrayList<>();
            for (final String ask : asks)
            {
                if (!ask.startsWith("select"))
                {
                    found.add(ask);
                }
            }
            return found;
        }

        /** What the table holds for {@code key}, asked of nobody. */
        String stored(final String key)
        {
            final List<TRIFADatabaseGlobalsNew> rows = super.selectFromTRIFADatabaseGlobalsNew().keyEq(key).toList();
            return rows.isEmpty() ? null : rows.get(0).value;
        }

        void store(final String key, final String value)
        {
            final TRIFADatabaseGlobalsNew row = new TRIFADatabaseGlobalsNew();
            row.key = key;
            row.value = value;
            super.insertIntoTRIFADatabaseGlobalsNew(row);
        }
    }

    private OrmaDatabase before;
    private AskedOrma orma;
    private CountDownLatch held = null;

    @Before
    public void open()
    {
        before = TrifaToxService.orma;
        orma = new AskedOrma();
        TrifaToxService.orma = orma;
    }

    @After
    public void close() throws Exception
    {
        release();
        settle();
        TrifaToxService.orma = before;
    }

    @Test
    public void a_chat_opens_and_is_left_without_a_query_on_the_main_thread() throws Exception
    {
        final Thread main = Looper.getMainLooper().getThread();
        assertSame(main, Thread.currentThread());
        orma.store(GROUP_TEXT, "half a line");
        orma.store(PEER_TEXT, "the words kept");
        orma.store(PEER_REPLY, ChatDraftHelper.encode_reply(reply("the line answered")));
        ChatDraftHelper.read_all_later();
        settle();

        final ChatDraftHelper.Draft group = ChatDraftHelper.open_group(GROUP, late -> fail("in memory: never late"));
        assertNotNull(group);
        assertEquals("half a line", group.text);
        assertNull(group.reply);
        final ChatDraftHelper.Draft peer = ChatDraftHelper.open_friend(PEER, late -> fail("in memory: never late"));
        assertNotNull(peer);
        assertEquals("the words kept", peer.text);
        assertNotNull(peer.reply);
        assertEquals("the line answered", peer.reply.previewText);

        // The leaves, as onPause makes them: the group's field emptied, the chat's with new words and no reply.
        ChatDraftHelper.save_group_draft(GROUP, "   ");
        ChatDraftHelper.save_group_reply(GROUP, null);
        ChatDraftHelper.save_friend_draft(PEER, "new words");
        ChatDraftHelper.save_friend_reply(PEER, null);
        // The chat list reads what was just kept, from memory.
        assertTrue(ChatDraftHelper.has_friend_draft(PEER));
        assertEquals("new words", ChatDraftHelper.load_friend_draft(PEER));
        assertFalse(ChatDraftHelper.has_group_draft(GROUP));
        settle();

        assertEquals(Collections.emptyList(), orma.on(main));
        assertNull(orma.stored(GROUP_TEXT));
        assertEquals("new words", orma.stored(PEER_TEXT));
        assertNull(orma.stored(PEER_REPLY));
    }

    @Test
    public void a_leave_that_changes_nothing_writes_nothing() throws Exception
    {
        orma.store(PEER_TEXT, "the words kept");
        ChatDraftHelper.read_all_later();
        settle();
        assertNotNull(ChatDraftHelper.open_friend(PEER, late -> fail("in memory: never late")));
        assertNotNull(ChatDraftHelper.open_group(GROUP, late -> fail("in memory: never late")));

        ChatDraftHelper.save_friend_draft(PEER, "the words kept");
        ChatDraftHelper.save_friend_reply(PEER, null);
        ChatDraftHelper.save_group_draft(GROUP, "");
        ChatDraftHelper.save_group_reply(GROUP, null);
        settle();

        assertEquals(Collections.emptyList(), orma.writes());
        assertEquals("the words kept", orma.stored(PEER_TEXT));
    }

    @Test
    public void changes_land_in_the_order_they_were_made() throws Exception
    {
        ChatDraftHelper.read_all_later();
        settle();
        hold();
        ChatDraftHelper.save_friend_draft(PEER, "first");
        ChatDraftHelper.save_friend_draft(PEER, "second");
        ChatDraftHelper.clear_friend_draft(PEER);
        ChatDraftHelper.save_friend_draft(PEER, "last");
        assertEquals(Collections.emptyList(), orma.writes());
        release();
        settle();

        assertEquals("last", orma.stored(PEER_TEXT));
        assertEquals(Collections.emptyList(), orma.on(Looper.getMainLooper().getThread()));
    }

    @Test
    public void a_cold_open_waits_a_moment_at_most_and_gets_its_draft_once_read() throws Exception
    {
        orma.store(PEER_TEXT, "the words kept");
        orma.store(PEER_REPLY, ChatDraftHelper.encode_reply(reply("the line answered")));
        hold();
        final List<ChatDraftHelper.Draft> late = new ArrayList<>();
        final long start = System.nanoTime();
        assertNull(ChatDraftHelper.open_friend(PEER, late::add));
        final long waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertTrue("waited " + waitedMs + " ms", waitedMs < 2000L);
        assertEquals(Collections.emptyList(), orma.asks);

        release();
        settle();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, late.size());
        assertEquals("the words kept", late.get(0).text);
        assertNotNull(late.get(0).reply);
        assertEquals("the line answered", late.get(0).reply.previewText);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, late.size());
        assertEquals(Collections.emptyList(), orma.on(Looper.getMainLooper().getThread()));
        // Read once: the next open has it in memory.
        final ChatDraftHelper.Draft again = ChatDraftHelper.open_friend(PEER, more -> fail("in memory: never late"));
        assertNotNull(again);
        assertEquals("the words kept", again.text);
    }

    @Test
    public void a_chat_left_before_its_draft_is_read_keeps_it() throws Exception
    {
        orma.store(PEER_TEXT, "the words kept");
        orma.store(PEER_REPLY, ChatDraftHelper.encode_reply(reply("the line answered")));
        hold();
        final List<ChatDraftHelper.Draft> late = new ArrayList<>();
        assertNull(ChatDraftHelper.open_friend(PEER, late::add));
        // The leave with the field still empty, as onPause makes it.
        ChatDraftHelper.save_friend_draft(PEER, "");
        ChatDraftHelper.save_friend_reply(PEER, null);
        release();
        settle();
        shadowOf(Looper.getMainLooper()).idle();

        assertEquals(Collections.emptyList(), orma.writes());
        assertEquals("the words kept", orma.stored(PEER_TEXT));
        assertNotNull(orma.stored(PEER_REPLY));
        assertEquals(1, late.size());
        // Taken once: a later leave with an empty field is the person's own and clears the draft.
        ChatDraftHelper.save_friend_draft(PEER, "");
        settle();
        assertNull(orma.stored(PEER_TEXT));
    }

    @Test
    public void words_of_its_own_or_a_clear_before_the_read_win_over_the_draft() throws Exception
    {
        orma.store(PEER_TEXT, "old words");
        orma.store(GROUP_TEXT, "old line");
        hold();
        final List<ChatDraftHelper.Draft> late = new ArrayList<>();
        assertNull(ChatDraftHelper.open_friend(PEER, late::add));
        assertNull(ChatDraftHelper.open_group(GROUP, late::add));
        ChatDraftHelper.save_friend_draft(PEER, "typed meanwhile");
        ChatDraftHelper.clear_group_draft(GROUP);
        release();
        settle();
        shadowOf(Looper.getMainLooper()).idle();

        assertEquals(Collections.emptyList(), late);
        assertEquals("typed meanwhile", orma.stored(PEER_TEXT));
        assertNull(orma.stored(GROUP_TEXT));
        // The rows read after the changes were kept did not take their place in memory.
        assertEquals("typed meanwhile", ChatDraftHelper.load_friend_draft(PEER));
        assertNull(ChatDraftHelper.load_group_draft(GROUP));
    }

    @Test
    public void a_screen_made_again_gets_the_late_draft_and_the_one_it_replaced_does_not() throws Exception
    {
        orma.store(GROUP_TEXT, "half a line");
        orma.store(GROUP_REPLY, ChatDraftHelper.encode_reply(reply("the line answered")));
        hold();
        final List<ChatDraftHelper.Draft> replaced = new ArrayList<>();
        final List<ChatDraftHelper.Draft> again = new ArrayList<>();
        assertNull(ChatDraftHelper.open_group(GROUP, replaced::add));
        assertNull(ChatDraftHelper.open_group(GROUP, again::add));
        release();
        settle();
        shadowOf(Looper.getMainLooper()).idle();

        assertEquals(Collections.emptyList(), replaced);
        assertEquals(1, again.size());
        assertEquals("half a line", again.get(0).text);
    }

    @Test
    public void another_profile_has_its_own_drafts_and_no_change_of_the_one_before() throws Exception
    {
        ChatDraftHelper.read_all_later();
        settle();
        hold();
        ChatDraftHelper.save_friend_draft(PEER, "of the first profile");
        final AskedOrma other = new AskedOrma();
        other.store(PEER_TEXT, "of the second profile");
        TrifaToxService.orma = other;
        release();
        settle();

        assertEquals("of the second profile", other.stored(PEER_TEXT));
        assertEquals(Collections.emptyList(), other.writes());
        assertEquals("of the second profile", ChatDraftHelper.load_friend_draft(PEER));
    }

    @Test
    public void a_backup_writes_its_drafts_at_once_into_the_database_it_builds()
    {
        ChatDraftHelper.restore_friend_draft(PEER, "from the backup");
        ChatDraftHelper.restore_group_draft(GROUP, "  ");
        assertEquals("from the backup", orma.stored(PEER_TEXT));
        assertNull(orma.stored(GROUP_TEXT));
    }

    private static MessageReplyHelper.ReplyMeta reply(final String words)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = 7L;
        meta.senderPubkeyTail = "CCCC0003";
        meta.sortTimestampMs = 1_795_870_000_000L;
        meta.senderName = "Amina";
        meta.previewText = words;
        return meta;
    }

    /** Holds the drafts' writer until release(): a long write that holds the database, as the writer sees it. */
    private void hold() throws Exception
    {
        held = new CountDownLatch(1);
        final CountDownLatch holding = new CountDownLatch(1);
        final CountDownLatch gate = held;
        ChatDraftHelper.WRITER.execute(() -> {
            holding.countDown();
            try
            {
                gate.await(20, TimeUnit.SECONDS);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(holding.await(20, TimeUnit.SECONDS));
    }

    private void release()
    {
        if (held != null)
        {
            held.countDown();
            held = null;
        }
    }

    /** Waits until the writer ran everything given to it so far. */
    private static void settle() throws Exception
    {
        final CountDownLatch done = new CountDownLatch(1);
        ChatDraftHelper.WRITER.execute(done::countDown);
        assertTrue(done.await(20, TimeUnit.SECONDS));
    }
}
