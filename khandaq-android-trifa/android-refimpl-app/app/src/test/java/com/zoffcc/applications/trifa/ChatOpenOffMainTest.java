package com.zoffcc.applications.trifa;

import android.os.Looper;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out" at a chat's open): on an emulator a chat opened while
 * one write of 3.6 s held the database's one connection stood 3.2 s in MessageListFragment.onCreateView, which read
 * what was unread and cleared the "new" flags on the main thread, as onResume did again; both counted the log for a
 * value nobody read, and MessageListActivity.onResume read four g_opts flags of a one-time date migration at every
 * open. What is unread is read, and the flags cleared, with the log on the load's worker now (read_front); the
 * migration runs once at the profile's start.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatOpenOffMainTest
{
    private static final String PERSON = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";
    private static final long T = 1_795_870_000_000L;

    /** The profile's tables in memory, each ask of Message and g_opts kept with the thread that made it. */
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
        public Message selectFromMessage()
        {
            asked("select Message");
            return super.selectFromMessage();
        }

        @Override
        public Message updateMessage()
        {
            asked("update Message");
            return super.updateMessage();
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

        /** The asks of the log, in their order. */
        List<String> ofMessages()
        {
            final List<String> found = new ArrayList<>();
            for (final String ask : asks)
            {
                if (ask.endsWith(" Message"))
                {
                    found.add(ask);
                }
            }
            return found;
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
    }

    private OrmaDatabase before;
    private AskedOrma orma;
    private MessageListFragment shownBefore;
    private boolean onScreenBefore;
    private boolean filesBefore;
    private String searchBefore;

    @Before
    public void open()
    {
        before = TrifaToxService.orma;
        orma = new AskedOrma();
        TrifaToxService.orma = orma;
        shownBefore = MainActivity.message_list_fragment;
        onScreenBefore = TRIFAGlobals.global_showing_messageview;
        filesBefore = MessageListFragment.show_only_files;
        searchBefore = MessageListFragment.search_messages_text;
        MessageListFragment.show_only_files = false;
        MessageListFragment.search_messages_text = null;
    }

    @After
    public void close() throws Exception
    {
        // A load a test began ends before the profile goes back.
        settle();
        TrifaToxService.orma = before;
        MainActivity.message_list_fragment = shownBefore;
        TRIFAGlobals.global_showing_messageview = onScreenBefore;
        MessageListFragment.show_only_files = filesBefore;
        MessageListFragment.search_messages_text = searchBefore;
    }

    @Test(timeout = 30_000L)
    public void a_chat_comes_to_the_front_with_no_query_on_the_main_thread() throws Exception
    {
        line(1, false);
        line(2, true);
        line(3, true);
        final MessageListFragment chat = chat();
        final Thread main = Looper.getMainLooper().getThread();
        assertSame(main, Thread.currentThread());

        chat.onResume();
        assertEquals("asked on the main thread", Collections.emptyList(), orma.on(main));

        // On the load's worker: what is unread, then the one reset of the "new" flags, then the log.
        settle();
        assertEquals(orma.asks.toString(), Arrays.asList("select Message", "update Message", "select Message"),
                     orma.ofMessages());
        for (final Message m : orma.messages.all())
        {
            assertFalse("message " + m.id + " is still new", m.is_new);
        }
        assertEquals(Collections.emptyList(), orma.on(main));
    }

    @Test(timeout = 30_000L)
    public void the_files_of_a_chat_take_no_mark_and_their_flags_are_cleared_off_the_main_thread() throws Exception
    {
        line(1, true);
        MessageListFragment.show_only_files = true;
        chat().onResume();
        assertEquals(Collections.emptyList(), orma.on(Looper.getMainLooper().getThread()));
        settle();
        // No read of what is unread: the reset, then the files.
        assertEquals(orma.asks.toString(), Arrays.asList("update Message", "select Message"), orma.ofMessages());
        assertFalse(orma.messages.all().get(0).is_new);
    }

    @Test(timeout = 30_000L)
    public void a_load_of_the_chat_in_front_clears_no_flag() throws Exception
    {
        line(1, true);
        chat().update_all_messages_async(false);
        settle();
        assertEquals(orma.asks.toString(), Collections.singletonList("select Message"), orma.ofMessages());
        assertTrue(orma.messages.all().get(0).is_new);
    }

    @Test
    public void the_screen_of_a_chat_reads_no_g_opts_when_it_opens_or_is_left() throws IOException
    {
        final String activity = read("MessageListActivity.java");
        for (final String part : new String[]{"protected void onCreate(Bundle savedInstanceState)",
                                              "protected void onResume()", "protected void onPause()"})
        {
            final String code = method(activity, part);
            for (final String asks : new String[]{"get_g_opts(", "set_g_opts(", "del_g_opts(", "orma.",
                                                  "ChatDraftHelper.load_", "migrate_old_dates_once("})
            {
                assertFalse(part + " asks " + asks, code.contains(asks));
            }
        }
        // The one-time date migration runs at the profile's start, on the service's thread.
        assertTrue(method(activity, "static void migrate_old_dates_once()").contains("MIGRATE_OLD_MSG_DATE_done"));
        assertTrue(read("TrifaToxService.java").contains("MessageListActivity.migrate_old_dates_once();"));
    }

    private static MessageListFragment chat()
    {
        return new MessageListFragment()
        {
            @Override
            String query_friend_pubkey()
            {
                return PERSON;
            }
        };
    }

    /** A message of the person; {@code fresh}: one that came while the chat was not in front. */
    private void line(final long id, final boolean fresh)
    {
        final Message m = new Message();
        m.id = id;
        m.direction = 0;
        m.is_new = fresh;
        m.tox_friendpubkey = PERSON;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = T + id * 60_000L;
        m.rcvd_timestamp = m.sent_timestamp + 600;
        m.text = "Line " + id;
        orma.insertIntoMessage(m);
    }

    /** The loads begun so far have ended. */
    private static void settle() throws Exception
    {
        MessageListFragment.message_load_executor.submit(() -> {
        }).get(20, TimeUnit.SECONDS);
    }

    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start > 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + "src/main/java/com/zoffcc/applications/trifa/" + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new IOException(name);
    }
}
