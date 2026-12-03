package com.zoffcc.applications.trifa;

import android.os.Looper;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 4): a copy into Saved Messages that a person starts on the main thread
 * runs off it (SavedMessagesCopy): a slow stream does not hold the main thread, a long copy says that it saves, and
 * its outcome, a failure too, comes back on the main thread in the words a share to Saved Messages says. The paths
 * that start one on the main thread go through it (the source, comments left out).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SavedMessagesCopyTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final long WAIT_S = 10L;

    @Test
    public void a_slow_copy_holds_no_main_thread_and_says_that_it_saves() throws Exception
    {
        final Thread main = Thread.currentThread();
        final CountDownLatch open = new CountDownLatch(1);
        final CountDownLatch copied = new CountDownLatch(1);
        final AtomicReference<Thread> copier = new AtomicReference<>();
        final List<String> said = new ArrayList<>();
        final List<Long> outcomes = new ArrayList<>();
        final List<Thread> outcomeThreads = new ArrayList<>();

        final long started = System.nanoTime();
        SavedMessagesCopy.start(() -> {
            copier.set(Thread.currentThread());
            try
            {
                // A file of 1 MB from a stream that gives nothing until it is let go, then 64 KiB a read.
                return drain(new SlowStream(open, 1_000_000));
            }
            finally
            {
                copied.countDown();
            }
        }, () -> said.add("saving"), outcome -> {
            outcomes.add(outcome);
            outcomeThreads.add(Thread.currentThread());
        });
        // Back at once, the copy still waiting for its stream.
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 500L);
        assertEquals(1L, copied.getCount());

        // A second on, it still copies: it says that it saves.
        idle(SavedMessagesCopy.SAY_SAVING_AFTER_MS);
        assertEquals(1, said.size());
        assertTrue(outcomes.isEmpty());

        open.countDown();
        assertTrue(copied.await(WAIT_S, TimeUnit.SECONDS));
        assertNotSame(main, copier.get());
        awaitPosted(outcomes);
        assertEquals(1, outcomes.size());
        assertEquals(1_000_000L, (long) outcomes.get(0));
        assertSame(main, outcomeThreads.get(0));
        assertEquals(1, said.size());
    }

    @Test
    public void a_quick_copy_says_nothing_and_a_failed_one_hands_back_its_failure() throws Exception
    {
        final List<String> said = new ArrayList<>();
        final List<Long> outcomes = new ArrayList<>();
        SavedMessagesCopy.start(() -> 7L, () -> said.add("saving"), outcomes::add);
        awaitPosted(outcomes);
        idle(2L * SavedMessagesCopy.SAY_SAVING_AFTER_MS);
        assertEquals(7L, (long) outcomes.get(0));
        assertTrue("a copy over before a second says nothing", said.isEmpty());

        SavedMessagesCopy.start(() -> -1L, () -> { }, outcomes::add);
        awaitPosted(outcomes, 2);
        assertEquals(-1L, (long) outcomes.get(1));

        SavedMessagesCopy.start(() -> {
            throw new IllegalStateException("the provider went");
        }, () -> { }, outcomes::add);
        awaitPosted(outcomes, 3);
        assertEquals(-1L, (long) outcomes.get(2));
    }

    @Test
    public void the_caption_of_a_send_waits_for_its_copies_into_saved_messages() throws Exception
    {
        // after_outgoing_file_preparations queues on the thread of the copies: what is queued after one runs after it.
        final CountDownLatch open = new CountDownLatch(1);
        final List<String> order = Collections.synchronizedList(new ArrayList<>());
        final List<Long> outcomes = new ArrayList<>();
        SavedMessagesCopy.start(() -> {
            final long bytes = drain(new SlowStream(open, 300_000));
            order.add("file");
            return bytes;
        }, () -> { }, outcomes::add);
        final CountDownLatch captioned = new CountDownLatch(1);
        SavedMessagesCopy.OUTGOING_COPIES.execute(() -> {
            order.add("caption");
            captioned.countDown();
        });
        assertFalse(captioned.await(200L, TimeUnit.MILLISECONDS));
        open.countDown();
        assertTrue(captioned.await(WAIT_S, TimeUnit.SECONDS));
        assertEquals(Arrays.asList("file", "caption"), order);
        awaitPosted(outcomes);

        final String chat = flat(code("MessageListActivity.java"));
        assertTrue(chat.contains("OUTGOING_COPY_EXEC = SavedMessagesCopy.OUTGOING_COPIES;"));
        final String after = flat(body(code("MessageListActivity.java"), "static void after_outgoing_file_preparations("));
        assertTrue(after.contains("OUTGOING_COPY_EXEC.execute(() -> OUTGOING_FILE_MAIN.post(then));"));
    }

    @Test
    public void a_failed_copy_says_the_words_of_a_share_to_saved_messages() throws Exception
    {
        // The words a share to Saved Messages says today, the count of the files that failed and of all.
        assertTrue(flat(body(code("FavoritesChatHelper.java"), "static String copyFailedWords(")).contains(
                "return context.getString(R.string.share_favorites_failed, failed, files);"));
        assertTrue(flat(code("ShareActivity.java")).contains("app.getString(R.string.share_favorites_failed,"));
        final String[][] languages = {
                {"values", "Could not save 1 of 1 files to Saved Messages"},
                {"values-ru", "Не удалось сохранить в «Избранное» файлов: 1 из 1"},
                {"values-ar", "تعذّر حفظ 1 من 1 من الملفات في «الرسائل المحفوظة»"},
                {"values-zh-rCN", "有 1 个文件（共 1 个）未能保存到收藏夹"},
        };
        for (final String[] language : languages)
        {
            final String format = string(read(RES + language[0] + "/strings.xml"), "share_favorites_failed",
                                         language[0]);
            assertEquals(language[0], language[1], String.format(Locale.ROOT, format, 1, 1));
        }
    }

    @Test
    public void the_main_thread_never_copies_a_picked_or_forwarded_file() throws Exception
    {
        final String favorites = code("FavoritesChatHelper.java");
        // One copy in the whole helper, in copyAndWrite.
        assertEquals(1, count(favorites, "copy_outgoing_file_to_sdcard_dir("));
        assertTrue(flat(body(favorites, "private static long copyAndWrite(")).contains(
                "copy_outgoing_file_to_sdcard_dir(filepath, filename, size);"));

        final String picked = flat(body(favorites, "static long sendPickedFile("));
        assertTrue(picked.contains("if (!SavedMessagesCopy.onMainThread()) { return sendLocalOutgoingFile("));
        final int start = picked.indexOf("SavedMessagesCopy.start(");
        assertTrue(start > 0);
        assertTrue(picked.indexOf("copyAndWrite(") > start);
        assertTrue(picked.indexOf("copyFailedWords(app, 1, 1)") > start);
        // The reply and the album item are taken on the main thread, as the send was made.
        assertTrue(picked.indexOf("HelperFileReply.takeForDirectFile(CHAT_ID);") < start);
        assertTrue(picked.indexOf("MediaAlbumSend.writingItem();") < start);

        final String forward = flat(body(favorites, "private static void forwardFromIds("));
        final int forwardStart = forward.indexOf("SavedMessagesCopy.start(");
        assertTrue(forwardStart > 0);
        assertTrue(forward.indexOf("forwardDirectMessageFileToFavorites(") > forwardStart);
        assertTrue(forward.indexOf("forwardGroupMessageFileToFavorites(") > forwardStart);
        assertEquals(1, count(forward, "forwardDirectMessageFileToFavorites("));
        assertEquals(1, count(forward, "forwardGroupMessageFileToFavorites("));
        assertTrue(flat(body(favorites, "private static void forwarded(")).contains(
                "AirComposerNotice.say(copyFailedWords(context, unsaid - savedFiles, files), true);"));

        // A file picked in Saved Messages takes that way; a file of the app's own (a voice note) has no uri.
        assertTrue(flat(code("MessageListActivity.java")).contains(
                "if (uri != null) { return FavoritesChatHelper.sendPickedFile(c, filepath, filename, file_size,"
                + " update_message_view); } return FavoritesChatHelper.sendLocalOutgoingFile(c, filepath, filename,"
                + " file_size, update_message_view);"));
    }

    /** Reads it all, as a copy does; the bytes read. */
    private static long drain(final InputStream in)
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buffer = new byte[64 * 1024];
        try (InputStream stream = in)
        {
            for (int n = stream.read(buffer); n >= 0; n = stream.read(buffer))
            {
                out.write(buffer, 0, n);
            }
        }
        catch (IOException e)
        {
            return -1L;
        }
        return out.size();
    }

    /** {@code size} bytes, the first read waiting until {@code open} is let go. */
    private static final class SlowStream extends InputStream
    {
        private final CountDownLatch open;
        private long left;

        SlowStream(final CountDownLatch open, final long size)
        {
            this.open = open;
            this.left = size;
        }

        @Override
        public int read() throws IOException
        {
            final byte[] one = new byte[1];
            return (read(one, 0, 1) < 0) ? -1 : (one[0] & 0xff);
        }

        @Override
        public int read(final byte[] b, final int off, final int len) throws IOException
        {
            try
            {
                if (!open.await(WAIT_S, TimeUnit.SECONDS))
                {
                    throw new IOException("never let go");
                }
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
            if (left <= 0L)
            {
                return -1;
            }
            final int n = (int) Math.min(len, left);
            left -= n;
            return n;
        }
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    /** Waits for the outcome the worker posts to the main thread, and runs it there. */
    private static void awaitPosted(final List<Long> outcomes) throws InterruptedException
    {
        awaitPosted(outcomes, 1);
    }

    private static void awaitPosted(final List<Long> outcomes, final int count) throws InterruptedException
    {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_S);
        while ((outcomes.size() < count) && (System.nanoTime() < deadline))
        {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10L);
        }
        assertFalse("no outcome came back", outcomes.size() < count);
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }

    private static String string(final String strings, final String name, final String language)
    {
        final Matcher found = Pattern.compile("<string name=\"" + name + "\">([^<]*)</string>").matcher(strings);
        assertTrue(language + " has no " + name, found.find());
        return found.group(1);
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    private static String flat(final String text)
    {
        return text.replaceAll("\\s+", " ").replace("( ", "(").replace(" )", ")");
    }

    private static String code(final String file) throws Exception
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + JAVA + file);
            if (f.isFile())
            {
                return AntispamOnRequestTest.code(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            }
        }
        throw new AssertionError(file + " not found from " + new File("").getAbsolutePath());
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            if (text.charAt(i) == '{')
            {
                depth++;
            }
            else if (text.charAt(i) == '}' && --depth == 0)
            {
                return text.substring(at, i + 1);
            }
        }
        throw new AssertionError(head + " has no end");
    }
}
