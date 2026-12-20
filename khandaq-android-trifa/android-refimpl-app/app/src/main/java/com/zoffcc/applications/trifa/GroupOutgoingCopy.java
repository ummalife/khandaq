package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (task 14): our file to a group stands in the chat from Send on, as a file to a person does since 0.2.56.
 * Its row was written only once the picked file had been copied into the outgoing folder, so a video of 150 MB
 * showed nothing in the chat for tens of seconds. Now the row is written first and drawn as preparing, with the
 * bar of the copy and a Cancel (AirFileEntry.applyGroupState), and the copy follows it on the thread that stages
 * the file (OutgoingAttachmentQueue). The copy is OutgoingFilePreparation's: a hidden part file, moved onto the
 * row's path only once complete.
 * <p>
 * A row whose copy did not end, the app having stopped meanwhile, carries a mark in the key/value table (no schema
 * change, as NgcGroupFileTransfer's pending sends) and is taken away at the next start with what there is of its
 * copy: the picked file's address is not kept, so the copy cannot go on.
 */
final class GroupOutgoingCopy
{
    private static final String TAG = "GroupOutgoingCopy";

    /** The copies running in this process, by the id of their group message row. */
    static final OutgoingFilePreparation.Registry ACTIVE = new OutgoingFilePreparation.Registry();

    /** g_opts key prefix ("kqngcprep_" + row id) of a row whose copy has not ended yet. */
    static final String PREPARING_PREFIX = "kqngcprep_";
    /** keyLike pattern of PREPARING_PREFIX: its "_" escaped, as LIKE reads it as any character. */
    private static final String PREPARING_LIKE = "kqngcprep\\_%";

    /** How many rows {@link #SETTLED} keeps: a row read before its copy ended comes to the list within seconds. */
    static final int SETTLED_KEPT = 32;
    /**
     * KHANDAQ (QA 20.12.2026, the 0.2.115 pass on Android 11, after #1905): the rows whose copy took another name or
     * size ({@link #renamed}, {@link #complete}), by id, the latest last. A row read before that and handed to the list
     * after complete() had drawn the row again still named the reserved place, where no file is: the photo stood blank.
     * add_single_group_message_from_messge_id reads the row at once, then waits for the list while the preview is in
     * front (the fragment is null until onResume), and a load of the log may read before the copy ends and show after
     * it. The list puts such a row right as it takes it ({@link #settle}). Not private only so that a test can
     * empty it.
     */
    static final Map<Long, Settled> SETTLED = Collections.synchronizedMap(
            new LinkedHashMap<Long, Settled>(16, 0.75f, false)
            {
                @Override
                protected boolean removeEldestEntry(final Map.Entry<Long, Settled> eldest)
                {
                    return size() > SETTLED_KEPT;
                }
            });

    private GroupOutgoingCopy()
    {
    }

    /** A row as a reader saw it before its copy ended (the reserved place, the size given at Send), and as it is. */
    static final class Settled
    {
        final String readPath;
        final long readSize;
        final String fileName;
        final String path;
        final String text;
        final long size;

        Settled(final String readPath, final long readSize, final GroupMessage now)
        {
            this.readPath = readPath;
            this.readSize = readSize;
            this.fileName = now.file_name;
            this.path = now.filename_fullpath;
            this.text = now.text;
            this.size = now.filesize;
        }

        /** Whether {@code row} was read before the copy ended: it names the reserved place at the size of then. */
        boolean readBefore(final GroupMessage row)
        {
            return Objects.equals(row.filename_fullpath, readPath) && (row.filesize == readSize);
        }
    }

    /** How a copy ended, and the size of a picked file found over the cap while it was copied (-1 when not). */
    static final class Ended
    {
        final OutgoingFilePreparation.Result result;
        final long tooLargeBytes;

        Ended(final OutgoingFilePreparation.Result result, final long tooLargeBytes)
        {
            this.result = result;
            this.tooLargeBytes = tooLargeBytes;
        }
    }

    /**
     * Copies the picked file onto {@code copy}, the path of the row {@code m} already written, while the row shows
     * the copy; the copy is limited to the cap of a group file. Runs on the calling thread, the staging one. The
     * row's mark is set for the copy and taken off at its end, whichever it is. A file whose provider gave no size
     * and that is over the cap is read to its end, without being written, so that its refusal says its size.
     */
    static Ended copy(final GroupMessage m, final String filepath, final String filename, final File copy,
                      final long expectedBytes)
    {
        return copy(m, filepath, filename, copy, expectedBytes, null);
    }

    /**
     * As above; KHANDAQ (MED-25, docs/MEDIA-METADATA.md) {@code finish} makes a photo or a video sent as media of the
     * whole copy before it takes its place (OutgoingMedia.finish), null for a file, which goes as it is.
     */
    static Ended copy(final GroupMessage m, final String filepath, final String filename, final File copy,
                      final long expectedBytes, final OutgoingFilePreparation.Finish finish)
    {
        final long cap = OutgoingFileLimit.capBytes(true);
        final OutgoingFilePreparation.Job job = ACTIVE.begin(m.id, Math.max(0L, expectedBytes));
        HelperGeneric.set_g_opts(PREPARING_PREFIX + m.id, "1");
        OutgoingFilePreparation.Result result = new OutgoingFilePreparation.Result(OutgoingFilePreparation.Outcome.FAILED,
                                                                                   0L);
        long tooLarge = -1L;
        try (CountingInput in = CountingInput.of(HelperFiletransfer.open_outgoing_copy_source(filepath, filename)))
        {
            if (in != null)
            {
                if (hashesWhileCopied(expectedBytes, LargeFileRules.GROUP_V2_SEND))
                {
                    in.hashing();
                }
                result = OutgoingFilePreparation.copy(in, OutgoingFilePreparation.partFileFor(copy, m.id), copy, cap,
                                                      job, bytes -> HelperGroup.notify_group_file_prepare_progress(
                                                              m.group_identifier, m.msg_id_hash), finish);
                if ((result.outcome == OutgoingFilePreparation.Outcome.FAILED) && (in.count > cap))
                {
                    tooLarge = in.sizeToEnd(job);
                }
                // KHANDAQ (MED-25): not when cleaning changed the bytes read: their hash is read from the copy instead
                // (LargeFileOffer.hashesFor).
                if ((result.outcome == OutgoingFilePreparation.Outcome.DONE) && in.ended && (in.digest != null)
                    && !result.changed
                    && (NgcGroupFileTransfer.versionOf(result.bytes) == NgcGroupFileTransfer.VERSION_V2))
                {
                    // KHANDAQ (task 14): the hash its v2 offer names, taken from the bytes copied, not read again.
                    GroupFileHashes.put(GroupFileHashes.G_OPTS, m.group_identifier, m.msg_id_hash,
                                        new GroupFileHashes.Pair(in.digest.digest(), LargeFileOffer.NO_NOTICE));
                }
            }
        }
        catch (Throwable t)
        {
            // Opening the picked file failed, or closing it after the copy: the result says which.
            Log.i(TAG, "copy:EE:" + t.getMessage());
        }
        finally
        {
            // The mark goes before the copy leaves the registry, and came after it entered: a start that sees the
            // mark and then no copy running (discardUnfinished) finds the mark gone when it looks again.
            HelperGeneric.del_g_opts(PREPARING_PREFIX + m.id);
            ACTIVE.end(m.id);
        }
        Log.i(TAG, "copy:id=" + m.id + " " + result.outcome + " bytes=" + result.bytes + " over=" + tooLarge);
        return new Ended(result, tooLarge);
    }

    /**
     * KHANDAQ (task 14): whether the copy of a file of {@code expectedBytes} takes its SHA-256 as it goes: with v2
     * sending on ({@code v2Send}, LargeFileRules.GROUP_V2_SEND), a file that may be over 200 MiB, which goes as the v2
     * offer with its hash (docs/LARGE-FILES.md section 3), and one whose size the provider did not give. A smaller one,
     * and any with v2 sending off, costs no hash.
     */
    static boolean hashesWhileCopied(final long expectedBytes, final boolean v2Send)
    {
        return v2Send && ((expectedBytes <= 0L) || (NgcGroupFileTransfer.versionOf(expectedBytes)
                                                    == NgcGroupFileTransfer.VERSION_V2));
    }

    /** The picked file, its bytes counted as they are read. */
    static final class CountingInput extends FilterInputStream
    {
        long count;
        /** Its end was read: with no byte before it, the file is empty, not one that could not be read. */
        boolean ended;
        /** The SHA-256 of the bytes read so far, once {@link #hashing} asked for it. */
        java.security.MessageDigest digest;

        private CountingInput(final InputStream in)
        {
            super(in);
        }

        /** Null for no stream: a provider can give none (audit #21). */
        static CountingInput of(final InputStream in)
        {
            return (in == null) ? null : new CountingInput(in);
        }

        /** From now on the bytes read go into {@link #digest} too. */
        CountingInput hashing()
        {
            digest = GroupFileHashes.sha256();
            return this;
        }

        @Override
        public int read() throws IOException
        {
            final int b = super.read();
            if (b >= 0)
            {
                count++;
                if (digest != null)
                {
                    digest.update((byte) b);
                }
            }
            else
            {
                ended = true;
            }
            return b;
        }

        @Override
        public int read(final byte[] b, final int off, final int len) throws IOException
        {
            final int n = super.read(b, off, len);
            if (n > 0)
            {
                count += n;
                if (digest != null)
                {
                    digest.update(b, off, n);
                }
            }
            else if (n < 0)
            {
                ended = true;
            }
            return n;
        }

        @Override
        public long skip(final long n) throws IOException
        {
            if (digest != null)
            {
                // A hash needs every byte: skipped ones are read.
                final byte[] buffer = new byte[(int) Math.min(OutgoingFilePreparation.CHUNK_BYTES, Math.max(1L, n))];
                final int k = read(buffer, 0, (int) Math.min(buffer.length, Math.max(0L, n)));
                return Math.max(0, k);
            }
            final long k = super.skip(n);
            if (k > 0L)
            {
                count += k;
            }
            return k;
        }

        /** Reads on to the end and gives the bytes of the whole stream; -1 once the copy was cancelled. */
        long sizeToEnd(final OutgoingFilePreparation.Job job) throws IOException
        {
            final byte[] buffer = new byte[OutgoingFilePreparation.CHUNK_BYTES];
            while (read(buffer) != -1)
            {
                if (job.isCancelled())
                {
                    return -1L;
                }
            }
            return count;
        }
    }

    /** Whether the row of this id is still in the database: it may have been deleted while its copy ran. */
    static boolean rowStands(final long id)
    {
        try
        {
            return orma.selectFromGroupMessage().idEq(id).count() > 0;
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /** A copy that did not end: what there is of it and its row go, and the row leaves the chat. Any thread. */
    static void drop(final GroupMessage m, final String copyPath)
    {
        HelperFiletransfer.delete_unfinished_outgoing_copy(copyPath, m.id);
        SETTLED.remove(m.id);
        // A reply to it, written while it was copied, says it was deleted.
        HelperReply.rememberDeletedReplyTarget(m);
        try
        {
            orma.deleteFromGroupMessage().idEq(m.id).execute();
            ChatBadgeBook.groupMessageGone(m.group_identifier, m.id); // task 19 B: its marks go with it
        }
        catch (Exception e)
        {
            Log.i(TAG, "drop:EE:" + e.getMessage());
        }
        AirRepository.onGroupMessageDeleted(m.group_identifier);
        onMain(() -> {
            final GroupMessageListFragment fragment = MainActivity.group_message_list_fragment;
            if ((fragment != null) && (fragment.adapter != null))
            {
                fragment.adapter.remove_item(m);
            }
        });
    }

    /**
     * KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 7): the row of a photo or a video whose copy went under a media
     * item's name ({@code file}) takes that name, and {@code text}, its line of a file with it. Before {@link #complete}.
     */
    static void renamed(final GroupMessage m, final File file, final String text)
    {
        // As the row was read until now (the reserved place), for a reader that hands it to the list late (SETTLED).
        final Settled before = SETTLED.get(m.id);
        final String readPath = (before != null) ? before.readPath : m.filename_fullpath;
        final long readSize = (before != null) ? before.readSize : m.filesize;
        m.file_name = file.getName();
        m.filename_fullpath = file.getAbsolutePath();
        m.text = text;
        try
        {
            orma.updateGroupMessage().idEq(m.id).file_name(m.file_name).filename_fullpath(m.filename_fullpath)
                .text(text).execute();
            SETTLED.put(m.id, new Settled(readPath, readSize, m));
        }
        catch (Exception e)
        {
            Log.i(TAG, "renamed:EE:" + e.getMessage());
        }
    }

    /**
     * The copy is complete: its row is drawn again whole, with the picture of the file now there. When the copy's
     * size is not the one the provider gave at Send, the row takes it first. Any thread.
     * <p>
     * KHANDAQ (QA, 20.12.2026): the list holds the row as it read it at Send (add_single_group_message_from_messge_id),
     * an object of its own. A copy that went under a media item's name ({@link #renamed}) at the size the photo was
     * picked with was drawn again from that object, at the reserved place where no file is: the photo stood blank in
     * the group until the chat was opened again. So the row read back always takes the place of the one shown, and
     * then the row is drawn whole: to the list (update_item) a row of the same size is only a step of a transfer.
     */
    static void complete(final GroupMessage m, final long bytes, final String text)
    {
        final Settled before = SETTLED.get(m.id);
        final String readPath = (before != null) ? before.readPath : m.filename_fullpath;
        final long readSize = (before != null) ? before.readSize : m.filesize;
        if (bytes != m.filesize)
        {
            m.filesize = bytes;
            m.text = text;
            try
            {
                orma.updateGroupMessage().idEq(m.id).filesize(bytes).text(text).execute();
            }
            catch (Exception e)
            {
                Log.i(TAG, "complete:EE:" + e.getMessage());
            }
        }
        try
        {
            final List<GroupMessage> rows = orma.selectFromGroupMessage().idEq(m.id).toList();
            if ((rows != null) && !rows.isEmpty())
            {
                // KHANDAQ (QA 20.12.2026): before the list is told, so that a row read before and handed to it late
                // is put right (settle). A row as it was read needs nothing.
                final GroupMessage now = rows.get(0);
                final Settled settled = new Settled(readPath, readSize, now);
                if (settled.readBefore(now))
                {
                    SETTLED.remove(m.id);
                }
                else
                {
                    SETTLED.put(m.id, settled);
                }
            }
            final GroupMessageListFragment fragment = MainActivity.group_message_list_fragment;
            if ((rows != null) && !rows.isEmpty() && (fragment != null) && (m.group_identifier != null)
                && m.group_identifier.equalsIgnoreCase(fragment.current_group_id))
            {
                fragment.modify_message(rows.get(0));
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "complete:read:EE:" + e.getMessage());
        }
        HelperGroup.refresh_group_file_row(m.group_identifier, m.msg_id_hash);
    }

    /**
     * KHANDAQ (QA 20.12.2026): a row as the list takes it (GroupMessagelistAdapter: add_item, add_list_clear,
     * update_item). One read before its copy ended, which names the reserved place at the size of then, takes its
     * copy's name, line and size; any other row stays as it is. Main thread.
     */
    static void settle(@Nullable final GroupMessage row)
    {
        if ((row == null) || SETTLED.isEmpty())
        {
            return;
        }
        final Settled settled = SETTLED.get(row.id);
        if ((settled != null) && settled.readBefore(row))
        {
            row.file_name = settled.fileName;
            row.filename_fullpath = settled.path;
            row.text = settled.text;
            row.filesize = settled.size;
        }
    }

    /** {@link #settle} for each row of a log the list takes. */
    static void settleAll(@Nullable final List<GroupMessage> rows)
    {
        if ((rows == null) || SETTLED.isEmpty())
        {
            return;
        }
        for (final GroupMessage row : rows)
        {
            settle(row);
        }
    }

    /**
     * At start, the rows whose copy the end of the last run cut short, with what there is of their copies. A copy
     * that runs now keeps its row.
     */
    static void discardUnfinished()
    {
        try
        {
            final List<TRIFADatabaseGlobalsNew> marks =
                    orma.selectFromTRIFADatabaseGlobalsNew().keyLike(PREPARING_LIKE).toList();
            if (marks == null)
            {
                return;
            }
            for (final TRIFADatabaseGlobalsNew mark : marks)
            {
                final long id = rowIdOf(mark == null ? null : mark.key);
                if (id < 0L || ACTIVE.isRunning(id) || (HelperGeneric.get_g_opts(mark.key) == null))
                {
                    // A copy of this process runs, or it ended since the marks were read.
                    continue;
                }
                final List<GroupMessage> rows = orma.selectFromGroupMessage().idEq(id).toList();
                if ((rows != null) && !rows.isEmpty())
                {
                    Log.i(TAG, "discardUnfinished:id=" + id);
                    drop(rows.get(0), rows.get(0).filename_fullpath);
                }
                HelperGeneric.del_g_opts(mark.key);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "discardUnfinished:EE:" + e.getMessage());
        }
    }

    /** The row id a mark names, -1 for a key that is not one. */
    static long rowIdOf(final String key)
    {
        if ((key == null) || !key.startsWith(PREPARING_PREFIX))
        {
            return -1L;
        }
        try
        {
            final long id = Long.parseLong(key.substring(PREPARING_PREFIX.length()));
            return (id > 0L) ? id : -1L;
        }
        catch (NumberFormatException e)
        {
            return -1L;
        }
    }

    private static void onMain(final Runnable r)
    {
        if (Looper.myLooper() == Looper.getMainLooper())
        {
            r.run();
            return;
        }
        final Handler handler = (MainActivity.main_handler_s != null) ? MainActivity.main_handler_s
                                                                      : new Handler(Looper.getMainLooper());
        handler.post(r);
    }
}
