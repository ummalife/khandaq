package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (ANR, 16.12.2026): a Save of an edit ran on the main thread: it read its row again, waited for
 * AirChatPanel.UNSENT_LOCK, which the queue of waiting texts holds while it sends (TrifaToxService), wrote the row and
 * could send the edit packet; a long write of another thread held it there. It runs on HelperMessageEdit.SAVE_THREAD
 * now, one Save after another, and its outcome comes back to the screen while the same edit is open.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class EditSaveOffMainTest
{
    private static final String PERSON = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0004";

    /** The profile's tables in memory, each ask of Message kept with the thread that made it. */
    private static final class AskedOrma extends InMemoryOrma
    {
        final List<Thread> askedOn = new CopyOnWriteArrayList<>();
        final List<String> asks = new CopyOnWriteArrayList<>();

        @Override
        public Message selectFromMessage()
        {
            askedOn.add(Thread.currentThread());
            asks.add("select Message");
            return super.selectFromMessage();
        }

        @Override
        public Message updateMessage()
        {
            askedOn.add(Thread.currentThread());
            asks.add("update Message");
            return super.updateMessage();
        }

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

        int updates()
        {
            return Collections.frequency(asks, "update Message");
        }
    }

    private OrmaDatabase before;
    private MessageListFragment shownBefore;
    private AskedOrma orma;
    private Activity screen;
    private final List<HelperMessageEdit.SaveOutcome> outcomes = new CopyOnWriteArrayList<>();

    @Before
    public void open()
    {
        before = TrifaToxService.orma;
        orma = new AskedOrma();
        TrifaToxService.orma = orma;
        shownBefore = MainActivity.message_list_fragment;
        MainActivity.message_list_fragment = null;
        screen = Robolectric.buildActivity(Activity.class).setup().get();
    }

    @After
    public void close() throws Exception
    {
        settle();
        ChatReplyPreviewController.clear();
        TrifaToxService.orma = before;
        MainActivity.message_list_fragment = shownBefore;
    }

    @Test(timeout = 30_000L)
    public void a_save_asks_nothing_on_the_main_thread_nor_waits_there_for_the_queue() throws Exception
    {
        final Message waiting = waitingText(1, "old words");
        edit(waiting);
        final Thread main = Looper.getMainLooper().getThread();
        final CountDownLatch release = new CountDownLatch(1);
        final Thread queue = holdQueue(release);
        try
        {
            final long t0 = System.nanoTime();
            assertTrue(HelperMessageEdit.saveDirectEditLater(screen, PERSON, waiting, "new words", outcomes::add));
            final long tookMs = (System.nanoTime() - t0) / 1_000_000L;
            assertTrue("Save held the main thread " + tookMs + " ms", tookMs < 500L);
            assertEquals("asked on the main thread", Collections.emptyList(), orma.on(main));
        }
        finally
        {
            release.countDown();
            queue.join(10_000L);
        }
        settle();
        assertEquals(Collections.singletonList(HelperMessageEdit.SaveOutcome.SAVED), outcomes);
        assertEquals("new words", orma.messages.all().get(0).text);
        assertEquals(Collections.emptyList(), orma.on(main));
    }

    @Test(timeout = 30_000L)
    public void a_save_asked_again_while_one_runs_drops_the_same_words_and_saves_other_words_after() throws Exception
    {
        final Message waiting = waitingText(1, "old words");
        edit(waiting);
        final CountDownLatch release = new CountDownLatch(1);
        final Thread queue = holdQueue(release);
        try
        {
            assertTrue(HelperMessageEdit.saveDirectEditLater(screen, PERSON, waiting, "first", outcomes::add));
            // The same words again: a second tap of Save, dropped.
            assertFalse(HelperMessageEdit.saveDirectEditLater(screen, PERSON, waiting, "first", outcomes::add));
            // Other words: saved after the first, in turn.
            assertTrue(HelperMessageEdit.saveDirectEditLater(screen, PERSON, waiting, "second", outcomes::add));
        }
        finally
        {
            release.countDown();
            queue.join(10_000L);
        }
        settle();
        assertEquals("two saves, in their order", 2, orma.updates());
        assertEquals("second", orma.messages.all().get(0).text);
        // Only the newest Save tells the screen how it ended.
        assertEquals(Collections.singletonList(HelperMessageEdit.SaveOutcome.SAVED), outcomes);
    }

    @Test(timeout = 30_000L)
    public void the_outcome_of_a_save_comes_only_while_its_edit_is_open() throws Exception
    {
        final Message waiting = waitingText(1, "old words");
        edit(waiting);
        final CountDownLatch release = new CountDownLatch(1);
        final Thread queue = holdQueue(release);
        try
        {
            assertTrue(HelperMessageEdit.saveDirectEditLater(screen, PERSON, waiting, "new words", outcomes::add));
            // The edit is closed while its Save waits.
            ChatReplyPreviewController.clear();
        }
        finally
        {
            release.countDown();
            queue.join(10_000L);
        }
        settle();
        assertEquals("new words", orma.messages.all().get(0).text);
        assertEquals(Collections.emptyList(), outcomes);
    }

    /** A text of ours to the person that never left: its edit changes it where it waits, under UNSENT_LOCK. */
    private Message waitingText(final long id, final String text)
    {
        final Message m = new Message();
        m.id = id;
        m.direction = 1;
        m.read = false;
        m.message_id = -1L;
        m.msg_idv3_hash = null;
        m.tox_friendpubkey = PERSON;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = System.currentTimeMillis();
        m.text = text;
        orma.insertIntoMessage(m);
        return m;
    }

    private static void edit(final Message m)
    {
        ChatReplyPreviewController.startEditDirectMessage(ApplicationProvider.getApplicationContext(), m);
    }

    /** The queue of waiting texts sending: it holds UNSENT_LOCK until released, 3 s at most. */
    private static Thread holdQueue(final CountDownLatch release) throws InterruptedException
    {
        final CountDownLatch held = new CountDownLatch(1);
        final Thread queue = new Thread(() -> {
            synchronized (AirChatPanel.UNSENT_LOCK)
            {
                held.countDown();
                try
                {
                    release.await(3, TimeUnit.SECONDS);
                }
                catch (InterruptedException ignored)
                {
                }
            }
        }, "test-queue");
        queue.start();
        assertTrue(held.await(10, TimeUnit.SECONDS));
        return queue;
    }

    /** The saves asked so far have ended and told the main thread. */
    private static void settle() throws Exception
    {
        HelperMessageEdit.SAVE_THREAD.submit(() -> {
        }).get(20, TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
    }
}
