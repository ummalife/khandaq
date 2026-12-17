package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongConsumer;

/**
 * KHANDAQ (ANR, 16.12.2026): what the row of a person's file draws from the database and the store, read off the main
 * thread. The binding of such a row (ChatTransferProgressHelper.applyDirect, AirFileEntry.applyDirectState) asked on
 * the main thread, at every bind, every progress payload and every second of a file under way (EntryRefresh): whether
 * the file is whole (is_message_file_complete: its FileDB row and its length in the store, iocipher's own database when
 * the store is encrypted, which the writer of a file coming in holds), whether it plays, its FileDB size and its
 * Filetransfer row, some of them twice. The load of a chat's log reads them for its newest files (keep, on the load's
 * worker); a row takes them from here (of) and asks a fresh read on READER when they are old; a read that changes what
 * the row offers (decidesAs) draws it again whole (redraw_row: its holder, and the facts its actions were made from,
 * bound anew), one that moves only its bytes draws its progress (redraw_progress_only). A file with no facts yet is
 * drawn from its message's own fields (guessed) until its read comes, in milliseconds; a tap on an action of such a
 * drawing acts only once the facts, read then, say what the guess said (whenKnown).
 */
final class FileRowFacts
{
    /** Facts of a file not yet whole older than this are read again when a row asks for them. */
    static final long FRESH_MS = 250L;
    /** The newest files of a loaded log whose facts its load reads. */
    static final int KEPT_AT_LOAD = 50;
    /** Beyond this many files kept, the facts start again (another chat's are of no use here). */
    private static final int KEPT_AT_MOST = 2000;

    /** The one thread that reads the facts asked from the main thread. */
    static final ExecutorService READER = Executors.newSingleThreadExecutor(work -> {
        final Thread thread = new Thread(work, "kq-file-facts");
        thread.setDaemon(true);
        return thread;
    });

    private static final ConcurrentHashMap<Long, Facts> KEPT = new ConcurrentHashMap<>();
    /** The messages whose read is asked and not done. */
    private static final Set<Long> ASKED = ConcurrentHashMap.newKeySet();
    /** Draws the progress of the row of a message again, on the main thread: the chat in front's progress payload. */
    static volatile LongConsumer redraw = FileRowFacts::redrawInChat;
    /**
     * Draws the row of a message again whole, on the main thread: its holder bound anew, with the actions it offers
     * made from the facts known now (17.12.2026 walk: a row of a file that came while the chat was open was bound from
     * a guess, its read drew only its progress, and Accept, made from the guess, did nothing at every tap).
     */
    static volatile LongConsumer redrawWhole = FileRowFacts::redrawWholeInChat;

    /** What one read found of the file of a message, for the message as it was then (its key). */
    static final class Facts
    {
        @Nullable
        final OrmaDatabase of;
        final long messageId;
        final long filedbId;
        final long filetransferId;
        @Nullable
        final String path;
        /** HelperFiletransfer.is_message_file_complete. */
        final boolean complete;
        /** HelperFiletransfer.isMediaFileReadyForPlayback of its path. */
        final boolean playable;
        /** The size its FileDB row records, or 0. */
        final long storedSize;
        /** How many Filetransfer rows its transfer id has (one, or none). */
        final int transfers;
        /** Its Filetransfer row, or null. */
        @Nullable
        final Filetransfer transfer;
        /** Drawn from the message's own fields, not read. */
        final boolean guessed;
        final long readAtMs;

        Facts(@Nullable final OrmaDatabase of, final Message m, final boolean complete, final boolean playable,
              final long storedSize, final int transfers, @Nullable final Filetransfer transfer, final boolean guessed,
              final long readAtMs)
        {
            this.of = of;
            this.messageId = m.id;
            this.filedbId = m.filedb_id;
            this.filetransferId = m.filetransfer_id;
            this.path = m.filename_fullpath;
            this.complete = complete;
            this.playable = playable;
            this.storedSize = storedSize;
            this.transfers = transfers;
            this.transfer = transfer;
            this.guessed = guessed;
            this.readAtMs = readAtMs;
        }

        /** Of this message as it is now, in the profile open now. */
        boolean isOf(final Message m)
        {
            return (of == TrifaToxService.orma) && (messageId == m.id) && (filedbId == m.filedb_id)
                   && (filetransferId == m.filetransfer_id) && Objects.equals(path, m.filename_fullpath);
        }

        /** Whole, with no transfer left: nothing of it changes while its message stays as it is. */
        boolean isFinal()
        {
            return !guessed && complete && (transfer == null);
        }

        /** HelperFiletransfer.get_filetransfer_filesize_from_id: its transfer's size, -1 with no one row. */
        long transferSize()
        {
            return ((transfers == 1) && (transfer != null)) ? transfer.filesize : -1L;
        }

        /** What a row draws of it is the same. */
        boolean drawsAs(@Nullable final Facts other)
        {
            return (other != null) && (guessed == other.guessed) && decidesAs(other)
                   && (storedSize == other.storedSize) && (transferSize() == other.transferSize())
                   && ((transfer == null) || ((transfer.current_position == other.transfer.current_position)
                                              && (transfer.transfer_start_ts == other.transfer.transfer_start_ts)));
        }

        /** What a row offers to do with it (Accept, Cancel, Retry, Save) is decided the same. */
        boolean decidesAs(@Nullable final Facts other)
        {
            if ((other == null) || (complete != other.complete) || (playable != other.playable)
                || (transfers != other.transfers) || ((transfer == null) != (other.transfer == null)))
            {
                return false;
            }
            final Filetransfer a = transfer;
            final Filetransfer b = other.transfer;
            return (a == null) || (((a.file_number >= 0) == (b.file_number >= 0))
                                   && ((a.current_position > 0) == (b.current_position > 0))
                                   && ((a.current_position >= a.filesize) == (b.current_position >= b.filesize)));
        }
    }

    private FileRowFacts()
    {
    }

    /**
     * The facts of the file of m for the row that draws it, on the main thread: the kept ones of m as it is now, read
     * again on READER when they are old; with none, a guess from m's own fields (guessed), and a read is asked.
     */
    static Facts of(final Message m)
    {
        final Facts kept = KEPT.get(m.id);
        if ((kept != null) && kept.isOf(m))
        {
            if (!kept.isFinal() && (System.currentTimeMillis() - kept.readAtMs > FRESH_MS))
            {
                ask(m);
            }
            return kept;
        }
        ask(m);
        return guess(m);
    }

    /** The facts of m a row was drawn from just now, with no read asked. */
    static Facts drawnFrom(final Message m)
    {
        final Facts kept = KEPT.get(m.id);
        return ((kept != null) && kept.isOf(m)) ? kept : guess(m);
    }

    /**
     * The guess for a file with no facts yet: whole when its FileDB row is there (a file of theirs gets it once it is
     * whole), no transfer row. A finished file is drawn so; a file under way says it moves until its read comes.
     */
    static Facts guess(final Message m)
    {
        final boolean whole = (m.filedb_id != -1);
        return new Facts(TrifaToxService.orma, m, whole, whole, 0L, 0, null, true, 0L);
    }

    /**
     * Whether the file of m is whole (is_message_file_complete), for a row that draws it: on the main thread from its
     * facts (of), elsewhere read now.
     */
    static boolean complete(final Message m)
    {
        return (Looper.myLooper() == Looper.getMainLooper()) ? of(m).complete
                                                             : HelperFiletransfer.is_message_file_complete(m);
    }

    /**
     * The facts of m read now, on the caller's thread: the database and the store, as the row read them before.
     * Off the main thread, but for a tap on a row drawn from a guess (whenKnown).
     */
    static Facts read(final Message m)
    {
        final OrmaDatabase db = TrifaToxService.orma;
        final boolean complete = HelperFiletransfer.is_message_file_complete(m);
        final boolean playable = HelperFiletransfer.isMediaFileReadyForPlayback(m.filename_fullpath);
        long storedSize = 0L;
        if ((db != null) && (m.filedb_id > 0))
        {
            try
            {
                final List<FileDB> files = db.selectFromFileDB().idEq(m.filedb_id).toList();
                final FileDB file = ((files == null) || files.isEmpty()) ? null : files.get(0);
                storedSize = (file == null) ? 0L : Math.max(0L, file.filesize);
            }
            catch (Exception e)
            {
                storedSize = 0L;
            }
        }
        int transfers = 0;
        Filetransfer transfer = null;
        if ((db != null) && (m.filetransfer_id > 0))
        {
            try
            {
                final List<Filetransfer> rows = db.selectFromFiletransfer().idEq(m.filetransfer_id).toList();
                transfers = (rows == null) ? 0 : rows.size();
                transfer = (transfers > 0) ? rows.get(0) : null;
            }
            catch (Exception e)
            {
                transfers = 0;
                transfer = null;
            }
        }
        return new Facts(db, m, complete, playable, storedSize, transfers, transfer, false,
                         System.currentTimeMillis());
    }

    /** The facts of the newest files of a log just loaded, read on the load's worker. */
    static void keep(@Nullable final List<Message> loaded)
    {
        if (loaded == null)
        {
            return;
        }
        int kept = 0;
        for (int i = loaded.size() - 1; (i >= 0) && (kept < KEPT_AT_LOAD); i--)
        {
            final Message m = loaded.get(i);
            if ((m == null) || (m.TRIFA_MESSAGE_TYPE != TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value))
            {
                continue;
            }
            kept++;
            final Facts known = KEPT.get(m.id);
            if ((known != null) && known.isOf(m) && known.isFinal())
            {
                continue;
            }
            try
            {
                put(read(copyOf(m)));
            }
            catch (Throwable ignored)
            {
                // a file not read is read when its row asks (of)
            }
        }
    }

    /**
     * A tap on an action of a row drawn from facts: it acts when they were read, or when the facts known now decide as
     * the guess did; else the row is drawn again from them and the tap does nothing, so no action goes by a guess.
     * Facts not read since are read on the tap's thread, the main one: a tap is rare.
     */
    static void whenKnown(final Message m, final Facts drawn, final Runnable work)
    {
        if (!drawn.guessed)
        {
            work.run();
            return;
        }
        final Facts kept = KEPT.get(m.id);
        final Facts now;
        if ((kept != null) && kept.isOf(m)
            && (kept.isFinal() || (System.currentTimeMillis() - kept.readAtMs <= FRESH_MS)))
        {
            now = kept;
        }
        else
        {
            now = read(copyOf(m));
            put(now);
        }
        if (now.decidesAs(drawn))
        {
            work.run();
        }
        else
        {
            redrawWhole.accept(m.id);
        }
    }

    /**
     * A read of the facts of m on READER, unless one is asked already. A read that changes what m's row drew (the facts
     * kept of m as it is, else its guess) draws the row again: whole when it changes what the row offers, else its
     * progress.
     */
    private static void ask(final Message m)
    {
        if (!ASKED.add(m.id))
        {
            return;
        }
        final Message asked = copyOf(m);
        try
        {
            READER.execute(() -> {
                try
                {
                    final Facts read = read(asked);
                    final Facts was = put(read);
                    final Facts drawn = ((was != null) && was.isOf(asked)) ? was : guess(asked);
                    if (!read.drawsAs(drawn))
                    {
                        final LongConsumer again = read.decidesAs(drawn) ? redraw : redrawWhole;
                        new Handler(Looper.getMainLooper()).post(() -> again.accept(asked.id));
                    }
                }
                catch (Throwable ignored)
                {
                    // read() keeps what it could not read as none; with no main looper (a JVM test) nothing draws
                }
                finally
                {
                    ASKED.remove(asked.id);
                }
            });
        }
        catch (Throwable rejected)
        {
            ASKED.remove(asked.id);
        }
    }

    /** Keeps read as the facts of its message; the facts it replaces, or null. */
    @Nullable
    private static Facts put(final Facts read)
    {
        if (KEPT.size() > KEPT_AT_MOST)
        {
            KEPT.clear();
        }
        return KEPT.put(read.messageId, read);
    }

    /** The fields of m a read needs, apart from m, which the list's rows share with the main thread. */
    private static Message copyOf(final Message m)
    {
        final Message c = new Message();
        c.id = m.id;
        c.filedb_id = m.filedb_id;
        c.filetransfer_id = m.filetransfer_id;
        c.filename_fullpath = m.filename_fullpath;
        c.TRIFA_MESSAGE_TYPE = m.TRIFA_MESSAGE_TYPE;
        return c;
    }

    private static void redrawInChat(final long messageId)
    {
        final MessagelistAdapter rows = rowsInChat();
        if (rows != null)
        {
            rows.redraw_progress_only(messageId);
        }
    }

    private static void redrawWholeInChat(final long messageId)
    {
        final MessagelistAdapter rows = rowsInChat();
        if (rows != null)
        {
            rows.redraw_row(messageId);
        }
    }

    @Nullable
    private static MessagelistAdapter rowsInChat()
    {
        final MessageListFragment chat = MainActivity.message_list_fragment;
        return (chat == null) ? null : chat.adapter;
    }
}
