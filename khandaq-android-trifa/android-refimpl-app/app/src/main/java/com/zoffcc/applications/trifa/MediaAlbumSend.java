package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.documentfile.provider.DocumentFile;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * KHANDAQ (owner task 4): how an album goes (DESIGN-media-albums.md, section 2.5). Its plan is made when Send is
 * pressed, in the order of the preview; each item's tagged id and its name ride with the item's intent through the
 * attachment path, and the id is handed to the row as it is written ({@link #writing}): the Tox file id between two
 * people (Message.ft_id_anchor_hex, which every offer then reuses), the group file's id (GroupMessage.msg_id_hash).
 * Only item 0 wakes a contact who is away; the other items and the caption go with their wakes spent (section 5.6).
 */
final class MediaAlbumSend
{
    static final String EXTRA_ITEM_ID = "khandaq_album_item_id";
    static final String EXTRA_ITEM_NAME = "khandaq_album_item_name";

    private static final SecureRandom RANDOM = new SecureRandom();
    /** The id and the name of the item whose row the current thread writes, set only around that write. */
    private static final ThreadLocal<String[]> WRITING = new ThreadLocal<>();
    private static final int MAX_CAPTIONS = 64;
    /** The captions of the albums sent in this run, by album id: the wake of item 0 carries it (ac). */
    private static final Map<String, String> CAPTIONS = Collections.synchronizedMap(
            new LinkedHashMap<String, String>()
            {
                @Override
                protected boolean removeEldestEntry(final Map.Entry<String, String> eldest)
                {
                    return size() > MAX_CAPTIONS;
                }
            });

    private MediaAlbumSend()
    {
    }

    /**
     * The album of a send of {@code uris}, or null when they go as files of their own: "Group" off, fewer than 2 or
     * more than 20, or anything but photos and videos.
     */
    static MediaAlbum.Plan planFor(final Context context, final List<Uri> uris, final String caption,
                                   final boolean grouped)
    {
        if (!grouped || (context == null) || (uris == null) || (uris.size() < MediaAlbum.MIN_COUNT)
            || (uris.size() > MediaAlbum.MAX_COUNT))
        {
            return null;
        }
        final List<String> names = new ArrayList<>(uris.size());
        final List<Boolean> kinds = new ArrayList<>(uris.size());
        for (final Uri uri : uris)
        {
            if ((uri == null) || !MediaSendPreviewHelper.isPreviewableMedia(context, uri))
            {
                return null;
            }
            names.add(displayName(context, uri));
            kinds.add(MediaSendPreviewHelper.isVideoUri(context, uri));
        }
        final MediaAlbum.Plan plan = MediaAlbum.plan(names, kinds, caption, RANDOM);
        if ((plan != null) && plan.hasCaption)
        {
            CAPTIONS.put(plan.albumId, caption.trim());
        }
        return plan;
    }

    /**
     * The album of items already kept (a forward), by their names and kinds; null for fewer than 2. KHANDAQ (inbox
     * #122): its caption is kept as {@link #planFor} keeps it, for the wake of item 0 of a forward to a person.
     */
    static MediaAlbum.Plan planForNames(final List<String> names, final List<Boolean> kinds, final String caption)
    {
        if ((names == null) || (names.size() < MediaAlbum.MIN_COUNT) || (names.size() > MediaAlbum.MAX_COUNT))
        {
            return null;
        }
        final MediaAlbum.Plan plan = MediaAlbum.plan(names, kinds, caption, RANDOM);
        if ((plan != null) && plan.hasCaption)
        {
            CAPTIONS.put(plan.albumId, caption.trim());
        }
        return plan;
    }

    /** The name the attachment path gives the file of {@code uri}, as it resolves it (MessageListActivity.add_attachment). */
    private static String displayName(final Context context, final Uri uri)
    {
        String name = null;
        try
        {
            final DocumentFile doc = DocumentFile.fromSingleUri(context, uri);
            if (doc != null)
            {
                name = doc.getName();
            }
        }
        catch (Exception ignored)
        {
        }
        final String resolved = HelperFiletransfer.resolve_attachment_display_name(context, uri, name);
        // A file name is shown as plain text (docs/NAMES.md): what the album's names are told apart by.
        return NameRules.sanitizeDisplayText(resolved);
    }

    /** Puts item {@code index} of the plan on the intent of its file. */
    static void putItem(final Intent single, final MediaAlbum.Plan plan, final int index)
    {
        if ((single == null) || (plan == null) || (index < 0) || (index >= plan.count))
        {
            return;
        }
        single.putExtra(EXTRA_ITEM_ID, plan.itemIds.get(index));
        final String name = plan.names.get(index);
        if ((name != null) && !name.isEmpty())
        {
            single.putExtra(EXTRA_ITEM_NAME, name);
        }
    }

    /** The tagged id an attachment's intent carries, or null for a file of its own. */
    static String itemIdOf(final Intent data)
    {
        final String id = (data == null) ? null : data.getStringExtra(EXTRA_ITEM_ID);
        return MediaAlbum.isTag(id, MediaAlbum.Where.FILE) ? id : null;
    }

    /**
     * The name an attachment goes with: the album's distinct name when its intent carries one, or the item whose row
     * this thread writes ({@link #writing}); else as resolved.
     */
    static String nameFor(final Intent data, final String resolved)
    {
        if (resolved == null)
        {
            return null;
        }
        String name = null;
        if (itemIdOf(data) != null)
        {
            name = data.getStringExtra(EXTRA_ITEM_NAME);
        }
        else if (writingItemId() != null)
        {
            name = WRITING.get()[1];
        }
        return ((name == null) || name.trim().isEmpty()) ? resolved : name;
    }

    /** Item {@code index} of a plan as {@link #writing} takes it: its id and its name; null without a plan. */
    static String[] item(final MediaAlbum.Plan plan, final int index)
    {
        return ((plan == null) || (index < 0) || (index >= plan.count))
               ? null : new String[]{plan.itemIds.get(index), plan.names.get(index)};
    }

    /**
     * Runs {@code write}, which writes the row of one file on this thread, with the item's id as the id that row takes
     * ({@link #writingItemId}) and its name; {@code item} null (or {id, name} with a null id) writes it as any file.
     */
    static <T> T writing(final String[] item, final Supplier<T> write)
    {
        final String[] before = WRITING.get();
        if ((item == null) || (item[0] == null))
        {
            WRITING.remove();
        }
        else
        {
            WRITING.set(item);
        }
        try
        {
            return write.get();
        }
        finally
        {
            if (before == null)
            {
                WRITING.remove();
            }
            else
            {
                WRITING.set(before);
            }
        }
    }

    /**
     * KHANDAQ (task 14): the item this thread writes now ({id, name}), or null, for a write that goes on on another
     * thread ({@link #writing} there): a copy into Saved Messages off the main thread (SavedMessagesCopy).
     */
    static String[] writingItem()
    {
        final String[] item = WRITING.get();
        return (item == null) ? null : item.clone();
    }

    /** The tagged id of the row this thread writes now, or null. */
    static String writingItemId()
    {
        final String[] item = WRITING.get();
        return (item == null) ? null : item[0];
    }

    /**
     * Whether the row with this id wakes a contact who is away (section 5.6): any file of its own, and of an album
     * item 0 only.
     */
    static boolean wakes(final String fileIdHex)
    {
        final MediaAlbum.Tag tag = MediaAlbum.readTag(fileIdHex, MediaAlbum.Where.FILE);
        return (tag == null) || (tag.index == 0);
    }

    /**
     * KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): the caption of an album sent in this run as it went, the line of a
     * forwarded album with its header; null for none.
     */
    static String keptCaptionOf(final String albumId)
    {
        return (albumId == null) ? null : CAPTIONS.get(albumId);
    }

    /** The caption of an album sent in this run, or null. */
    static String captionOf(final String albumId)
    {
        final String caption = (albumId == null) ? null : CAPTIONS.get(albumId);
        // KHANDAQ (15.12.2026, inbox #171): the caption of a forwarded album is its line: its words, not its header.
        final AirForward line = AirForward.ofLine(caption);
        return (line == null) ? caption : (line.words.trim().isEmpty() ? null : line.words.trim());
    }
}
