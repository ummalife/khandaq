package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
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
import java.util.function.LongConsumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (ANR, 16.12.2026): the row of a person's file asked the database (FileDB, Filetransfer) and the store on the
 * main thread at every bind, every progress payload and every second of a file under way. FileRowFacts reads them off
 * it: the load of the log for its newest files, READER for a row whose facts are old or missing; a row with none is
 * drawn from its message and drawn again when its read comes, whole when the read changes what it offers; a tap on an
 * action of such a drawing acts only when the facts say the same. 17.12.2026 (the emulator walk): a row of a file that
 * came while the chat was open was bound from a guess, its read drew only its progress, and its Accept, made from the
 * guess, did nothing at every tap until the chat was opened again.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FileRowFactsTest
{
    private static final String MAIN_SRC = "src/main/java/com/zoffcc/applications/trifa/";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** The profile's tables in memory, with the asks of FileDB and Filetransfer and their threads. */
    private static final class AskedOrma extends InMemoryOrma
    {
        final List<Thread> askedOn = new CopyOnWriteArrayList<>();

        @Override
        public FileDB selectFromFileDB()
        {
            askedOn.add(Thread.currentThread());
            return super.selectFromFileDB();
        }

        @Override
        public Filetransfer selectFromFiletransfer()
        {
            askedOn.add(Thread.currentThread());
            return super.selectFromFiletransfer();
        }

        int askedOnMain()
        {
            int n = 0;
            for (final Thread t : askedOn)
            {
                n += (t == Looper.getMainLooper().getThread()) ? 1 : 0;
            }
            return n;
        }
    }

    private OrmaDatabase before;
    private LongConsumer redrawBefore;
    private LongConsumer redrawWholeBefore;
    private MessageListFragment chatBefore;
    private AskedOrma db;
    private final List<Long> redrawn = new CopyOnWriteArrayList<>();
    private final List<Long> redrawnWhole = new CopyOnWriteArrayList<>();
    private static long nextId = 9_100L;

    @Before
    public void open()
    {
        before = TrifaToxService.orma;
        redrawBefore = FileRowFacts.redraw;
        redrawWholeBefore = FileRowFacts.redrawWhole;
        chatBefore = MainActivity.message_list_fragment;
        db = new AskedOrma();
        TrifaToxService.orma = db;
        FileRowFacts.redraw = redrawn::add;
        FileRowFacts.redrawWhole = redrawnWhole::add;
    }

    @After
    public void close()
    {
        FileRowFacts.redraw = redrawBefore;
        FileRowFacts.redrawWhole = redrawWholeBefore;
        MainActivity.message_list_fragment = chatBefore;
        TrifaToxService.orma = before;
    }

    @Test
    public void a_bound_file_row_asks_nothing_of_the_database_on_the_main_thread() throws Exception
    {
        final Message moving = underWay(1_000L, 400L, 3L);
        final Thread load = new Thread(() -> FileRowFacts.keep(Collections.singletonList(moving)), "test-load");
        load.start();
        load.join(10_000L);
        assertFalse("the load read them", db.askedOn.isEmpty());

        assertSame(Looper.getMainLooper().getThread(), Thread.currentThread());
        final Context context = RuntimeEnvironment.getApplication();
        final FileRowFacts.Facts facts = FileRowFacts.of(moving);
        assertFalse(facts.guessed);
        assertNotNull(facts.transfer);
        assertEquals(400L, facts.transfer.current_position);
        assertEquals(1_000L, ChatFileBubbleHelper.resolveMessageFileSize(moving));
        assertNotNull(ChatTransferProgressHelper.snapshotFromMessage(context, moving, false));
        ChatTransferProgressHelper.directCallbacks(context, null, moving, false);
        assertEquals("FileDB or Filetransfer asked on the main thread", 0, db.askedOnMain());

        // The caption rule asks whether a file of theirs is whole, at every bind of it and of the text after it.
        final Message here = theirsHere();
        assertTrue(FileRowFacts.complete(here));
        ChatCaptionHelper.file_shows_inline_media(context, here);
        assertEquals("FileDB asked on the main thread by the caption rule", 0, db.askedOnMain());
        settle();
        // Off the main thread it reads: a file whose FileDB row is there but whose bytes are not is not whole, though
        // its guess (by the FileDB row) says it is.
        final Message notWhole = theirsHere();
        final boolean[] fromWorker = {true};
        final Throwable[] failed = {null};
        final Thread worker = new Thread(() -> {
            try
            {
                fromWorker[0] = FileRowFacts.complete(notWhole);
            }
            catch (Throwable e)
            {
                failed[0] = e;
            }
        }, "test-worker");
        worker.start();
        worker.join(10_000L);
        assertNull(failed[0]);
        assertFalse("off the main thread it reads", fromWorker[0]);
        assertTrue(FileRowFacts.guess(notWhole).complete);
        assertEquals(0, db.askedOnMain());
    }

    @Test
    public void with_no_facts_a_row_draws_from_its_message_and_its_read_draws_it_again() throws Exception
    {
        final Message moving = underWay(2_000L, 500L, 4L);
        final FileRowFacts.Facts guessed = FileRowFacts.of(moving);
        assertTrue(guessed.guessed);
        assertFalse(guessed.complete);
        assertNull(guessed.transfer);
        settle();
        assertEquals("FileDB or Filetransfer asked on the main thread", 0, db.askedOnMain());
        assertEquals("the read found a transfer the guess had not: drawn whole", Collections.singletonList(moving.id),
                     redrawnWhole);
        assertTrue(redrawn.isEmpty());
        final FileRowFacts.Facts read = FileRowFacts.of(moving);
        assertFalse(read.guessed);
        assertEquals(500L, read.transfer.current_position);

        // A message changed since (its file stored) has no facts: a guess again, whole by its FileDB row. Its read is
        // weighed against that guess, which the row drew, not against the facts of the message before: drawn whole.
        moving.filedb_id = 77L;
        final FileRowFacts.Facts changed = FileRowFacts.of(moving);
        assertTrue(changed.guessed);
        assertTrue(changed.complete);
        settle();
        assertEquals(Arrays.asList(moving.id, moving.id), redrawnWhole);

        // A read that offers what its guess offered draws the progress only.
        final Message none = new Message();
        none.id = ++nextId;
        none.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        none.filedb_id = -1L;
        none.filetransfer_id = -1L;
        FileRowFacts.of(none);
        settle();
        assertEquals(Collections.singletonList(none.id), redrawn);
        assertEquals(Arrays.asList(moving.id, moving.id), redrawnWhole);
    }

    @Test
    public void facts_of_a_whole_file_stay_and_others_are_read_again_when_old_and_drawn_again_when_changed()
        throws Exception
    {
        final Message whole = wholeFile();
        final Message moving = underWay(3_000L, 100L, 5L);
        final Thread load = new Thread(() -> FileRowFacts.keep(java.util.Arrays.asList(whole, moving)), "test-load");
        load.start();
        load.join(10_000L);
        assertTrue(FileRowFacts.of(whole).isFinal());
        settle();
        final int reads = db.askedOn.size();
        Thread.sleep(FileRowFacts.FRESH_MS + 50L);

        assertFalse(FileRowFacts.of(whole).guessed);
        settle();
        assertEquals("a whole file is not read again", reads, db.askedOn.size());

        FileRowFacts.of(moving);
        settle();
        assertTrue("an old file under way is read again", db.askedOn.size() > reads);
        assertTrue("the same facts draw nothing again", redrawn.isEmpty() && redrawnWhole.isEmpty());

        db.updateFiletransfer().idEq(moving.filetransfer_id).current_position(900L).execute();
        Thread.sleep(FileRowFacts.FRESH_MS + 50L);
        FileRowFacts.of(moving);
        settle();
        assertEquals("moved bytes draw the progress", Collections.singletonList(moving.id), redrawn);
        assertTrue("and nothing whole", redrawnWhole.isEmpty());
        assertEquals(900L, FileRowFacts.of(moving).transfer.current_position);

        db.updateFiletransfer().idEq(moving.filetransfer_id).current_position(3_000L).execute();
        Thread.sleep(FileRowFacts.FRESH_MS + 50L);
        FileRowFacts.of(moving);
        settle();
        assertEquals("all its bytes change what it offers: drawn whole", Collections.singletonList(moving.id),
                     redrawnWhole);
        assertEquals(0, db.askedOnMain());
    }

    @Test
    public void a_tap_on_a_row_drawn_from_a_guess_acts_only_when_the_facts_say_the_same() throws Exception
    {
        final List<String> done = new ArrayList<>();

        // The guess says no transfer; the file has one: the tap does nothing, and the row is drawn again.
        final Message moving = underWay(4_000L, 100L, 6L);
        final FileRowFacts.Facts guessed = FileRowFacts.guess(moving);
        FileRowFacts.whenKnown(moving, guessed, () -> done.add("cancel"));
        assertTrue(done.isEmpty());
        assertEquals("drawn whole, its actions made anew", Collections.singletonList(moving.id), redrawnWhole);
        assertFalse("read at the tap", FileRowFacts.drawnFrom(moving).guessed);

        // The guess says what the facts say: the tap acts.
        final Message none = new Message();
        none.id = ++nextId;
        none.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        none.filedb_id = -1L;
        none.filetransfer_id = -1L;
        FileRowFacts.whenKnown(none, FileRowFacts.guess(none), () -> done.add("retry"));
        assertEquals(Collections.singletonList("retry"), done);

        // Drawn from facts read before: the tap acts, with nothing read.
        final int reads = db.askedOn.size();
        FileRowFacts.whenKnown(moving, FileRowFacts.drawnFrom(moving), () -> done.add("accept"));
        assertEquals(java.util.Arrays.asList("retry", "accept"), done);
        assertEquals(reads, db.askedOn.size());
        settle();
    }

    @Test
    public void a_row_bound_before_its_facts_accepts_at_the_first_tap_once_its_read_comes() throws Exception
    {
        // The chat in front, with its real adapter: what a read draws goes through MessagelistAdapter.
        FileRowFacts.redraw = redrawBefore;
        FileRowFacts.redrawWhole = redrawWholeBefore;
        final Message offered = underWay(5_000L, 0L, 7L);
        offered.ft_accepted = false;
        final MessageListFragment chat = new MessageListFragment();
        chat.adapter = new MessagelistAdapter(RuntimeEnvironment.getApplication(),
                                              new ArrayList<>(Collections.singletonList(offered)));
        MainActivity.message_list_fragment = chat;
        final List<Object> payloads = new ArrayList<>();
        final FileRowFacts.Facts[] drawn = new FileRowFacts.Facts[1];
        chat.adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver()
        {
            @Override
            public void onItemRangeChanged(final int start, final int count, @Nullable final Object payload)
            {
                payloads.add((payload == null) ? "whole" : payload);
                if (payload == null)
                {
                    // A whole bind makes the row's actions anew, as the holder does (directCallbacks, accept()).
                    drawn[0] = FileRowFacts.drawnFrom(offered);
                }
            }
        });

        // The file comes while the chat is open: its row is bound before any read of it.
        drawn[0] = FileRowFacts.drawnFrom(offered);
        FileRowFacts.of(offered);
        assertTrue(drawn[0].guessed);
        settle();
        assertEquals(Collections.singletonList("whole"), payloads);

        final List<String> done = new ArrayList<>();
        FileRowFacts.whenKnown(offered, drawn[0], () -> done.add("accept"));
        assertEquals("Accept acts at the first tap", Collections.singletonList("accept"), done);

        // Its bytes come: the progress only, the row and its actions stay.
        db.updateFiletransfer().idEq(offered.filetransfer_id).current_position(100L).execute();
        Thread.sleep(FileRowFacts.FRESH_MS + 50L);
        FileRowFacts.of(offered);
        settle();
        assertEquals("the first bytes change what it offers", Arrays.asList("whole", "whole"), payloads);
        db.updateFiletransfer().idEq(offered.filetransfer_id).current_position(900L).execute();
        Thread.sleep(FileRowFacts.FRESH_MS + 50L);
        FileRowFacts.of(offered);
        settle();
        assertEquals(Arrays.asList("whole", "whole", MessagelistAdapter.PAYLOAD_TRANSFER_PROGRESS), payloads);
        assertEquals(0, db.askedOnMain());
    }

    @Test
    public void every_action_of_a_persons_file_row_waits_for_the_facts_of_a_guess() throws IOException
    {
        final String progress = bare(read("ChatTransferProgressHelper.java"));
        final String callbacks = progress.substring(progress.indexOf("staticCallbacksdirectCallbacks("),
                                                    progress.indexOf("staticCallbacksgroupCallbacks("));
        assertTrue(callbacks.contains("finalFileRowFacts.Factsdrawn=FileRowFacts.drawnFrom(message);"));
        assertEquals("Cancel and Retry", 2, count(callbacks, "FileRowFacts.whenKnown(message,drawn,()->{"));
        assertTrue(progress.contains("if(!facts.guessed&&!outgoing&&(snap.phase==Phase.TRANSFERRING"));
        assertTrue(progress.contains("if(!facts.guessed){HelperFiletransfer.kick_stalled_outgoing_send(message);}"));

        final String waiting = bare(read("MessageListHolder_file_incoming_state_pause_not_yet_accepted.java"));
        assertTrue(waiting.contains("publicvoidaccept(){FileRowFacts.whenKnown(message,drawn,()->{"
                                    + "accept_incoming_filetransfer(message);});}"));
        final String finished = bare(read("MessageListHolder_file_incoming_state_cancel.java"));
        assertTrue(finished.contains("publicvoidsave(finalViewanchor){FileRowFacts.whenKnown(message2,drawn,()->{"
                                     + "ask_export(anchor,message2);});}"));
        assertTrue(finished.contains("publicvoidshare(finalViewanchor){FileRowFacts.whenKnown(message2,drawn,()->{"
                                     + "AirFileEntry.share("));
    }

    /** A file of theirs under way: no FileDB row, a Filetransfer row of size and position. */
    private Message underWay(final long size, final long position, final long fileNumber)
    {
        final Filetransfer ft = new Filetransfer();
        ft.filesize = size;
        ft.current_position = position;
        ft.file_number = fileNumber;
        ft.transfer_start_ts = System.currentTimeMillis();
        ft.id = db.insertIntoFiletransfer(ft); // the table gives the id
        final Message m = new Message();
        m.id = ++nextId;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.filedb_id = -1L;
        m.filetransfer_id = ft.id;
        m.ft_accepted = true;
        return m;
    }

    /**
     * A file of theirs drawn as here: its FileDB row, no transfer left; its bytes are not (no size recorded, no path,
     * so that is_message_file_complete asks no store of a JVM).
     */
    private Message theirsHere()
    {
        final FileDB file = new FileDB();
        file.path_name = folder.getRoot().getAbsolutePath() + "/";
        file.file_name = "here-" + (++nextId) + ".jpg";
        file.filesize = 0L;
        file.id = db.insertIntoFileDB(file);
        final Message m = new Message();
        m.id = ++nextId;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.filedb_id = file.id;
        m.filetransfer_id = -1L;
        m.filename_fullpath = null;
        return m;
    }

    /** A file of ours, whole in a plain file, with no transfer left. */
    private Message wholeFile() throws IOException
    {
        final File file = folder.newFile("whole-" + (++nextId) + ".bin");
        Files.write(file.toPath(), "the bytes of a whole file".getBytes(StandardCharsets.UTF_8));
        final Message m = new Message();
        m.id = ++nextId;
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.filedb_id = -1L;
        m.filetransfer_id = -1L;
        m.filename_fullpath = file.getAbsolutePath();
        return m;
    }

    /** The reads asked so far are done, and what they posted to the main thread ran. */
    private static void settle() throws Exception
    {
        FileRowFacts.READER.submit(() -> {
        }).get(20, TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static int count(final String text, final String part)
    {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    private static String bare(final String code)
    {
        final StringBuilder b = new StringBuilder();
        for (final String line : code.split("\n"))
        {
            if (!line.trim().startsWith("//"))
            {
                b.append(line.replaceAll("\\s+", ""));
            }
        }
        return b.toString();
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + MAIN_SRC + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new IOException(name);
    }
}
