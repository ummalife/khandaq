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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the drafts of the chats (ChatDraftHelper), when a read of them does not go
 * through. A read that fails is never taken for no draft: nothing is kept for it, and the next one reads again, one not
 * asked for by the person once the pause after it is over; a chat opened meanwhile waits for its draft and gets it
 * once the drafts read. An empty leave and a clear leave a draft that does not read as it is; words left over it wait
 * for its read, and a draft the chat never showed goes aside under a key of its own before they are written. A reply
 * this version cannot read goes aside before a leave writes over it. A backup fails while the drafts do not read.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class DraftsUnreadTest
{
    private static final String PEER = "D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4DDDD0004";
    private static final String GROUP = "e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e5e50005";
    private static final String TOPIC = "0123456789abcdef";
    private static final String PEER_TEXT = "draft_f_" + PEER;
    private static final String PEER_REPLY = "draft_reply_f_" + PEER;
    private static final String GROUP_TEXT = "draft_g_" + GROUP;
    private static final String GROUP_REPLY = "draft_reply_g_" + GROUP;
    private static final String TOPIC_TEXT = "draft_g_" + ForumTopicPlace.ofTopic(TOPIC).chatId(GROUP);

    /** The profile's globals in memory, each read of them counted. */
    private static final class CountedOrma extends InMemoryOrma
    {
        final AtomicInteger reads = new AtomicInteger();

        @Override
        public TRIFADatabaseGlobalsNew selectFromTRIFADatabaseGlobalsNew()
        {
            reads.incrementAndGet();
            return super.selectFromTRIFADatabaseGlobalsNew();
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
    private CountedOrma orma;
    private long pauseWas;

    @Before
    public void open()
    {
        pauseWas = HelperGeneric.g_opts_unread_pause_ms;
        // No pause, so that no read here waits on the clock; the pause has a test of its own.
        HelperGeneric.g_opts_unread_pause_ms = 0L;
        before = TrifaToxService.orma;
        orma = new CountedOrma();
        TrifaToxService.orma = orma;
    }

    @After
    public void close() throws Exception
    {
        orma.globalsReadsFail = false;
        orma.failingGlobals.clear();
        settle();
        TrifaToxService.orma = before;
        HelperGeneric.g_opts_unread_pause_ms = pauseWas;
    }

    /** What the table holds for {@code key}, past the switch that fails reads. */
    private String stored(final String key)
    {
        for (final TRIFADatabaseGlobalsNew row : orma.globals.all())
        {
            if (key.equals(row.key))
            {
                return row.value;
            }
        }
        return null;
    }

    private List<String> keptAside(final String key)
    {
        final List<String> kept = new ArrayList<>();
        for (final TRIFADatabaseGlobalsNew row : orma.globals.all())
        {
            if (row.key.startsWith(key + "~kept-"))
            {
                assertTrue(row.key, row.key.matches(key + "~kept-\\d+"));
                kept.add(row.value);
            }
        }
        return kept;
    }

    @Test
    public void a_read_of_the_drafts_that_fails_is_never_kept_for_no_draft() throws Exception
    {
        orma.store(PEER_TEXT, "the words kept");
        orma.globalsReadsFail = true;
        // The profile's start reads every draft into memory; that read fails.
        ChatDraftHelper.read_all_later();
        settle();
        assertNull(ChatDraftHelper.load_friend_draft(PEER));
        assertFalse(ChatDraftHelper.has_friend_draft(PEER));
        orma.globalsReadsFail = false;
        assertEquals("read again, not kept as none", "the words kept", ChatDraftHelper.load_friend_draft(PEER));
        assertTrue(ChatDraftHelper.has_friend_draft(PEER));
    }

    @Test
    public void a_draft_that_does_not_read_alone_is_never_kept_as_none()
    {
        orma.store(GROUP_TEXT, "half a line");
        orma.globalsReadsFail = true;
        assertNull(ChatDraftHelper.load_group_draft(GROUP));
        assertFalse(ChatDraftHelper.has_group_draft(GROUP));
        orma.globalsReadsFail = false;
        assertEquals("read again, not kept as none", "half a line", ChatDraftHelper.load_group_draft(GROUP));
        assertTrue(ChatDraftHelper.has_group_draft(GROUP));
    }

    @Test
    public void a_chat_opened_while_the_drafts_do_not_read_waits_and_gets_its_draft_once_they_read() throws Exception
    {
        orma.store(PEER_TEXT, "the words kept");
        orma.store(PEER_REPLY, ChatDraftHelper.encode_reply(reply("the line answered")));
        orma.globalsReadsFail = true;
        final List<ChatDraftHelper.Draft> late = new CopyOnWriteArrayList<>();
        assertNull("no draft is taken for none: it comes later", ChatDraftHelper.open_friend(PEER, late::add));
        settle();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(Collections.emptyList(), late);
        orma.globalsReadsFail = false;
        // The drafts read again by themselves, after the pause, and the chat gets its draft then.
        await("the chat never got its draft", () -> {
            shadowOf(Looper.getMainLooper()).idle();
            return !late.isEmpty();
        });
        assertEquals(1, late.size());
        assertEquals("the words kept", late.get(0).text);
        assertNotNull(late.get(0).reply);
        assertEquals("the line answered", late.get(0).reply.previewText);
    }

    @Test
    public void an_empty_leave_or_a_clear_leaves_a_draft_that_does_not_read_as_it_is() throws Exception
    {
        orma.store(GROUP_TEXT, "old line");
        final String oldReply = ChatDraftHelper.encode_reply(reply("the line answered"));
        orma.store(GROUP_REPLY, oldReply);
        orma.store(PEER_TEXT, "old words");
        orma.globalsReadsFail = true;
        // A text sent in the group clears its field, and the draft the group kept: one that does not read stays.
        ChatDraftHelper.clear_group_draft(GROUP);
        // A chat opened while its draft does not read, left with its field empty.
        final List<ChatDraftHelper.Draft> late = new CopyOnWriteArrayList<>();
        assertNull(ChatDraftHelper.open_friend(PEER, late::add));
        ChatDraftHelper.save_friend_draft(PEER, "");
        ChatDraftHelper.save_friend_reply(PEER, null);
        settle();
        assertEquals("old line", stored(GROUP_TEXT));
        assertEquals(oldReply, stored(GROUP_REPLY));
        assertEquals("old words", stored(PEER_TEXT));
        orma.globalsReadsFail = false;
        await("the drafts never read again", () -> {
            shadowOf(Looper.getMainLooper()).idle();
            return !late.isEmpty();
        });
        settle();
        assertEquals("the group's draft shows once it reads", "old line", ChatDraftHelper.load_group_draft(GROUP));
        assertEquals("old line", stored(GROUP_TEXT));
        assertEquals(oldReply, stored(GROUP_REPLY));
        assertEquals("old words", stored(PEER_TEXT));
        assertEquals("old words", late.get(0).text);
    }

    @Test
    public void words_left_over_a_draft_that_does_not_read_wait_for_it_and_set_it_aside_first() throws Exception
    {
        orma.store(PEER_TEXT, "old words");
        final String oldReply = ChatDraftHelper.encode_reply(reply("the line answered"));
        orma.store(PEER_REPLY, oldReply);
        orma.globalsReadsFail = true;
        final List<ChatDraftHelper.Draft> late = new CopyOnWriteArrayList<>();
        assertNull(ChatDraftHelper.open_friend(PEER, late::add));
        // The leave, as onPause makes it: new words and no reply, over a draft the chat never showed.
        ChatDraftHelper.save_friend_draft(PEER, "new words");
        ChatDraftHelper.save_friend_reply(PEER, null);
        settle();
        assertEquals("nothing written over a draft that does not read", "old words", stored(PEER_TEXT));
        assertEquals(oldReply, stored(PEER_REPLY));
        // What the person left shows meanwhile: in the list, and in the chat opened again.
        assertEquals("new words", ChatDraftHelper.load_friend_draft(PEER));
        final ChatDraftHelper.Draft again = ChatDraftHelper.open_friend(PEER, more -> fail("in memory: never late"));
        assertNotNull(again);
        assertEquals("new words", again.text);
        assertNull(again.reply);
        orma.globalsReadsFail = false;
        await("the words left never went to the database", () -> "new words".equals(stored(PEER_TEXT)));
        settle();
        assertNull(stored(PEER_REPLY));
        assertEquals(Collections.singletonList("old words"), keptAside(PEER_TEXT));
        assertEquals(Collections.singletonList(oldReply), keptAside(PEER_REPLY));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("words of the chat's own: the draft read late does not come in", Collections.emptyList(), late);
    }

    @Test
    public void a_read_not_asked_for_by_the_person_waits_out_the_pause_and_an_open_reads_at_once() throws Exception
    {
        HelperGeneric.g_opts_unread_pause_ms = 600_000L;
        orma.store(PEER_TEXT, "the words kept");
        orma.globalsReadsFail = true;
        assertNull(ChatDraftHelper.load_friend_draft(PEER));
        orma.globalsReadsFail = false;
        final int readsBefore = orma.reads.get();
        assertNull("within the pause, not read again", ChatDraftHelper.load_friend_draft(PEER));
        assertEquals(readsBefore, orma.reads.get());
        final ChatDraftHelper.Draft opened = ChatDraftHelper.open_friend(PEER, late -> fail("read in time"));
        assertNotNull("the chat the person opens reads at once", opened);
        assertEquals("the words kept", opened.text);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void a_backup_fails_while_the_drafts_do_not_read() throws Exception
    {
        orma.store(PEER_TEXT, "the words kept");
        orma.store(GROUP_TEXT, "half a line");
        orma.store(TOPIC_TEXT, "a line of a topic");
        orma.globalsReadsFail = true;
        try
        {
            ChatDraftHelper.load_friend_draft_or_fail(PEER);
            fail("a backup with no draft of the chat");
        }
        catch (HelperGeneric.GOptsUnread expected)
        {
            // The backup fails, as one that cannot be written does.
        }
        try
        {
            ChatDraftHelper.load_group_draft_or_fail(GROUP);
            fail("a backup with no draft of the group");
        }
        catch (HelperGeneric.GOptsUnread expected)
        {
            // As above.
        }
        try
        {
            ChatDraftHelper.topic_drafts_of_or_fail(GROUP);
            fail("a backup with no draft of the topics");
        }
        catch (HelperGeneric.GOptsUnread expected)
        {
            // As above.
        }
        orma.globalsReadsFail = false;
        assertEquals("the words kept", ChatDraftHelper.load_friend_draft_or_fail(PEER));
        assertEquals("half a line", ChatDraftHelper.load_group_draft_or_fail(GROUP));
        assertEquals("a line of a topic", ChatDraftHelper.topic_drafts_of_or_fail(GROUP).get(TOPIC));
    }

    @Test
    public void a_reply_this_version_cannot_read_is_set_aside_before_a_leave_writes_over_it() throws Exception
    {
        orma.store(PEER_TEXT, "the words kept");
        final String later = "{\"message\":\"seven\",\"quote\":\"a line\"}";
        orma.store(PEER_REPLY, later);
        ChatDraftHelper.read_all_later();
        settle();
        final ChatDraftHelper.Draft opened = ChatDraftHelper.open_friend(PEER, late -> fail("in memory: never late"));
        assertNotNull(opened);
        assertEquals("the words kept", opened.text);
        assertNull(opened.reply);
        assertEquals("a read writes nothing", later, stored(PEER_REPLY));
        ChatDraftHelper.save_friend_draft(PEER, "the words kept");
        ChatDraftHelper.save_friend_reply(PEER, null);
        settle();
        assertNull(stored(PEER_REPLY));
        assertEquals(Collections.singletonList(later), keptAside(PEER_REPLY));
        assertEquals(Collections.emptyList(), keptAside(PEER_TEXT));
        assertEquals("the words kept", stored(PEER_TEXT));
    }

    @Test
    public void a_clear_made_after_a_read_of_the_drafts_failed_leaves_the_draft_as_it_is() throws Exception
    {
        orma.store(GROUP_TEXT, "old line");
        // The writer is held from before the read that fails until the reads go through again, so that nothing it is
        // given meanwhile (a read again by itself, what the clear asks) runs before then.
        final CountDownLatch writerHeld = new CountDownLatch(1);
        ChatDraftHelper.WRITER.execute(() -> {
            try
            {
                writerHeld.await(20, TimeUnit.SECONDS);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        });
        orma.globalsReadsFail = true;
        // The group's row asks its draft, and the read fails.
        assertNull(ChatDraftHelper.load_group_draft(GROUP));
        // A text sent in the group clears its field then: the draft that did not read stays all the same.
        ChatDraftHelper.clear_group_draft(GROUP);
        orma.globalsReadsFail = false;
        writerHeld.countDown();
        settle();
        assertEquals("nothing written over a draft that did not read", "old line", stored(GROUP_TEXT));
        assertEquals("the draft shows once it reads", "old line", ChatDraftHelper.load_group_draft(GROUP));
        settle();
        assertEquals("old line", stored(GROUP_TEXT));
    }

    @Test
    public void words_left_once_the_drafts_read_before_the_chat_got_its_draft_set_it_aside_first() throws Exception
    {
        orma.store(PEER_TEXT, "old words");
        orma.globalsReadsFail = true;
        final List<ChatDraftHelper.Draft> late = new CopyOnWriteArrayList<>();
        assertNull(ChatDraftHelper.open_friend(PEER, late::add));
        orma.globalsReadsFail = false;
        // The drafts read again; the chat has not got its draft yet, for the main thread has not run since.
        await("the drafts never read again", () -> "old words".equals(ChatDraftHelper.load_friend_draft(PEER)));
        settle();
        // The leave, as onPause makes it: words of the chat's own, over the draft it never showed.
        ChatDraftHelper.save_friend_draft(PEER, "new words");
        settle();
        assertEquals("new words", stored(PEER_TEXT));
        assertEquals(Collections.singletonList("old words"), keptAside(PEER_TEXT));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("words of the chat's own: the draft read late does not come in", Collections.emptyList(), late);
    }

    private static MessageReplyHelper.ReplyMeta reply(final String words)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = 9L;
        meta.senderPubkeyTail = "DDDD0004";
        meta.sortTimestampMs = 1_795_870_000_000L;
        meta.senderName = "Ample";
        meta.previewText = words;
        return meta;
    }

    private static void await(final String what, final BooleanSupplier done) throws InterruptedException
    {
        final long until = System.nanoTime() + 10_000_000_000L;
        while (!done.getAsBoolean())
        {
            if (System.nanoTime() > until)
            {
                fail(what);
            }
            Thread.sleep(5L);
        }
    }

    /** Waits until the drafts' writer ran everything given to it so far. */
    private static void settle() throws Exception
    {
        final CountDownLatch done = new CountDownLatch(1);
        ChatDraftHelper.WRITER.execute(done::countDown);
        assertTrue(done.await(20, TimeUnit.SECONDS));
    }
}
