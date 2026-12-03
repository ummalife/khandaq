package com.zoffcc.applications.trifa;

import android.content.Context;
import android.util.Log;

import androidx.annotation.WorkerThread;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.zoffcc.applications.trifa.HelperGeneric.display_toast;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (owner task 4): what the menu of a media album does with the whole album (DESIGN-media-albums.md, 1.4 and
 * section 5): Reply and the reactions anchor on item 0, Delete takes every row of it, Download all accepts what is
 * offered, Save all puts what is here into the gallery, Forward sends what is here to Saved Messages as a new album.
 */
final class MediaAlbumActions
{
    private static final String TAG = "trifa.MediaAlbumActions";

    private MediaAlbumActions()
    {
    }

    /**
     * What the menu knows of an album: whether an item of it is here, can be saved (KHANDAQ, task 14, 03.12.2026: one
     * of ours too, as on iOS and the desktop), waits for Accept or failed.
     */
    static void putFacts(final Context context, final MediaAlbumUi.Album album, final AirMessageMenu.Facts facts)
    {
        if ((album == null) || (facts == null))
        {
            return;
        }
        facts.album = true;
        for (final MediaAlbumUi.Cell cell : cells(context, album))
        {
            facts.albumHere |= cell.here;
            facts.albumSavable |= cell.here;
            facts.albumWaiting |= cell.waiting;
            facts.albumFailed |= cell.failedOurs();
        }
    }

    /**
     * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): Send again of the album's menu: each item of ours that failed goes
     * again alone, under its id, as a tap on its cell sends it; one that went is never sent again.
     */
    static void sendAgain(final Context context, final MediaAlbumUi.Album album)
    {
        if (album == null)
        {
            return;
        }
        for (final MediaAlbumUi.Cell cell : cells(context, album))
        {
            if (!cell.failedOurs())
            {
                continue;
            }
            try
            {
                cell.retry(context);
            }
            catch (Exception e)
            {
                android.util.Log.i(TAG, "sendAgain:EE:" + e.getMessage());
            }
        }
    }

    private static List<MediaAlbumUi.Cell> cells(final Context context, final MediaAlbumUi.Album album)
    {
        final List<MediaAlbumUi.Cell> out = new ArrayList<>();
        for (final Object row : album.present())
        {
            out.add(album.group ? MediaAlbumUi.Cell.ofGroup(context, (GroupMessage) row)
                                : MediaAlbumUi.Cell.ofDirect(context, (Message) row));
        }
        return out;
    }

    /**
     * The row a reply to {@code id} names and a reaction to it anchors on: item 0 of the album on screen it is of
     * (5.1, 5.4), else the row itself.
     */
    static long firstItemOf(final boolean group, final long id)
    {
        final MediaAlbumUi.Album album = MediaAlbumUi.albumOf(group, id);
        return (album == null) ? id : album.firstItemId();
    }

    /**
     * Before the selection is deleted (5.3): an album in it is deleted whole, its items, its caption and the copies
     * of its items, each row by its own delete (for everyone: the packet of each item and of the caption).
     */
    static void expandSelectionForDelete()
    {
        expand(MainActivity.selected_group_messages, true);
        expand(MainActivity.selected_messages, false);
    }

    private static void expand(final List<Long> selection, final boolean group)
    {
        if (selection.isEmpty())
        {
            return;
        }
        for (final Long id : new ArrayList<>(selection))
        {
            final MediaAlbumUi.Album album = MediaAlbumUi.albumOf(group, id);
            if (album == null)
            {
                continue;
            }
            for (final long row : album.rowIds())
            {
                if (!selection.contains(row))
                {
                    selection.add(row);
                }
            }
        }
    }

    /** Download all: each item offered and not accepted is accepted (between two people) or fetched (in a group). */
    static void downloadAll(final Context context, final MediaAlbumUi.Album album)
    {
        if (album == null)
        {
            return;
        }
        for (final MediaAlbumUi.Cell cell : cells(context, album))
        {
            if (!cell.waiting)
            {
                continue;
            }
            try
            {
                if (cell.message != null)
                {
                    HelperFiletransfer.accept_incoming_filetransfer_by_person(cell.message);
                }
                else
                {
                    HelperGroup.mark_ngc_manual_download_requested(cell.groupMessage.group_identifier,
                                                                   cell.groupMessage.msg_id_hash);
                    HelperGroup.retry_group_incoming_file_download(cell.groupMessage);
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "downloadAll:EE:" + e.getMessage());
            }
        }
    }

    /** Save all: every item that is here, ours and theirs, goes into the gallery, as Save of one file puts it there. */
    static void saveAll(final Context context, final MediaAlbumUi.Album album)
    {
        if (album == null)
        {
            return;
        }
        save(context, cells(context, album));
    }

    /**
     * KHANDAQ (task 14, 03.12.2026): Save of one file ({@code row}, a Message or a GroupMessage, ours or theirs): the
     * item a viewer shows, or the file of a row whose Save was tapped; put into the gallery the way Save all puts each
     * item there, on every version of Android.
     */
    static void saveOne(final Context context, final Object row)
    {
        final MediaAlbumUi.Cell cell;
        if (row instanceof Message)
        {
            cell = MediaAlbumUi.Cell.ofDirect(context, (Message) row);
        }
        else if (row instanceof GroupMessage)
        {
            cell = MediaAlbumUi.Cell.ofGroup(context, (GroupMessage) row);
        }
        else
        {
            return;
        }
        save(context, Collections.singletonList(cell));
    }

    /** KHANDAQ (task 14, 03.12.2026): what a Save to the phone of one or more files says once it is over. */
    enum Said
    {
        SAVED,
        FAILED,
        /** Each file that went is in the gallery, but one or more of ours was no longer on this phone. */
        MISSING
    }

    /** What a save of {@code saved}, {@code failed} and {@code missing} files says: a failure first, then a file gone. */
    static Said said(final int saved, final int failed, final int missing)
    {
        if (failed > 0)
        {
            return Said.FAILED;
        }
        if (missing > 0)
        {
            return Said.MISSING;
        }
        return (saved > 0) ? Said.SAVED : Said.FAILED;
    }

    /** The words of {@link #said}: a file gone gives how many. */
    static String words(final Context context, final Said said, final int missing)
    {
        switch (said)
        {
            case SAVED:
                return context.getString(R.string.album_saved);
            case MISSING:
                return context.getString(R.string.album_save_gone, missing);
            case FAILED:
            default:
                return context.getString(R.string.air_file_save_failed);
        }
    }

    /**
     * Save all and Save of one item: what of {@code cells} is here, ours and theirs, goes into the gallery, off the
     * main thread; a file of ours no longer on this phone is said as such.
     */
    private static void save(final Context context, final List<MediaAlbumUi.Cell> cells)
    {
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            int saved = 0;
            int failed = 0;
            int missing = 0;
            for (final MediaAlbumUi.Cell cell : cells)
            {
                if (!cell.here)
                {
                    continue;
                }
                try
                {
                    final String path = savedTo(app, cell);
                    if ((path != null) && !path.isEmpty())
                    {
                        saved++;
                    }
                    else
                    {
                        failed++;
                    }
                }
                catch (OwnFileExport.Missing gone)
                {
                    missing++;
                }
            }
            display_toast(words(app, said(saved, failed, missing), missing), false, 0);
        }, "khandaq-album-save").start();
    }

    /**
     * One file into the gallery, on a worker thread: one of ours by the path its message keeps (OwnFileExport), one
     * of theirs from the encrypted store by its row in the file table. Where it went, or null.
     *
     * @throws OwnFileExport.Missing when the file of ours is not on this phone
     */
    @WorkerThread
    static String savedTo(final Context context, final MediaAlbumUi.Cell cell) throws OwnFileExport.Missing
    {
        try
        {
            if (cell.own)
            {
                // A copy still being made is not saved yet: it is said as a failure, to be tried again.
                if ((cell.message != null) && cell.message.ft_outgoing_preparing)
                {
                    return null;
                }
                return OwnFileExport.export(context, cell.path, cell.storageFramework,
                                            (cell.message != null) ? cell.message.text : null);
            }
            if (cell.message != null)
            {
                final Message m = cell.message;
                final List<FileDB> files = orma.selectFromFileDB().idEq(m.filedb_id).toList();
                if (files.isEmpty())
                {
                    return null;
                }
                return HelperGeneric.export_vfs_file_to_public_storage(context, files.get(0).path_name,
                                                                        files.get(0).file_name, m.text);
            }
            final GroupMessage g = cell.groupMessage;
            return HelperGeneric.export_vfs_file_to_public_storage(context, g.path_name, g.file_name);
        }
        catch (OwnFileExport.Missing gone)
        {
            throw gone;
        }
        catch (Exception e)
        {
            Log.i(TAG, "saveAll:EE:" + e.getMessage());
            return null;
        }
    }

    /**
     * Forward (5.2): the items that are here go to Saved Messages as a new album, in the same order, with the caption
     * as its caption; one item goes as a photo or video with the caption after it.
     */
    static void forwardToSaved(final Context context, final MediaAlbumUi.Album album)
    {
        if (album == null)
        {
            return;
        }
        final Context app = context.getApplicationContext();
        final List<Object> rows = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        final List<Boolean> kinds = new ArrayList<>();
        for (final MediaAlbumUi.Cell cell : cells(context, album))
        {
            if (cell.here)
            {
                rows.add((cell.message != null) ? cell.message : cell.groupMessage);
                names.add(nameOf(cell));
                kinds.add(cell.video);
            }
        }
        if (rows.isEmpty())
        {
            return;
        }
        final String caption = album.captionText(context);
        new Thread(() -> {
            final boolean refresh = FavoritesChatHelper.shouldRefreshFavoritesMessageView();
            final MediaAlbum.Plan plan = MediaAlbumSend.planForNames(names, kinds, caption);
            int sent = 0;
            for (int index = 0; index < rows.size(); index++)
            {
                final Object row = rows.get(index);
                final boolean done = MediaAlbumSend.writing(MediaAlbumSend.item(plan, index), () -> {
                    return (row instanceof Message)
                           ? FavoritesChatHelper.forwardDirectMessageFileToFavorites(app, (Message) row, refresh)
                           : FavoritesChatHelper.forwardGroupMessageFileToFavorites(app, (GroupMessage) row,
                                                                                     refresh);
                });
                sent += done ? 1 : 0;
            }
            if ((caption != null) && (sent > 0))
            {
                FavoritesChatHelper.sendTextMessage(caption, refresh,
                                                    ((plan != null) && MediaAlbum.captionFits(caption))
                                                    ? plan.captionId : null);
            }
            if (sent > 0)
            {
                KhandaqSounds.messageSent();
                display_toast(app.getString(R.string.forward_to_favorites_done), false, 300);
            }
        }, "khandaq-album-forward").start();
    }

    private static String nameOf(final MediaAlbumUi.Cell cell)
    {
        final String path = (cell.message != null) ? cell.message.filename_fullpath : cell.groupMessage.file_name;
        if (path == null)
        {
            return "";
        }
        final int slash = path.lastIndexOf('/');
        return (slash >= 0) ? path.substring(slash + 1) : path;
    }
}
