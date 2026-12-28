package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Message;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.ToLongFunction;

/**
 * KHANDAQ (0.2.56): a file picked to send is copied into the outgoing folder before toxcore may offer it, and
 * for a large video that copy takes many seconds. Its entry stands in the chat from Send on, its row flagged
 * {@code ft_outgoing_preparing} (MessageListActivity.prepare_outgoing_file); this class holds what the copy
 * does meanwhile and the rules around it:
 * <ul>
 * <li>the copy is written to a hidden part file next to its reserved place and moved onto that place only once
 * it is complete, so the path the row names never holds half a file ({@link #copy});</li>
 * <li>no transfer starts from a row whose copy is not complete ({@link #isReadyToOffer});</li>
 * <li>how far each running copy is, and its cancel, by message id ({@link Registry});</li>
 * <li>a caption goes once the copies of its Send have ended, and only when one of their files was queued
 * ({@link Batch});</li>
 * <li>KHANDAQ (MED-25, docs/MEDIA-METADATA.md): the whole part of a photo or a video sent as media is cleaned before
 * it takes its place, and takes a media item's name ({@link Finish}, OutgoingMedia.finish).</li>
 * <li>KHANDAQ (QA 20.12.2026, after #1905): a row read before its copy ended and handed to the chat after it is put
 * right as the list takes it ({@link SettledRows}).</li>
 * </ul>
 * Nothing here touches Android, so the JVM tests run it as the phone does.
 */
final class OutgoingFilePreparation
{
    /** The copies running in this process. */
    static final Registry ACTIVE = new Registry();

    /**
     * KHANDAQ (QA 20.12.2026, after #1905): the rows of a person's files whose copy ended in this process
     * (MessageListActivity.queue_prepared_outgoing_file), for MessagelistAdapter; a group's are GroupOutgoingCopy's.
     */
    static final SettledRows<Message, DirectSettled> SETTLED = new SettledRows<>(row -> row.id);

    /** Bytes read and written per step; a cancel is seen between two steps. */
    static final int CHUNK_BYTES = 256 * 1024;

    /** While a copy runs, its entry is drawn again at most this often. */
    static final long PROGRESS_INTERVAL_MS = 200L;

    private static final String PART_SUFFIX = ".part";

    private OutgoingFilePreparation()
    {
    }

    enum Outcome
    {
        DONE,
        CANCELLED,
        FAILED,
        /**
         * KHANDAQ (MED-25): a photo or a video that cannot be sent as media (docs/MEDIA-METADATA.md section 6): no copy
         * goes; the send offers it as a file (OutgoingMedia.offerAsFile).
         */
        REFUSED
    }

    /** How a copy ended, and the bytes it wrote. */
    static final class Result
    {
        final Outcome outcome;
        final long bytes;
        /** KHANDAQ (MED-25): where a complete copy lies: its reserved place, or a media item's name in its folder. */
        final File file;
        /** KHANDAQ (MED-25): the bytes of the copy are not those read (metadata went): a hash of them is not theirs. */
        final boolean changed;

        Result(final Outcome outcome, final long bytes)
        {
            this(outcome, bytes, null, false);
        }

        Result(final Outcome outcome, final long bytes, final File file, final boolean changed)
        {
            this.outcome = outcome;
            this.bytes = bytes;
            this.file = file;
            this.changed = changed;
        }
    }

    /**
     * KHANDAQ (MED-25): what becomes of the whole part file of a copy before it takes its place: a photo or a video sent
     * as media is cleaned where it lies (OutgoingMedia.finish).
     */
    interface Finish
    {
        Finished apply(File part) throws IOException;

        /**
         * KHANDAQ (task 55): as above, given the copy's job and its progress, for a finish that takes long (a video
         * recorded here made smaller, VideoShrink): its bar goes on, and Cancel stops it.
         */
        default Finished apply(final File part, final Job job, final ProgressListener progress) throws IOException
        {
            return apply(part);
        }
    }

    /** KHANDAQ (MED-25): what a {@link Finish} made of a part. */
    static final class Finished
    {
        /** Not to go as media, nor as it is: the send offers it as a file. */
        final boolean refused;
        /** Its bytes changed. */
        final boolean changed;
        /** "photo" or "video" for a media item's name, null to keep the reserved name. */
        final String stem;
        final String extension;

        private Finished(final boolean refused, final boolean changed, final String stem, final String extension)
        {
            this.refused = refused;
            this.changed = changed;
            this.stem = stem;
            this.extension = extension;
        }

        /** Not media (a document, a voice note): as it is, under its name. */
        static Finished asItIs()
        {
            return new Finished(false, false, null, null);
        }

        /** Media, cleaned ({@code changed} when that changed a byte), named by {@code stem} unless it is null. */
        static Finished media(final boolean changed, final String stem, final String extension)
        {
            return new Finished(false, changed, ((stem == null) || (extension == null)) ? null : stem, extension);
        }

        static Finished refused()
        {
            return new Finished(true, false, null, null);
        }
    }

    /** Tries for a media item's name when the one drawn is taken in the folder of the copy. */
    private static final int NAME_TRIES = 8;

    /** Told the bytes copied so far after every step, on the copying thread. */
    interface ProgressListener
    {
        void copied(long bytes);
    }

    /**
     * The part file of a copy: in the copy's own folder, hidden and named after its message. A copy's name never
     * starts with a dot (HelperFiletransfer.outgoing_copy_file_name), so the two cannot meet, and the part's name
     * stays short however long the picked name is.
     */
    static File partFileFor(final File copy, final long messageId)
    {
        return new File(copy.getParentFile(), "." + messageId + PART_SUFFIX);
    }

    /**
     * Whether toxcore may be offered this outgoing file: only once its copy is complete. The row's flag says so
     * across restarts; a copy of this process that still runs says so before the flag is cleared.
     */
    static boolean isReadyToOffer(final boolean preparingFlag, final boolean copyRunning)
    {
        return !preparingFlag && !copyRunning;
    }

    /**
     * Copies {@code in} into {@code part}, then moves {@code part} onto {@code copy}, the place reserved for it
     * (created empty when the copy was claimed). Any end but DONE leaves no part file; {@code copy} is then the
     * caller's to remove. A cancel stops the copy between two steps; a copy longer than {@code limitBytes}, an
     * empty one and one that cannot be read or written fail.
     */
    static Result copy(final InputStream in, final File part, final File copy, final long limitBytes,
                       final Job job, final ProgressListener progress)
    {
        return copy(in, part, copy, limitBytes, job, progress, null);
    }

    /**
     * As above; KHANDAQ (MED-25) {@code finish}, when not null, runs on the whole part before it takes its place: a
     * photo or a video sent as media is cleaned (docs/MEDIA-METADATA.md), and moved onto a media item's name in the
     * folder of {@code copy} instead, its reserved place then removed ({@link Result#file}); refused, it ends REFUSED.
     */
    static Result copy(final InputStream in, final File part, final File copy, final long limitBytes,
                       final Job job, final ProgressListener progress, final Finish finish)
    {
        if (job.isCancelled())
        {
            return new Result(Outcome.CANCELLED, 0L);
        }
        boolean moved = false;
        long copied = 0L;
        try
        {
            try (OutputStream out = new FileOutputStream(part))
            {
                final byte[] buffer = new byte[CHUNK_BYTES];
                int read;
                while ((read = in.read(buffer)) != -1)
                {
                    if (job.isCancelled())
                    {
                        return new Result(Outcome.CANCELLED, copied);
                    }
                    if (copied + read > limitBytes)
                    {
                        return new Result(Outcome.FAILED, copied);
                    }
                    out.write(buffer, 0, read);
                    copied += read;
                    job.setCopiedBytes(copied);
                    if (progress != null)
                    {
                        progress.copied(copied);
                    }
                }
            }
            if (job.isCancelled())
            {
                return new Result(Outcome.CANCELLED, copied);
            }
            if (copied < 1L)
            {
                return new Result(Outcome.FAILED, copied);
            }
            final Finished finished = (finish == null) ? null : finish.apply(part, job, progress);
            if ((finished != null) && finished.refused)
            {
                return new Result(Outcome.REFUSED, copied);
            }
            if (job.isCancelled())
            {
                return new Result(Outcome.CANCELLED, copied);
            }
            final long bytes = (finished == null) ? copied : part.length();
            if (bytes < 1L)
            {
                return new Result(Outcome.FAILED, bytes);
            }
            final boolean changed = (finished != null) && finished.changed;
            if ((finished != null) && (finished.stem != null))
            {
                final File named = mediaPlace(copy, finished);
                if (named != null)
                {
                    // Onto the media item's name, which was claimed empty; the reserved place is not the copy's now.
                    try
                    {
                        Files.move(part.toPath(), named.toPath(), StandardCopyOption.REPLACE_EXISTING,
                                   StandardCopyOption.ATOMIC_MOVE);
                    }
                    catch (IOException | RuntimeException e)
                    {
                        //noinspection ResultOfMethodCallIgnored
                        named.delete();
                        throw e;
                    }
                    moved = true;
                    //noinspection ResultOfMethodCallIgnored
                    copy.delete();
                    return new Result(Outcome.DONE, bytes, named, changed);
                }
            }
            // One rename in the same folder: the reserved place goes from empty to complete, never in between.
            Files.move(part.toPath(), copy.toPath(), StandardCopyOption.ATOMIC_MOVE);
            moved = true;
            return new Result(Outcome.DONE, bytes, copy, changed);
        }
        catch (IOException | RuntimeException e)
        {
            return new Result(Outcome.FAILED, copied);
        }
        finally
        {
            if (!moved)
            {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    /**
     * KHANDAQ (MED-25): a media item's name in the folder of {@code copy}, claimed empty so that no other copy is
     * written over; the reserved name itself when it has that form already and the extension. Null when none could be
     * claimed: the copy keeps its reserved place.
     */
    private static File mediaPlace(final File copy, final Finished finished) throws IOException
    {
        final String name = copy.getName();
        if (OutgoingMedia.isMediaName(name) && name.startsWith(finished.stem + "_")
            && name.endsWith("." + finished.extension))
        {
            return null;
        }
        for (int attempt = 0; attempt < NAME_TRIES; attempt++)
        {
            final File named = new File(copy.getParentFile(), OutgoingMedia.mediaName(finished.stem,
                                                                                        finished.extension));
            if (named.createNewFile())
            {
                return named;
            }
        }
        return null;
    }

    /** One copy: how far it is, of how much, and whether it was cancelled. */
    static final class Job
    {
        final long messageId;
        final long expectedBytes;
        private final Batch batch;
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private volatile long copiedBytes;

        Job(final long messageId, final long expectedBytes, final Batch batch)
        {
            this.messageId = messageId;
            this.expectedBytes = expectedBytes;
            this.batch = batch;
        }

        long copiedBytes()
        {
            return copiedBytes;
        }

        void setCopiedBytes(final long bytes)
        {
            copiedBytes = bytes;
        }

        boolean isCancelled()
        {
            return cancelled.get();
        }

        void cancel()
        {
            cancelled.set(true);
        }

        /** Its file is queued for the transfer: the caption of its Send may follow it. */
        void markQueued()
        {
            if (batch != null)
            {
                batch.fileQueued();
            }
        }
    }

    /** The copies that run, by message id. */
    static final class Registry
    {
        private final Map<Long, Job> jobs = new ConcurrentHashMap<>();
        private final AtomicLong lastSentMs = new AtomicLong();
        private volatile Batch openBatch;

        /**
         * The sent time of a new entry: now, or one millisecond after the entry made before when now is not
         * later. The entries of one Send are written within the same millisecond at times, and both the chat
         * and the transfer queue order them by this time.
         */
        long sentTimestamp(final long nowMs)
        {
            return lastSentMs.accumulateAndGet(nowMs, (last, now) -> Math.max(now, last + 1L));
        }

        /** A copy begins for this message; it belongs to the Send being dispatched, if there is one. */
        Job begin(final long messageId, final long expectedBytes)
        {
            final Batch batch = openBatch;
            final Job job = new Job(messageId, expectedBytes, batch);
            if (batch != null)
            {
                batch.fileAdded();
            }
            jobs.put(messageId, job);
            return job;
        }

        Job get(final long messageId)
        {
            return jobs.get(messageId);
        }

        boolean isRunning(final long messageId)
        {
            return jobs.containsKey(messageId);
        }

        /** Asks the copy of this message to stop; false when none runs. */
        boolean cancel(final long messageId)
        {
            final Job job = jobs.get(messageId);
            if (job == null)
            {
                return false;
            }
            job.cancel();
            return true;
        }

        /** The copy of this message is over, whichever way it ended. */
        void end(final long messageId)
        {
            jobs.remove(messageId);
        }

        /** The copies begun until {@link #closeBatch} belong to one Send. */
        Batch openBatch()
        {
            final Batch batch = new Batch();
            openBatch = batch;
            return batch;
        }

        void closeBatch(final Batch batch)
        {
            if (openBatch == batch)
            {
                openBatch = null;
            }
        }

        /**
         * A file of the Send being dispatched could not go at all, before any copy (its chat names no friend of
         * toxcore): it counts in its Send as one that failed, so the caption written for it does not go alone.
         */
        void refuseFile()
        {
            final Batch batch = openBatch;
            if (batch != null)
            {
                batch.fileAdded();
            }
        }
    }

    /** A row as a reader saw it before its copy ended, and how the end left it. */
    interface SettledRow<R>
    {
        /** Whether {@code row} was read before the copy ended. */
        boolean readBefore(R row);

        /** {@code row}, read before the copy ended, takes what the end wrote. */
        void putRight(R row);
    }

    /**
     * KHANDAQ (QA 20.12.2026, the 0.2.115 pass on Android 11, after #1905): the rows whose copy's end changed them, by
     * id, the latest last. A row read before the end and handed to the list after the end had drawn the row again
     * named the reserved place, where no file is once the copy took a media item's name, and a person's was still
     * preparing: the photo stood blank, a file kept the bar of its copy and its Cancel.
     * add_single_message_from_messge_id and its group's twin read the row at once, then wait for the chat while the
     * preview is in front (its fragment is null until onResume); a load of the log may read before the copy ends and
     * show after it. The list puts such a row right as it takes it ({@link #settle}): add_item, add_list_clear,
     * update_item.
     */
    static final class SettledRows<R, S extends SettledRow<R>>
    {
        /** How many rows are kept: a row read before its copy ended comes to the list within seconds. */
        static final int KEPT = 32;

        private final ToLongFunction<R> idOf;
        private final Map<Long, S> rows = Collections.synchronizedMap(new LinkedHashMap<Long, S>(16, 0.75f, false)
        {
            @Override
            protected boolean removeEldestEntry(final Map.Entry<Long, S> eldest)
            {
                return size() > KEPT;
            }
        });

        SettledRows(final ToLongFunction<R> idOf)
        {
            this.idOf = idOf;
        }

        /** The row of this id as its copy's end left it; null when none is kept. */
        S get(final long id)
        {
            return rows.get(id);
        }

        void put(final long id, final S settled)
        {
            rows.put(id, settled);
        }

        void remove(final long id)
        {
            rows.remove(id);
        }

        /** For a test: none kept. */
        void clear()
        {
            rows.clear();
        }

        /** A row as the list takes it: one read before its copy ended is put right, any other stays as it is. */
        void settle(final R row)
        {
            if ((row == null) || rows.isEmpty())
            {
                return;
            }
            final S settled = rows.get(idOf.applyAsLong(row));
            if ((settled != null) && settled.readBefore(row))
            {
                settled.putRight(row);
            }
        }

        /** {@link #settle} for each row of a log the list takes. */
        void settleAll(final List<R> log)
        {
            if ((log == null) || rows.isEmpty())
            {
                return;
            }
            for (final R row : log)
            {
                settle(row);
            }
        }
    }

    /**
     * KHANDAQ (QA 20.12.2026, after #1905): a person's file whose copy ended. Read before, its row was preparing at the
     * reserved place; the end queued it, under a media item's name and with its line when the copy took one.
     */
    static final class DirectSettled implements SettledRow<Message>
    {
        final String readPath;
        final String path;
        final String text;

        DirectSettled(final String readPath, final String path, final String text)
        {
            this.readPath = readPath;
            this.path = path;
            this.text = text;
        }

        @Override
        public boolean readBefore(final Message row)
        {
            return row.ft_outgoing_preparing && Objects.equals(row.filename_fullpath, readPath);
        }

        @Override
        public void putRight(final Message row)
        {
            row.filename_fullpath = path;
            row.text = text;
            row.ft_outgoing_preparing = false;
            row.ft_outgoing_queued = true;
        }
    }

    /** The files of one Send, for the caption that follows them. */
    static final class Batch
    {
        private final AtomicInteger files = new AtomicInteger();
        private final AtomicInteger queued = new AtomicInteger();

        void fileAdded()
        {
            files.incrementAndGet();
        }

        void fileQueued()
        {
            queued.incrementAndGet();
        }

        /**
         * Whether the caption goes, asked once the copies of its Send have ended. It goes when one of their
         * files was queued; when every one of them was cancelled or failed, or could not go at all
         * ({@link Registry#refuseFile}), it is dropped with them. A Send whose files needed no copy (Saved
         * Messages, a file refused at once and said so) sends it as before.
         */
        boolean captionGoes()
        {
            return files.get() == 0 || queued.get() > 0;
        }
    }

    /** Whether a running copy's entry is drawn again now: the first time, then at most every interval. */
    static final class ProgressThrottle
    {
        private boolean drawn;
        private long lastMs;

        boolean due(final long nowMs)
        {
            if (drawn && (nowMs - lastMs) < PROGRESS_INTERVAL_MS)
            {
                return false;
            }
            drawn = true;
            lastMs = nowMs;
            return true;
        }
    }
}
