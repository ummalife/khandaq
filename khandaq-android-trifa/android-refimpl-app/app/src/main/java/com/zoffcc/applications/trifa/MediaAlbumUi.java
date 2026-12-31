package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.bumptech.glide.Priority;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.MainActivity.VFS_ENCRYPT;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_PAUSE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_RESUME;

/**
 * KHANDAQ (owner task 4): a media album in the chat (DESIGN-media-albums.md, sections 1.2 and 4.2). Each adapter keeps
 * an {@link Index}, the albums of its rows (MediaAlbum.assemble), made again only when a row that may be of an album
 * changes or the album's 90 s run out. The album is one entry: the row of its earliest item draws the grid of section
 * 4.1 in place of its photo, with the caption under it and the reactions of all its rows; the rows of its other items,
 * of its caption and of the copies of its items collapse, as a merged caption does (ChatCaptionHelper). Each cell
 * keeps the states of a file: offered (a tap accepts that item), its progress while it moves, Send again or Download
 * again; an item that has not come yet is an empty cell while the album still moves. A tap on a cell that is here
 * opens the viewer on it, which pages through the album (MediaAlbumViewer).
 */
final class MediaAlbumUi
{
    private static final String TAG = "trifa.MediaAlbumUi";
    /** The author of our own rows between two people. */
    static final String SELF = "self";
    /** Before the key of an author who is not confirmed (ChatCaptionHelper.author_confirmed). */
    static final String UNCONFIRMED = "unconfirmed:";
    /** After it, before the member that relayed the row (ChatCaptionHelper.relayer_of). */
    static final String THROUGH = ":via:";
    /** Redraws the grid of an anchor only: an item of it changed (MessagelistAdapter, GroupMessagelistAdapter). */
    static final Object PAYLOAD_ALBUM = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int ROLE_ANCHOR = 1;
    private static final int ROLE_HIDDEN = 2;

    private MediaAlbumUi()
    {
    }

    // ---- words ----

    /** The words of an album in the language of the app. */
    static MediaAlbum.Words words(final Context context)
    {
        final Resources res = context.getResources();
        return new MediaAlbum.Words()
        {
            @Override
            public String photos(final int n)
            {
                return res.getQuantityString(R.plurals.album_photos, n, n);
            }

            @Override
            public String videos(final int n)
            {
                return res.getQuantityString(R.plurals.album_videos, n, n);
            }

            @Override
            public String photosAndVideos(final String photos, final String videos)
            {
                return res.getString(R.string.album_photos_videos, photos, videos);
            }

            @Override
            public String album(final String holds)
            {
                return res.getString(R.string.album_words, holds);
            }
        };
    }

    // ---- the albums of an adapter ----

    /** One album of the chat on screen, its rows as the adapter holds them. */
    static final class Album
    {
        final boolean group;
        final MediaAlbum.Grid grid;
        /** The rows of its items by index (Message or GroupMessage), null for an item that is not here. */
        final List<Object> items;
        /** The row of its caption, or null. */
        final Object caption;

        Album(final boolean group, final MediaAlbum.Grid grid, final List<Object> items, final Object caption)
        {
            this.group = group;
            this.grid = grid;
            this.items = Collections.unmodifiableList(items);
            this.caption = caption;
        }

        /** KHANDAQ (MSG-45): the row of {@code id} among its items and its caption, a Message or GroupMessage; or null. */
        @Nullable
        Object rowOf(final long id)
        {
            for (final Object item : items)
            {
                if (idOf(item) == id)
                {
                    return item;
                }
            }
            return (idOf(caption) == id) ? caption : null;
        }

        private static long idOf(@Nullable final Object row)
        {
            if (row instanceof Message)
            {
                return ((Message) row).id;
            }
            return (row instanceof GroupMessage) ? ((GroupMessage) row).id : -1L;
        }

        /** The words of its caption as the chat shows them, or null. */
        String captionText(final Context context)
        {
            return shownText(context, caption);
        }

        /**
         * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): whether it was forwarded (flags bit 1 of
         * its tags): its caption is its line, and its words are its caption.
         */
        boolean forwarded()
        {
            for (final Object item : items)
            {
                if (item != null)
                {
                    final String id = (item instanceof Message) ? ((Message) item).ft_id_anchor_hex
                                                                : ((GroupMessage) item).msg_id_hash;
                    return ForwardLine.read(id).forwarded;
                }
            }
            return false;
        }

        /** KHANDAQ (inbox #171): "Forwarded from" and the name over a forwarded album; null for none. */
        @Nullable
        String forwardSaid(final Context context)
        {
            final List<Object> here = present();
            if (!forwarded() || (caption == null) || here.isEmpty())
            {
                return null;
            }
            return ForwardLineUi.said(context, here.get(0), ForwardLineUi.shown(here.get(0), caption));
        }

        /** KHANDAQ (task 24): its caption was edited. */
        boolean captionEdited()
        {
            return isEdited(caption);
        }

        /**
         * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): its caption is ours and did not go with the
         * item of ours it names (GroupBeginCaption.notSentWith); false when it names none of its items.
         */
        boolean captionNotSent()
        {
            for (final Object item : items)
            {
                if ((item instanceof GroupMessage) && GroupBeginCaption.notSentWith((GroupMessage) item, caption))
                {
                    return true;
                }
            }
            return false;
        }

        /**
         * KHANDAQ (GRP-38): what its caption draws its mentions by in a group, in the fill of its first item here; null
         * in a chat with a person, without a caption or an item here, and for a forwarded album, whose caption is its
         * line, drawn as words as that of a forwarded photo is (ForwardLineUi.bindFile).
         */
        @Nullable
        ChatCaptionHelper.GroupCaption groupCaption()
        {
            final List<Object> here = present();
            final Object first = here.isEmpty() ? null : here.get(0);
            if (!group || !(caption instanceof GroupMessage) || !(first instanceof GroupMessage) || forwarded())
            {
                return null;
            }
            return ChatCaptionHelper.GroupCaption.of((GroupMessage) first, (GroupMessage) caption);
        }

        /** The rows of the album: its items, its caption and the copies of its items. */
        List<Long> rowIds()
        {
            return grid.rows();
        }

        /** The row of item 0 (or of the earliest item here): what a reply and a reaction from its menu anchor on. */
        long firstItemId()
        {
            return grid.firstItem();
        }

        /** The items that are here, in index order. */
        List<Object> present()
        {
            final List<Object> out = new ArrayList<>();
            for (final Object item : items)
            {
                if (item != null)
                {
                    out.add(item);
                }
            }
            return out;
        }
    }

    /**
     * The albums of one adapter's rows. Made again when a row that may be of one changes, or when an album that waits
     * stops waiting; a row whose part changed is drawn again (its anchor's grid only, when only its cells changed).
     * Main thread.
     */
    static final class Index
    {
        final boolean group;
        private final RecyclerView.Adapter<?> adapter;
        private final List<?> list;
        private long signature = Long.MIN_VALUE;
        private MediaAlbum.Assembly assembly = MediaAlbum.Assembly.NONE;
        private final Map<Long, Object> rows = new HashMap<>();
        private Map<Long, Integer> roles = new HashMap<>();
        private Map<Long, String> grids = new HashMap<>();
        /** What the anchor last drew of each row of its album: a change of it draws the anchor again. */
        private final Map<Long, String> drawn = new HashMap<>();
        private long quietScheduled = -1L;
        private final Runnable quietTick = () -> {
            quietScheduled = -1L;
            signature = Long.MIN_VALUE;
            current();
        };

        Index(final RecyclerView.Adapter<?> adapter, final List<?> list, final boolean group)
        {
            this.adapter = adapter;
            this.list = list;
            this.group = group;
        }

        /** The albums of the adapter's rows now. */
        MediaAlbum.Assembly current()
        {
            final long now = System.currentTimeMillis();
            final long sig = signatureOf(list);
            if ((sig == signature) && ((assembly.quietAtMs < 0) || (now < assembly.quietAtMs)))
            {
                return assembly;
            }
            signature = sig;
            assembly = assemble(now);
            if (adapter == null)
            {
                // KHANDAQ (inbox #256): the albums of rows read for the list of chats (ChatListMediaLine), off the
                // main thread: no row of an adapter to draw again, no album to assemble again when it stops waiting.
                return assembly;
            }
            redrawChanged();
            if (assembly.quietAtMs > 0)
            {
                if (quietScheduled != assembly.quietAtMs)
                {
                    MAIN.removeCallbacks(quietTick);
                    quietScheduled = assembly.quietAtMs;
                    MAIN.postDelayed(quietTick, Math.max(0L, assembly.quietAtMs - now) + 50L);
                }
            }
            else if (quietScheduled >= 0)
            {
                MAIN.removeCallbacks(quietTick);
                quietScheduled = -1L;
            }
            return assembly;
        }

        private MediaAlbum.Assembly assemble(final long now)
        {
            rows.clear();
            final List<MediaAlbum.Row> candidates = new ArrayList<>();
            final Map<String, List<Long>> fileTimes = new HashMap<>();
            final List<Object> snapshot = new ArrayList<>(list);
            for (final Object o : snapshot)
            {
                final MediaAlbum.Row row = rowOf(o, now);
                if ((row != null) && row.file && mayBeTag(row.id))
                {
                    candidates.add(row);
                    rows.put(row.n, o);
                    fileTimes.computeIfAbsent(row.author, k -> new ArrayList<>()).add(row.timeMs);
                }
            }
            if (candidates.isEmpty())
            {
                return MediaAlbum.Assembly.NONE;
            }
            for (final Object o : snapshot)
            {
                final MediaAlbum.Row row = rowOf(o, now);
                if ((row == null) || row.file)
                {
                    continue;
                }
                // Between two people the caption carries its tag; in a group only a text of an author of an album,
                // at most 5 s after one of its items, may be its caption (section 2.3).
                final boolean candidate = group ? (row.plain && within(fileTimes.get(row.author), row.timeMs))
                                                : mayBeTag(row.id);
                if (candidate)
                {
                    candidates.add(row);
                    rows.put(row.n, o);
                }
            }
            return MediaAlbum.assemble(!group, now, candidates);
        }

        /** Rows that became or stopped being an anchor or hidden are drawn again whole; anchors whose cells changed, their grid. */
        private void redrawChanged()
        {
            final Map<Long, Integer> nowRoles = new HashMap<>();
            final Map<Long, String> nowGrids = new HashMap<>();
            for (final MediaAlbum.Grid grid : assembly.grids)
            {
                nowRoles.put(grid.anchor, ROLE_ANCHOR);
                nowGrids.put(grid.anchor, grid.cells + "|" + grid.items + "|" + grid.caption);
            }
            for (final long row : assembly.hidden)
            {
                nowRoles.put(row, ROLE_HIDDEN);
            }
            final Set<Long> changed = new HashSet<>(roles.keySet());
            changed.addAll(nowRoles.keySet());
            for (final long row : changed)
            {
                final Integer was = roles.get(row);
                final Integer is = nowRoles.get(row);
                if ((was == null) ? (is != null) : !was.equals(is))
                {
                    post(row, null);
                }
                else if ((is != null) && (is == ROLE_ANCHOR) && !nowGrids.get(row).equals(grids.get(row)))
                {
                    post(row, PAYLOAD_ALBUM);
                }
            }
            roles = nowRoles;
            grids = nowGrids;
        }

        /** Draws the row {@code id} again after this frame: whole (payload null) or its grid only. */
        private void post(final long id, final Object payload)
        {
            MAIN.post(() -> {
                final int at = positionOf(list, id);
                if (at >= 0)
                {
                    if (payload == null)
                    {
                        adapter.notifyItemChanged(at);
                        if (at + 1 < list.size())
                        {
                            // The text after it may be its caption now, or a message by itself again (draws).
                            adapter.notifyItemChanged(at + 1, MessagelistAdapter.PAYLOAD_CAPTION);
                        }
                    }
                    else
                    {
                        adapter.notifyItemChanged(at, payload);
                    }
                }
            });
        }

        /**
         * KHANDAQ (01.12.2026, #102): whether the row {@code id} is drawn by its album's anchor, as the last bind knew
         * it: a row asks it of its neighbours, so the list is not walked again for each of them.
         */
        boolean hides(final long id)
        {
            return assembly.isHidden(id);
        }

        /**
         * KHANDAQ (01.12.2026): whether an album draws the row {@code id}. Such a photo takes no caption of its own
         * (ChatCaptionHelper): the album draws the one of the album.
         */
        boolean draws(final long id)
        {
            return current().gridOf(id) != null;
        }

        /** KHANDAQ (01.12.2026, #109): the rows of the captions of the albums, by the rows of their albums. */
        Map<Long, Object> captions()
        {
            final Map<Long, Object> out = new HashMap<>();
            for (final MediaAlbum.Grid grid : current().grids)
            {
                if (grid.caption >= 0)
                {
                    for (final long row : grid.rows())
                    {
                        out.put(row, rows.get(grid.caption));
                    }
                }
            }
            return out;
        }

        /**
         * KHANDAQ (01.12.2026, #109): where the list shows the row at {@code position}: at the anchor of its album, or
         * there when it is of none.
         */
        int shownAt(final int position)
        {
            if ((position < 0) || (position >= list.size()))
            {
                return position;
            }
            final MediaAlbum.Grid grid = current().gridOf(idOf(list.get(position)));
            final int anchor = (grid == null) ? -1 : positionOf(list, grid.anchor);
            return (anchor < 0) ? position : anchor;
        }

        /** The album standing at, or including, the row {@code id}; null for none. */
        Album albumOf(final long id)
        {
            current();
            final MediaAlbum.Grid grid = assembly.gridOf(id);
            if (grid == null)
            {
                return null;
            }
            final List<Object> items = new ArrayList<>();
            for (final long row : grid.items)
            {
                items.add((row >= 0) ? rows.get(row) : null);
            }
            return new Album(group, grid, items, (grid.caption >= 0) ? rows.get(grid.caption) : null);
        }

        /** A row the album hides was drawn: when it changed since its anchor drew it, the anchor's grid is drawn again. */
        private void hiddenRowBound(final Context context, final long id, final Object row)
        {
            final MediaAlbum.Grid grid = assembly.gridOf(id);
            if ((grid == null) || grid.copies.contains(id))
            {
                return;
            }
            final String now = drawnOf(context, group, row);
            final String before = drawn.get(id);
            if ((before != null) && !before.equals(now))
            {
                drawn.put(id, now);
                post(grid.anchor, PAYLOAD_ALBUM);
            }
        }

        private void anchorDrawn(final Context context, final Album album)
        {
            for (final Object row : album.items)
            {
                if (row != null)
                {
                    drawn.put(idOf(row), drawnOf(context, group, row));
                }
            }
            if (album.caption != null)
            {
                drawn.put(idOf(album.caption), drawnOf(context, group, album.caption));
            }
        }

        private static boolean within(final List<Long> times, final long t)
        {
            if (times == null)
            {
                return false;
            }
            for (final long file : times)
            {
                if ((t - file >= 0) && (t - file <= MediaAlbum.CAPTION_WINDOW_MS))
                {
                    return true;
                }
            }
            return false;
        }

        /**
         * What changes the albums: the rows that may be of one, their states, and the rows around them. KHANDAQ (inbox
         * #185): and which object each of them is. An edit, a reaction or a receipt puts a row read again in its place,
         * and the album kept the one it was assembled from: it said the words its caption had before an edit, with no
         * "edited", until the chat was opened again.
         */
        @VisibleForTesting
        static long signatureOf(final List<?> list)
        {
            long sig = list.size();
            for (final Object o : list)
            {
                if (o instanceof Message)
                {
                    final Message m = (Message) o;
                    final boolean file = m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value;
                    final String id = file ? m.ft_id_anchor_hex : m.msg_idv3_hash;
                    if (mayBeTag(id))
                    {
                        // KHANDAQ (MED-25): and where its file lies: a photo or a video sent as media takes a media
                        // item's name once its copy is complete, and the album draws the rows of the list now.
                        sig = sig * 31 + m.id * 17 + id.hashCode() + m.state * 7L + (m.ft_accepted ? 3 : 0)
                              + ((m.filedb_id > 0) ? 5 : 0) + java.util.Objects.hashCode(m.filename_fullpath)
                              + System.identityHashCode(m);
                    }
                }
                else if (o instanceof GroupMessage)
                {
                    final GroupMessage g = (GroupMessage) o;
                    final boolean file = g.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value;
                    final boolean tagged = file && mayBeTag(g.msg_id_hash);
                    // Any text here may be a caption; a file without a tag is of no album, however often it is read
                    // again as its bytes come.
                    sig = sig * 31 + g.id * (tagged ? 17 : 3) + (tagged ? g.msg_id_hash.hashCode() : 0)
                          + (ChatCaptionHelper.author_confirmed(g) ? 0 : 7)
                          + (tagged ? java.util.Objects.hashCode(g.filename_fullpath) : 0)
                          + ((tagged || !file) ? System.identityHashCode(g) : 0);
                }
            }
            return sig;
        }
    }

    /** A cheap first look: the id begins as a tag of version 1 does. */
    static boolean mayBeTag(final String id)
    {
        return (id != null) && (id.length() == 2 * MediaAlbum.TAG_BYTES) && id.regionMatches(true, 0, "4B514101", 0, 8);
    }

    /** A row as assemble reads it; null for anything but a Message or a GroupMessage. */
    static MediaAlbum.Row rowOf(final Object o, final long now)
    {
        if (o instanceof Message)
        {
            final Message m = (Message) o;
            final boolean file = m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value;
            final boolean own = m.direction == 1;
            // Theirs moved when its offer came, and moves while its bytes come.
            long moved = -1L;
            if (!own && file)
            {
                moved = (m.state == TOX_FILE_CONTROL_RESUME.value)
                        ? now : ChatListUiHelper.normalize_message_timestamp_ms(m.rcvd_timestamp);
            }
            return new MediaAlbum.Row(m.id, file, own ? SELF : upper(m.tox_friendpubkey),
                                      file ? m.ft_id_anchor_hex : m.msg_idv3_hash, m.sent_timestamp, false,
                                      (moved > 0) ? moved : -1L);
        }
        if (o instanceof GroupMessage)
        {
            final GroupMessage g = (GroupMessage) o;
            final boolean file = g.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value;
            final boolean own = g.direction == 1;
            // A member's row is written when it comes: its time is that.
            final long t = (!own && (g.rcvd_timestamp > 0)) ? g.rcvd_timestamp : g.sent_timestamp;
            // KHANDAQ (01.12.2026): a text whose author is not confirmed (KQ-03) is nobody's caption, and a file like
            // that is in an album only with others like it, never in one of the member it names.
            // KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 6): others like it claim that key
            // through the member that relayed it too, and such a text is the caption of such an album. Rows kept
            // without that member are albums of their own, as before, and the caption of none (ChatCaptionHelper
            // .same_proof).
            final boolean confirmed = ChatCaptionHelper.author_confirmed(g);
            final String via = ChatCaptionHelper.relayer_of(g);
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.3 rule 10): nor is an event taken, a service line, the
            // caption of an album, as it is the caption of no photo (ChatCaptionHelper.is_group_caption_pair).
            final boolean plain = !file && (confirmed || (via != null)) && (g.private_message == 0) && (g.text != null)
                                  && !TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(g.tox_group_peer_pubkey)
                                  && (HelperLocationMessage.parse(g.text) == null) && !g.forum_topic_taken;
            return new MediaAlbum.Row(g.id, file, groupAuthorOf(g), file ? g.msg_id_hash : null, t, plain,
                                      (!own && file) ? t : -1L);
        }
        return null;
    }

    /**
     * KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 6): the author of a row of a group as an
     * album groups its items, and the line of a forwarded file its file (ForwardLineUi): the key in capitals, after
     * {@link #UNCONFIRMED} for a row whose author is not confirmed, and then {@link #THROUGH} and the member that
     * relayed such a row when it was kept with it (ChatCaptionHelper.relayer_of).
     */
    static String groupAuthorOf(final GroupMessage g)
    {
        final String via = ChatCaptionHelper.relayer_of(g);
        return (ChatCaptionHelper.author_confirmed(g) ? "" : UNCONFIRMED) + upper(g.tox_group_peer_pubkey)
               + ((via == null) ? "" : THROUGH + via);
    }

    // ---- the album of a message on screen ----

    /**
     * KHANDAQ (14.12.2026, inbox #146): the id of the caption the chat on screen draws under the photo or the video
     * {@code id}, -1 for none (an album's caption is one of the album's rows).
     */
    static long captionIdOf(final boolean group, final long id)
    {
        if (group)
        {
            final GroupMessageListFragment log = MainActivity.group_message_list_fragment;
            final GroupMessage caption = ((log == null) || (log.adapter == null)) ? null : log.adapter.captionOfRow(id);
            return (caption == null) ? -1L : caption.id;
        }
        final MessageListFragment log = MainActivity.message_list_fragment;
        final Message caption = ((log == null) || (log.adapter == null)) ? null : log.adapter.captionOfRow(id);
        return (caption == null) ? -1L : caption.id;
    }

    /** The album of a row of the chat or the group on screen, or null. */
    static Album albumOf(final boolean group, final long id)
    {
        if (group)
        {
            final GroupMessageListFragment log = MainActivity.group_message_list_fragment;
            return ((log == null) || (log.adapter == null)) ? null : log.adapter.album_index.albumOf(id);
        }
        final MessageListFragment log = MainActivity.message_list_fragment;
        return ((log == null) || (log.adapter == null)) ? null : log.adapter.album_index.albumOf(id);
    }

    /**
     * The quote of a reply to an album (section 5.1): its caption, or "Album: 5 photos"; null for a row of no album on
     * screen.
     */
    static String quoteOf(final Context context, final boolean group, final long id)
    {
        final Album album = albumOf(group, id);
        if (album == null)
        {
            return null;
        }
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): not a caption that came in the fields of a BEGIN or a
        // record, which a reply never quotes.
        final String caption = GroupBeginCaption.isCaptionRow(album.caption) ? null : album.captionText(context);
        return (caption != null) ? caption
                                 : MediaAlbum.albumText(album.grid.shape.count, album.grid.shape.videos,
                                                        words(context));
    }

    // ---- the list of chats ----

    /**
     * What the list of chats says of a chat whose newest row is an item of an album (5.5): its caption, else "Album: 5
     * photos"; null for any other row. Between two people the caption may have come before the items. KHANDAQ (task 54,
     * docs/CHATLIST-LINE.md rule 3): a caption with no words is none, and the album says what it holds whichever of its
     * messages is the newest row, its caption too; a caption carries no mark of its album in a group.
     */
    static String listPreview(final Context context, final Object newest)
    {
        // KHANDAQ (task 26): a circle says "Video message, 0:12" (docs/VIDEO-MESSAGES.md section 5).
        final String circle = CircleRows.listPreview(context, newest);
        if (circle != null)
        {
            return circle;
        }
        try
        {
            if ((newest instanceof Message) && isFile(newest))
            {
                final Message m = (Message) newest;
                final MediaAlbum.Tag tag = MediaAlbum.readTag(m.ft_id_anchor_hex, MediaAlbum.Where.FILE);
                if (tag == null)
                {
                    return null;
                }
                if (tag.hasCaption && (TrifaToxService.orma != null))
                {
                    final List<Message> captions = TrifaToxService.orma.selectFromMessage()
                            .tox_friendpubkeyEq(m.tox_friendpubkey).directionEq(m.direction)
                            .msg_idv3_hashLike("4B514101" + tag.albumId + "FF%").limit(1).toList();
                    final String caption = captions.isEmpty() ? null : shownText(context, captions.get(0));
                    // KHANDAQ (task 54): the line said nothing for a caption with no words.
                    if ((caption != null) && (ChatListUiHelper.line_words(context, caption) != null))
                    {
                        return caption;
                    }
                }
                return MediaAlbum.albumText(tag.count, tag.videos, words(context));
            }
            if (newest instanceof Message)
            {
                // KHANDAQ (task 54): the caption itself, when it has no words, as the chat's row reads a text.
                final Message m = (Message) newest;
                final MediaAlbum.Tag tag = MediaAlbum.readTag(m.msg_idv3_hash, MediaAlbum.Where.TEXT);
                return ((tag == null) || (ChatListUiHelper.line_words(context, m.text) != null))
                       ? null : MediaAlbum.albumText(tag.count, tag.videos, words(context));
            }
            if ((newest instanceof GroupMessage) && isFile(newest))
            {
                final MediaAlbum.Tag tag = MediaAlbum.readTag(((GroupMessage) newest).msg_id_hash,
                                                              MediaAlbum.Where.FILE);
                return (tag == null) ? null : MediaAlbum.albumText(tag.count, tag.videos, words(context));
            }
        }
        catch (Exception e)
        {
            android.util.Log.i(TAG, "listPreview:EE:" + e.getMessage());
        }
        return null;
    }

    // ---- unread (5.5) ----

    /** The unread count of a chat with one person, {@code total} unread rows, an album with its caption once. */
    static int countedFriendUnread(final String friendPubkey, final int total)
    {
        if ((total < MediaAlbum.MIN_COUNT) || (TrifaToxService.orma == null))
        {
            return total;
        }
        try
        {
            final List<Object> rows = new ArrayList<>();
            // KHANDAQ (task 48, PWR-03): both reads by index_unread_on_Message (Message.is_newUnread).
            for (final Message m : TrifaToxService.orma.selectFromMessage().tox_friendpubkeyEq(friendPubkey)
                    .is_newUnread().TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).toList())
            {
                if (mayBeTag(m.ft_id_anchor_hex))
                {
                    rows.add(m);
                }
            }
            if (rows.isEmpty())
            {
                return total;
            }
            rows.addAll(TrifaToxService.orma.selectFromMessage().tox_friendpubkeyEq(friendPubkey).is_newUnread()
                                .msg_idv3_hashLike(MediaAlbum.TAG_PREFIX_LIKE).toList());
            return MediaAlbum.countedUnread(total, true, unreadRows(rows));
        }
        catch (Exception e)
        {
            return total;
        }
    }

    /** The unread count of a group, {@code total} unread rows, an album with its caption once. */
    static int countedGroupUnread(final String groupIdentifierLower, final int total)
    {
        if ((total < MediaAlbum.MIN_COUNT) || (TrifaToxService.orma == null))
        {
            return total;
        }
        try
        {
            final List<Object> rows = unreadAlbumRowsOfGroup(groupIdentifierLower);
            return rows.isEmpty() ? total : MediaAlbum.countedUnread(total, false, unreadRows(rows));
        }
        catch (Exception e)
        {
            return total;
        }
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the same for each place of a group with topics, its unread
     * rows counted in {@code totals} by place (ForumTopicRules.GENERAL, or a topic's id): an album and its caption
     * stand in one place (rule 33), so each place counts its own; the group's rows are read once for all of them.
     */
    static Map<String, Integer> countedGroupUnreadByPlace(final String groupIdentifierLower,
                                                           final Map<String, Integer> totals)
    {
        final Map<String, Integer> counted = new HashMap<>(totals);
        boolean any = false;
        for (final int total : totals.values())
        {
            any |= (total >= MediaAlbum.MIN_COUNT);
        }
        if (!any || (TrifaToxService.orma == null))
        {
            return counted;
        }
        try
        {
            final Map<String, List<Object>> byPlace = new HashMap<>();
            for (final Object row : unreadAlbumRowsOfGroup(groupIdentifierLower))
            {
                final String place = ForumTopicScreens.placeKey(((GroupMessage) row).forum_topic);
                List<Object> rows = byPlace.get(place);
                if (rows == null)
                {
                    rows = new ArrayList<>();
                    byPlace.put(place, rows);
                }
                rows.add(row);
            }
            for (final Map.Entry<String, List<Object>> place : byPlace.entrySet())
            {
                final Integer total = totals.get(place.getKey());
                if ((total != null) && (total >= MediaAlbum.MIN_COUNT))
                {
                    counted.put(place.getKey(), MediaAlbum.countedUnread(total, false, unreadRows(place.getValue())));
                }
            }
        }
        catch (Exception e)
        {
            return new HashMap<>(totals);
        }
        return counted;
    }

    /** The unread items of albums of a group, and the unread texts that may be their captions; none for no item. */
    private static List<Object> unreadAlbumRowsOfGroup(final String groupIdentifierLower)
    {
        // KHANDAQ (task 48, PWR-03): both reads by index_unread_on_GroupMessage (GroupMessage.is_newUnread).
        final List<GroupMessage> files = TrifaToxService.orma.selectFromGroupMessage()
                .group_identifierEq(groupIdentifierLower).is_newUnread()
                .msg_id_hashLike(MediaAlbum.TAG_PREFIX_LIKE).toList();
        if (files.isEmpty())
        {
            return new ArrayList<>();
        }
        final List<Object> rows = new ArrayList<Object>(files);
        long first = Long.MAX_VALUE;
        long last = Long.MIN_VALUE;
        for (final GroupMessage g : files)
        {
            final long t = rowOf(g, 0L).timeMs;
            first = Math.min(first, t);
            last = Math.max(last, t);
        }
        // The texts that may be a caption: unread, at most 5 s after an item (assemble takes the right ones).
        for (final GroupMessage g : TrifaToxService.orma.selectFromGroupMessage()
                .group_identifierEq(groupIdentifierLower).is_newUnread()
                .TRIFA_MESSAGE_TYPEEq(TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value)
                .rcvd_timestampGe(first).rcvd_timestampLe(last + MediaAlbum.CAPTION_WINDOW_MS).toList())
        {
            rows.add(g);
        }
        return rows;
    }

    /** Unread rows as assemble reads them, every one here for good (no empty cells). */
    private static List<MediaAlbum.Row> unreadRows(final List<Object> rows)
    {
        final List<MediaAlbum.Row> out = new ArrayList<>();
        for (final Object o : rows)
        {
            final MediaAlbum.Row row = rowOf(o, 0L);
            if (row != null)
            {
                out.add(new MediaAlbum.Row(row.n, row.file, row.author, row.id, row.timeMs, row.plain, -1L));
            }
        }
        return out;
    }

    /** The words of a text row as the chat shows them: without a reply's header or a group's mention block. */
    static String shownText(final Context context, final Object row)
    {
        String text = null;
        if (row instanceof Message)
        {
            final String raw = ((Message) row).text;
            final String body = (raw == null) ? null : MessageReplyHelper.parse(raw).bodyText;
            text = ((body != null) && !body.trim().isEmpty()) ? body : raw;
        }
        else if (row instanceof GroupMessage)
        {
            text = GroupMessageLayoutHelper.plainTextForMessage(context, (GroupMessage) row);
        }
        // KHANDAQ (15.12.2026, inbox #171): the line of a forwarded album or file shows its words, not its header.
        text = ForwardLineUi.captionWords(text);
        return ((text == null) || text.trim().isEmpty()) ? null : text.trim();
    }

    // ---- binding a row ----

    /** Before a row is bound whole: what an album hid in its holder comes back, so the holder binds as it always did. */
    static void beforeBind(final View itemView)
    {
        release(itemView);
    }

    /**
     * After the row at {@code position} is bound (whole or in part): an album's anchor draws the album, a row the
     * album holds collapses, any other row stands as it is.
     */
    static void afterBind(final Context context, final Index index, final int position,
                          final RecyclerView.ViewHolder holder)
    {
        try
        {
            final List<?> rows = index.list;
            if ((position < 0) || (position >= rows.size()))
            {
                return;
            }
            final Object row = rows.get(position);
            final long id = idOf(row);
            final boolean file = isFile(row);
            final View itemView = holder.itemView;
            final MediaAlbum.Assembly assembly = index.current();
            if (assembly.isHidden(id))
            {
                release(itemView);
                collapse(itemView, true, file);
                index.hiddenRowBound(context, id, row);
                return;
            }
            collapse(itemView, false, file);
            final Album album = (assembly.gridAt(id) != null) ? index.albumOf(id) : null;
            if (album == null)
            {
                release(itemView);
                return;
            }
            drawAlbum(context, itemView, album);
            index.anchorDrawn(context, album);
        }
        catch (Exception e)
        {
            android.util.Log.i(TAG, "afterBind:EE:" + e.getMessage());
        }
    }

    static int positionOf(final List<?> rows, final long id)
    {
        for (int i = 0; i < rows.size(); i++)
        {
            if (idOf(rows.get(i)) == id)
            {
                return i;
            }
        }
        return -1;
    }

    static long idOf(final Object o)
    {
        if (o instanceof Message)
        {
            return ((Message) o).id;
        }
        if (o instanceof GroupMessage)
        {
            return ((GroupMessage) o).id;
        }
        return -1L;
    }

    private static boolean isFile(final Object o)
    {
        if (o instanceof Message)
        {
            return ((Message) o).TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value;
        }
        return (o instanceof GroupMessage) && (((GroupMessage) o).TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value);
    }

    /**
     * A row the album holds stands at no height. A file row it let go of comes back here; a text row comes back by
     * ChatCaptionHelper, which binds every text row before this and keeps a merged caption collapsed.
     */
    private static void collapse(final View v, final boolean hidden, final boolean file)
    {
        final boolean wasHidden = Boolean.TRUE.equals(v.getTag(R.id.air_album_hidden));
        if (hidden)
        {
            v.setTag(R.id.air_album_hidden, Boolean.TRUE);
            ChatCaptionHelper.collapse_row(v, true);
            return;
        }
        if (wasHidden)
        {
            v.setTag(R.id.air_album_hidden, null);
            if (file)
            {
                ChatCaptionHelper.collapse_row(v, false);
            }
        }
    }

    /** The views of a file row the album stands in place of. */
    private static final int[] HIDDEN_VIEWS = {R.id.ft_preview_image, R.id.ft_audio_player,
                                               R.id.ft_file_attachment_row, R.id.ft_progressbar,
                                               R.id.ft_buttons_container, R.id.ft_export_button_container,
                                               R.id.m_text};

    /** Hides the views the album stands in place of, keeping what each showed for {@link #release}. */
    private static void hideForAlbum(final View itemView)
    {
        @SuppressWarnings("unchecked")
        Map<View, Integer> before = (Map<View, Integer>) itemView.getTag(R.id.air_album_views);
        if (before == null)
        {
            before = new HashMap<>();
            itemView.setTag(R.id.air_album_views, before);
        }
        for (final int id : HIDDEN_VIEWS)
        {
            final View v = itemView.findViewById(id);
            if (v != null)
            {
                if (!before.containsKey(v))
                {
                    before.put(v, v.getVisibility());
                }
                v.setVisibility(View.GONE);
            }
        }
        final View container = itemView.findViewById(R.id.ft_preview_container);
        if (container != null)
        {
            if (!before.containsKey(container))
            {
                before.put(container, container.getVisibility());
            }
            container.setVisibility(View.VISIBLE);
        }
    }

    /** The holder is no album's anchor (any more): what the album hid shows as it did, the grid goes. */
    private static void release(final View itemView)
    {
        @SuppressWarnings("unchecked")
        final Map<View, Integer> before = (Map<View, Integer>) itemView.getTag(R.id.air_album_views);
        if (before != null)
        {
            itemView.setTag(R.id.air_album_views, null);
            for (final Map.Entry<View, Integer> e : before.entrySet())
            {
                e.getKey().setVisibility(e.getValue());
            }
        }
        final View grid = itemView.findViewById(R.id.air_album_grid);
        if (grid != null)
        {
            grid.setVisibility(View.GONE);
        }
    }

    /** The album in its anchor's bubble: the grid in place of the photo, the caption under it, all reactions. */
    private static void drawAlbum(final Context context, final View itemView, final Album album)
    {
        final ViewGroup container = itemView.findViewById(R.id.ft_preview_container);
        if (container == null)
        {
            return;
        }
        AlbumGridView view = itemView.findViewById(R.id.air_album_grid);
        if (view == null)
        {
            view = new AlbumGridView(context);
            view.setId(R.id.air_album_grid);
            container.addView(view, 0, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                  ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        hideForAlbum(itemView);
        view.setVisibility(View.VISIBLE);
        view.show(album, itemView);

        // Its caption, drawn as the caption of a photo is (emoji, size), or none.
        final String caption = drawCaption(context, itemView, album);
        // KHANDAQ (15.12.2026, inbox #171): a forwarded album says whom it came from over its grid.
        final String said = album.forwardSaid(context);
        final Object first = album.present().isEmpty() ? null : album.present().get(0);
        if (first instanceof GroupMessage)
        {
            ForwardLineUi.showSaid(itemView, said, AirTranscript.fillOf((GroupMessage) first, false));
        }
        else if (first instanceof Message)
        {
            ForwardLineUi.showSaid(itemView, said, AirTranscript.fillOf((Message) first));
        }
        // KHANDAQ (#102): the grid fills the bubble, its meta over the grid or at the end of the caption.
        AirFileEntry.albumDrawn(itemView);

        // QA 01.12: TalkBack says the album whole, as the list of chats does, not the entry of its first photo.
        final View entry = itemView.findViewById(R.id.layout_message_container);
        if (entry != null)
        {
            final Object author = itemView.getTag(R.id.air_file_spoken_author);
            final TextView time = itemView.findViewById(R.id.date_time);
            // KHANDAQ (UX-1): who sent it, isolated as in the entry of a file (docs/NAMES.md §6.2).
            final String who = (author instanceof String) ? AirTranscript.spokenName((String) author) : null;
            // KHANDAQ (inbox #171): and whom a forwarded album came from, after its author.
            final SpokenJoin join = SpokenJoin.of(context);
            final String whoAndSaid = (said == null) ? who
                                      : ((who == null) || who.isEmpty()) ? said : who + join.parts + said;
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): a caption that did not go, said with "not
            // sent" as one.
            final String notSent = ChatCaptionHelper.spokenNotSent(context, itemView.findViewById(R.id.ft_caption_text),
                                                                   join);
            final String spoken = MediaAlbum.spoken(whoAndSaid,
                                                    (time == null) ? null : time.getText(),
                                                    album.grid.shape.count, album.grid.shape.videos,
                                                    (notSent == null) ? caption : notSent,
                                                    words(context), join);
            // KHANDAQ (task 14): and the progress of the whole album, while it says anything.
            final String progress = view.progressText();
            entry.setContentDescription((progress == null) ? spoken : spoken + join.parts + progress);
        }

        // The reactions of all its rows, one count per emoji; a tap reacts to item 0 (section 5.4).
        // KHANDAQ (inbox #172): a group's album with the group's id, for the faces and who reacted.
        final String groupId = groupOf(album);
        final long firstItem = album.firstItemId();
        ChatReactionsUiHelper.bind_reactions_row(itemView, reactionsOf(album), groupId,
                                                 emoji -> HelperMessageReaction.toggleOwnReaction(album.group,
                                                                                                 firstItem, emoji));
        // KHANDAQ (MSG-45): a double tap on the album reacts on item 0 too, after what the row's holder set.
        AirQuickReaction.attachAlbum(itemView, album.rowOf(firstItem));
    }

    /**
     * KHANDAQ (GRP-38): the caption of {@code album} under its grid, drawn as the caption of a photo is (emoji, size,
     * the members it names), or none; its words, null for none.
     */
    @Nullable
    static String drawCaption(final Context context, final View itemView, final Album album)
    {
        final String caption = album.captionText(context);
        // KHANDAQ (task 24): an edited caption says so.
        ChatCaptionHelper.show_caption(itemView, caption, album.groupCaption(), album.captionEdited());
        // KHANDAQ (inbox #185): a tap on "edited" shows what it said before.
        AirEditHistory.bindCaption(itemView, album.caption);
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): under a caption of ours that did not go with
        // the album, the mark of a message that did not go.
        ChatCaptionHelper.show_not_sent(itemView, album.captionNotSent());
        return caption;
    }

    /**
     * The reactions an album shows: those of all its rows and its caption, one count per emoji (section 5.4); KHANDAQ
     * (MSG-46) the line of reactions of its menu reads the same.
     */
    @Nullable
    static String reactionsOf(final Album album)
    {
        final List<String> reactions = new ArrayList<>();
        for (final Object row : album.items)
        {
            reactions.add(reactionsOf(row));
        }
        reactions.add(reactionsOf(album.caption));
        return MediaAlbum.mergedReactions(reactions);
    }

    /** The id of the group an album stands in; null for an album of a chat with a person. */
    @Nullable
    static String groupOf(final Album album)
    {
        for (final Object row : album.items)
        {
            if (row instanceof GroupMessage)
            {
                return ((GroupMessage) row).group_identifier;
            }
        }
        return null;
    }

    private static String reactionsOf(final Object row)
    {
        if (row instanceof Message)
        {
            return ((Message) row).reactions;
        }
        if (row instanceof GroupMessage)
        {
            // KHANDAQ (parity GRP-09, inbox #172): not those of members hidden here, as on a message's chips.
            return GroupHiddenMembers.shownReactions((GroupMessage) row);
        }
        return null;
    }

    private static boolean isEdited(final Object row)
    {
        return (row instanceof Message) ? ((Message) row).edited
                                        : (row instanceof GroupMessage) && ((GroupMessage) row).edited;
    }

    /**
     * What the anchor shows of a row of its album: its cell and its reactions, or a caption's words and whether it was
     * edited (an edit may leave the words as they were).
     */
    private static String drawnOf(final Context context, final boolean group, final Object row)
    {
        if (!isFile(row))
        {
            return shownText(context, row) + "|" + isEdited(row) + "|" + reactionsOf(row);
        }
        final Cell cell = group ? Cell.ofGroup(context, (GroupMessage) row) : Cell.drawnDirect(context, (Message) row);
        // KHANDAQ (MED-25): the file it shows too, which a media item's name changes once its copy is complete.
        return cell.here + "|" + cell.stateText() + "|" + cell.path + "|" + reactionsOf(row);
    }

    // ---- the grid ----

    /**
     * The cells of an album, laid out by section 4.1 at the width the bubble has (#102: at most the one a photo has),
     * mirrored right to left. The bubble cuts its corners.
     */
    /** KHANDAQ (task 14, DESIGN-media-albums.md 1.2, 1.5): the words of the progress of an album; null for none. */
    @Nullable
    static String progressText(final Context context, final MediaAlbum.Progress progress)
    {
        switch (progress.says)
        {
            case SENDING:
                return context.getString(R.string.album_sending, progress.whole, progress.count, progress.percent);
            case RECEIVED:
                return context.getString(R.string.album_received, progress.whole, progress.count);
            case NOT_SENT:
                return context.getString(R.string.album_not_sent, progress.failed);
            default:
                return null;
        }
    }

    static final class AlbumGridView extends FrameLayout implements AirEntryMetaLayout.PlateOverPicture
    {
        /** The cells as last laid out, kept while neither the width nor what is in it changes. */
        @Nullable
        private MediaAlbum.Drawn drawn;
        private int drawnCount;
        private int drawnWidth;
        private boolean drawnMirrored;
        /** KHANDAQ (task 14, part 2): the shapes the cells were laid out by; null for the grid of the count. */
        @Nullable
        private int[] drawnShapes;
        /** KHANDAQ (task 14): what the progress over its bottom says (section 1.2); null for nothing. */
        @Nullable
        private String progressText;
        /** The share of the bar under it, 0 to 100; -1 for no bar. */
        private int progressShare = -1;
        private final TextPaint progressPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bar = new RectF();
        @Nullable
        private Drawable progressPlate;
        /**
         * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the plates over the grid, in its space: the line of the album
         * (placeLine) and the time with its marks where no caption holds it (plateOver, null for none). Nothing of a
         * cell is drawn under them (CellView.placeMarks).
         */
        private final RectF line = new RectF();
        @Nullable
        private Rect timePlate;
        /** The words of the line as drawn, shortened to its room, and how wide they are. */
        private CharSequence lineWords = "";
        private float lineAcross;

        AlbumGridView(final Context context)
        {
            super(context);
            // The progress is drawn over the cells (dispatchDraw).
            setWillNotDraw(false);
            progressPaint.setColor(AirUi.color(context, R.color.kq_fixed_white));
            // The size of the time, as the length of a video (redesign v2, C05 album).
            progressPaint.setTextSize(context.getResources().getDimension(R.dimen.kq_text_time));
        }

        /** KHANDAQ (task 14): what the progress of the whole album says now; null for nothing. */
        @Nullable
        String progressText()
        {
            return progressText;
        }

        /**
         * KHANDAQ (task 14, part 2, DESIGN-media-albums.md 4.3): the shapes of the pictures of its cells in index
         * order, once every cell has its picture; null until then, and the grid is that of the count (section 4.1).
         */
        @Nullable
        int[] cellShapes()
        {
            final int count = getChildCount();
            final int[] shapes = new int[count];
            for (int i = 0; i < count; i++)
            {
                shapes[i] = ((CellView) getChildAt(i)).shape();
                if (shapes[i] <= 0)
                {
                    return null;
                }
            }
            return shapes;
        }

        /** KHANDAQ (task 14, part 2): a cell found the shape of its picture: the grid may be laid out by them now. */
        void shapesChanged()
        {
            if (!java.util.Arrays.equals(cellShapes(), drawnShapes))
            {
                requestLayout();
            }
        }

        void show(final Album album, final View itemView)
        {
            final Context context = getContext();
            final List<Long> cells = album.grid.cells;
            while (getChildCount() > cells.size())
            {
                removeViewAt(getChildCount() - 1);
            }
            while (getChildCount() < cells.size())
            {
                addView(new CellView(context), new LayoutParams(0, 0));
            }
            final View container = itemView.findViewById(R.id.layout_message_container);
            final int plate = AirFileEntry.plateColor(itemView);
            boolean ours = false;
            final List<MediaAlbum.ItemMove> moves = new ArrayList<>();
            for (int i = 0; i < cells.size(); i++)
            {
                final CellView cell = (CellView) getChildAt(i);
                final long row = cells.get(i);
                final int itemIndex = (row >= 0) ? album.grid.items.indexOf(row) : -1;
                cell.setBackgroundColor(plate);
                final Cell shown = cell.bind(album, (itemIndex >= 0) ? album.items.get(itemIndex) : null, container);
                if (shown != null)
                {
                    ours |= shown.own;
                    moves.add(shown.move());
                }
            }
            // KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the progress of the whole album, besides each cell's.
            final MediaAlbum.Progress progress = MediaAlbum.progressOf(ours, album.grid.shape.count, moves);
            final String said = MediaAlbumUi.progressText(context, progress);
            final int share = (progress.says == MediaAlbum.Progress.Says.SENDING) ? progress.percent : -1;
            progress(said, share);
            // KHANDAQ (task 14, part 2): shapes known already at the bind lay the grid out by them at once.
            shapesChanged();
        }

        /**
         * KHANDAQ (task 14): what the line over the grid says, and the share of its bar (-1 for none). The line is a
         * plate over the cells: a change of it lays them out again.
         */
        void progress(@Nullable final String said, final int share)
        {
            if (!TextUtils.equals(said, progressText) || (share != progressShare))
            {
                progressText = said;
                progressShare = share;
                requestLayout();
                invalidate();
            }
        }

        /**
         * Where the line of the album stands over the grid, into {@code out}: its bottom start corner, its words in at
         * most three fifths of the grid (the time keeps the other bottom corner); false while it says nothing.
         */
        boolean placeLine(final RectF out)
        {
            if ((progressText == null) || (getWidth() <= 0))
            {
                out.setEmpty();
                return false;
            }
            final float density = getResources().getDisplayMetrics().density;
            // At most three fifths of the grid: the time of the album may stand at its other corner.
            final float room = MediaAlbumPlates.lineRoom(getWidth(), density);
            lineWords = TextUtils.ellipsize(progressText, progressPaint, room, TextUtils.TruncateAt.END);
            lineAcross = Math.min(room, progressPaint.measureText(lineWords, 0, lineWords.length()));
            final Paint.FontMetrics metrics = progressPaint.getFontMetrics();
            out.set(MediaAlbumPlates.line(getWidth(), getHeight(), lineAcross, metrics.descent - metrics.ascent,
                                          progressShare >= 0, getLayoutDirection() == View.LAYOUT_DIRECTION_RTL,
                                          density));
            return true;
        }

        @Override
        public void plateOver(@Nullable final Rect plate)
        {
            if ((plate == null) ? (timePlate == null) : plate.equals(timePlate))
            {
                return;
            }
            timePlate = (plate == null) ? null : new Rect(plate);
            // Inside the layout pass of the entry, after the grid's own: the marks of the cells move at once.
            placeMarks();
        }

        /** KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the time over the grid, in its space; null for none. */
        @Nullable
        Rect timePlate()
        {
            return (timePlate == null) ? null : new Rect(timePlate);
        }

        /**
         * Each cell keeps its marks clear of the plates over it, and the play glyph is one size in a row: the largest
         * that every cell of the row leaves room for (MediaAlbumPlates.place).
         */
        private void placeMarks()
        {
            final int count = getChildCount();
            if ((count == 0) || (getWidth() <= 0))
            {
                return;
            }
            final boolean lined = placeLine(line);
            final int[][] cells = new int[count][];
            final MediaAlbumPlates.Marks[] marks = new MediaAlbumPlates.Marks[count];
            for (int i = 0; i < count; i++)
            {
                final CellView cell = (CellView) getChildAt(i);
                cells[i] = new int[]{cell.getLeft(), cell.getTop(), cell.getWidth(), cell.getHeight()};
                marks[i] = cell.marks();
            }
            final MediaAlbumPlates.Placed[] placed = MediaAlbumPlates.place(cells, lined ? new RectF(line) : null,
                                                                            (timePlate == null) ? null
                                                                                                : new RectF(timePlate),
                                                                            marks, sizes());
            for (int i = 0; i < count; i++)
            {
                ((CellView) getChildAt(i)).place(placed[i]);
            }
        }

        @Nullable
        private MediaAlbumPlates.Sizes sizes;

        private MediaAlbumPlates.Sizes sizes()
        {
            if (sizes == null)
            {
                sizes = MediaAlbumPlates.Sizes.of(getResources());
            }
            return sizes;
        }

        @Override
        protected void onLayout(final boolean changed, final int left, final int top, final int right, final int bottom)
        {
            super.onLayout(changed, left, top, right, bottom);
            placeMarks();
        }

        @Override
        protected void dispatchDraw(final Canvas canvas)
        {
            super.dispatchDraw(canvas);
            if (!placeLine(line))
            {
                return;
            }
            final float density = getResources().getDisplayMetrics().density;
            final float padding = 6 * density;
            final float lineGap = 2 * density;
            final Paint.FontMetrics metrics = progressPaint.getFontMetrics();
            final float words = metrics.descent - metrics.ascent;
            final float left = line.left;
            final float top = line.top;
            final boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            if (progressPlate == null)
            {
                progressPlate = ContextCompat.getDrawable(getContext(), R.drawable.air_bg_media_plate);
            }
            if (progressPlate != null)
            {
                progressPlate.setBounds(Math.round(line.left), Math.round(line.top), Math.round(line.right),
                                        Math.round(line.bottom));
                progressPlate.draw(canvas);
            }
            canvas.drawText(lineWords, 0, lineWords.length(), left + padding, top + lineGap - metrics.ascent,
                            progressPaint);
            if (progressShare >= 0)
            {
                final float across = lineAcross;
                final float barTop = top + lineGap + words + lineGap;
                bar.set(left + padding, barTop, left + padding + across, barTop + 2 * density);
                barPaint.setColor(0x55FFFFFF);
                canvas.drawRoundRect(bar, density, density, barPaint);
                final float done = across * Math.max(0, Math.min(100, progressShare)) / 100f;
                if (rtl)
                {
                    bar.left = bar.right - done;
                }
                else
                {
                    bar.right = bar.left + done;
                }
                barPaint.setColor(progressPaint.getColor());
                canvas.drawRoundRect(bar, density, density, barPaint);
            }
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            final int most = ChatBubbleUiHelper.media_thumb_max_w_px(getContext());
            final int width = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                              ? most : MeasureSpec.getSize(widthMeasureSpec);
            place(width, getLayoutDirection() == View.LAYOUT_DIRECTION_RTL);
            super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec((drawn == null) ? 0 : drawn.height, MeasureSpec.EXACTLY));
        }

        /** The cells at their places in a grid {@code width} wide; inside the measure pass, so nothing asks for another. */
        private void place(final int width, final boolean mirrored)
        {
            final int count = getChildCount();
            final int[] shapes = cellShapes();
            if ((drawn == null) || (drawnCount != count) || (drawnWidth != width) || (drawnMirrored != mirrored)
                || !java.util.Arrays.equals(shapes, drawnShapes))
            {
                // KHANDAQ (task 14, part 2): by the shapes of the pictures once all of them are here.
                // KHANDAQ (redesign v2, DESIGN-media-albums.md 4.1): the phones' gap, the kit's media gap.
                final int[] gap = MediaAlbum.phoneGap(getResources().getDimensionPixelSize(R.dimen.kq_spacing_media_gap));
                drawn = (count == 0) ? null : MediaAlbum.drawnFor(count, shapes, width, mirrored, gap[0], gap[1]);
                drawnCount = count;
                drawnWidth = width;
                drawnMirrored = mirrored;
                drawnShapes = shapes;
            }
            for (int i = 0; i < count; i++)
            {
                final int[] box = drawn.cells[i];
                final LayoutParams lp = (LayoutParams) getChildAt(i).getLayoutParams();
                lp.width = box[2];
                lp.height = box[3];
                lp.leftMargin = box[0];
                lp.topMargin = box[1];
                lp.gravity = Gravity.TOP | Gravity.LEFT;
            }
        }
    }

    /** One cell: the picture cropped to it, and over it the state of its file. */
    static final class CellView extends FrameLayout
    {
        final ImageView picture;
        /** The mark in the middle of an item that is not simply here: offered, moving, waiting, failed. */
        final TextView state;
        /**
         * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the play glyph of a video that is here, a view of its own in the
         * middle (the frame under it has none), as large as the cell leaves room for, one size in a row.
         */
        final PlayGlyphView play;
        /** The length of a video, at the start of the top of its cell, inside it (QA 01.12). */
        final TextView length;
        /** Its plate is the narrow one: the full one does not fit the cell (plateLength). */
        private boolean narrowLength;
        /** What the picture shows now: the same again is not loaded again. */
        private String shown = null;
        /** KHANDAQ (task 14, part 2): the shape q of the picture shown (section 4.3); 0 while it is not known. */
        private int shape = 0;
        /** The marks the cell has now; the grid hides one a plate stands over (place). */
        private boolean hasState;
        private boolean hasPlay;
        private boolean hasLength;

        CellView(final Context context)
        {
            super(context);
            picture = new ImageView(context);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(picture, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            state = new TextView(context);
            // KHANDAQ (redesign v2, C05 album): the state in words on the plate of the media, as the length of a
            // video and the progress of the album stand on it.
            state.setTextAppearance(R.style.TextAppearance_KQ_Air_CaptionStrong);
            state.setTextColor(AirUi.color(context, R.color.kq_fixed_white));
            state.setGravity(Gravity.CENTER);
            state.setBackgroundResource(R.drawable.air_bg_media_plate);
            final int pad = context.getResources().getDimensionPixelSize(R.dimen.kq_space_6);
            state.setPadding(pad * 2, pad, pad * 2, pad);
            addView(state, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            // The cell says its state in words (bind): the signs of the mark are not read.
            state.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            play = new PlayGlyphView(context);
            play.setVisibility(View.GONE);
            play.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            final int control = context.getResources().getDimensionPixelSize(R.dimen.kq_size_control);
            addView(play, new LayoutParams(control, control, Gravity.CENTER));
            length = new TextView(context);
            // KHANDAQ (#102): the plate over a picture, as the length of a video on its own has it; in the size of the
            // time (redesign v2, C05 album).
            length.setTextAppearance(R.style.TextAppearance_KQ_Time);
            length.setTextColor(AirUi.color(context, R.color.kq_fixed_white));
            length.setFontFeatureSettings("tnum");
            length.setSingleLine(true);
            // "1:02:03" reads the same in every language, and the play glyph stays before it (the kit's dir=ltr).
            length.setTextDirection(View.TEXT_DIRECTION_LTR);
            length.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            length.setBackgroundResource(R.drawable.air_bg_media_plate);
            // KHANDAQ (redesign v2, C05 album): the kit's filled play before the length, as a video alone has it.
            length.setCompoundDrawablesRelativeWithIntrinsicBounds(
                    AppCompatResources.getDrawable(context, R.drawable.air_media_length_play), null, null, null);
            length.setCompoundDrawableTintList(
                    ColorStateList.valueOf(AirUi.color(context, R.color.kq_fixed_white)));
            length.setVisibility(View.GONE);
            final LayoutParams lengthAt = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                                                           Gravity.TOP | Gravity.START);
            addView(length, lengthAt);
            plateLength(false);
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            if (hasLength)
            {
                final Resources res = getResources();
                final CharSequence label = length.getText();
                final Drawable glyph = length.getCompoundDrawablesRelative()[0];
                final boolean narrow = lengthIsNarrow(length.getPaint().measureText(label, 0, label.length()),
                                                      (glyph == null) ? 0 : glyph.getBounds().width(),
                                                      res.getDimensionPixelSize(R.dimen.kq_space_4),
                                                      res.getDimensionPixelSize(R.dimen.kq_space_6),
                                                      res.getDimensionPixelSize(R.dimen.kq_space_6),
                                                      MeasureSpec.getSize(widthMeasureSpec));
                if (narrow != narrowLength)
                {
                    plateLength(narrow);
                }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }

        /**
         * Whether the full plate of a length, its time {@code words} wide after a {@code glyph} and a {@code gap}, with
         * {@code padding} on its sides and {@code inset} from the cell's edges, is wider than a cell {@code cellWidth}.
         */
        static boolean lengthIsNarrow(final float words, final int glyph, final int gap, final int padding,
                                      final int inset, final int cellWidth)
        {
            return words + glyph + gap + 2 * padding + 2 * inset > cellWidth;
        }

        /**
         * KHANDAQ (redesign v2, C05 album): the plate of the length as the kit draws it over a picture (6 in from
         * the corner, 6 to its sides, 4 between the glyph and the time) or, {@code narrow}, as over the kit's narrow
         * tiles (2 in, 4 to its sides, 2 between), for a cell the full plate does not fit.
         */
        private void plateLength(final boolean narrow)
        {
            narrowLength = narrow;
            final Resources res = getResources();
            final int side = res.getDimensionPixelSize(narrow ? R.dimen.kq_space_4 : R.dimen.kq_space_6);
            final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_2);
            final int inset = res.getDimensionPixelSize(narrow ? R.dimen.kq_space_2 : R.dimen.kq_space_6);
            length.setPadding(side, vertical, side, vertical);
            length.setCompoundDrawablePadding(
                    res.getDimensionPixelSize(narrow ? R.dimen.kq_space_2 : R.dimen.kq_space_4));
            ((LayoutParams) length.getLayoutParams()).setMargins(inset, inset, inset, inset);
        }

        /** KHANDAQ (task 14, part 2): the shape q of the picture it shows; 0 while it is not known. */
        int shape()
        {
            return shape;
        }

        /** The shape of the picture of {@code key} was found: its grid is told, if the cell still shows it. */
        private void takeShape(final String key, final int q)
        {
            if (!key.equals(shown) || (q <= 0) || (q == shape))
            {
                return;
            }
            shape = q;
            if (getParent() instanceof AlbumGridView)
            {
                ((AlbumGridView) getParent()).shapesChanged();
            }
        }

        /** Shows the length of the video this cell shows, if it is still the one. */
        private void showLength(final String key, final long durationMs)
        {
            final String label = MediaAlbum.videoLength(durationMs);
            showLength(key.equals(shown) ? label : null);
        }

        /** The length of its video at the top start corner, or none for null. */
        void showLength(@Nullable final String label)
        {
            hasLength = label != null;
            length.setText(hasLength ? label : "");
            length.setVisibility(hasLength ? View.VISIBLE : View.GONE);
            requestLayout();
        }

        /**
         * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): what the cell is ({@code kind}, Photo or Video), the sign of its
         * state in the middle ({@code said}, null for none), its state in words for TalkBack ({@code spoken}) and
         * whether its video plays ({@code playable}: the play glyph in the middle).
         */
        void showMarks(final String kind, @Nullable final String said, @Nullable final String spoken,
                       final boolean playable)
        {
            hasState = said != null;
            hasPlay = playable && !hasState;
            state.setText(said);
            state.setVisibility(hasState ? View.VISIBLE : View.GONE);
            play.setVisibility(hasPlay ? View.VISIBLE : View.GONE);
            // A mark a plate hides still says the state: the cell says it whole, and a tap on it acts.
            setContentDescription(MediaAlbumPlates.spoken(kind, spoken, SpokenJoin.of(getContext())));
            requestLayout();
        }

        /** What the cell has over its picture now, for the grid to place (MediaAlbumPlates.place). */
        MediaAlbumPlates.Marks marks()
        {
            final MediaAlbumPlates.Marks marks = new MediaAlbumPlates.Marks();
            if (hasState)
            {
                marks.stateWidth = state.getMeasuredWidth();
                marks.stateHeight = state.getMeasuredHeight();
            }
            marks.play = hasPlay;
            if (hasLength)
            {
                marks.length = new RectF(length.getLeft(), length.getTop(), length.getRight(), length.getBottom());
            }
            return marks;
        }

        /**
         * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): nothing of the cell under a plate. Its mark in the middle stands
         * where {@code placed} says or is hidden there, still said and acting on a tap; its length shows or gives way.
         */
        void place(final MediaAlbumPlates.Placed placed)
        {
            final View middle = hasState ? state : (hasPlay ? play : null);
            if (middle != null)
            {
                if (middle == play && placed.playSide > 0)
                {
                    play.measure(MeasureSpec.makeMeasureSpec(placed.playSide, MeasureSpec.EXACTLY),
                                 MeasureSpec.makeMeasureSpec(placed.playSide, MeasureSpec.EXACTLY));
                }
                if (placed.mark != null)
                {
                    middle.layout(Math.round(placed.mark.left), Math.round(placed.mark.top),
                                  Math.round(placed.mark.right), Math.round(placed.mark.bottom));
                }
                // Invisible, not gone: the cell keeps its size and its tap; nothing asks for a layout again.
                middle.setVisibility(placed.markHidden ? View.INVISIBLE : View.VISIBLE);
            }
            if (hasLength)
            {
                length.setVisibility(placed.lengthShown ? View.VISIBLE : View.INVISIBLE);
            }
        }

        /** Shows the item of {@code row}, or an empty cell for null; the item as shown, or null. */
        @Nullable
        Cell bind(final Album album, final Object row, final View container)
        {
            final Context context = getContext();
            // A long press anywhere on the album opens the album's menu.
            setOnLongClickListener((container != null) ? v -> container.performLongClick() : null);
            if (row == null)
            {
                // An item that has not come yet, while the album still moves.
                clearPicture(context);
                showMarks("", null, null, false);
                showLength(null);
                setOnClickListener(null);
                setClickable(false);
                setContentDescription(null);
                AirQuickReaction.mark(this, null);
                return null;
            }
            final Cell cell = album.group ? Cell.ofGroup(context, (GroupMessage) row)
                                          : Cell.drawnDirect(context, (Message) row);
            if (!cell.video)
            {
                showLength(null);
            }
            if (cell.here)
            {
                showPicture(context, cell);
            }
            else
            {
                clearPicture(context);
                showLength(null);
            }
            final String said = cell.stateText();
            showMarks(context.getString(cell.video ? R.string.media_label_video : R.string.media_label_photo), said,
                      cell.spokenState(context), cell.video && cell.here);
            setOnClickListener(v -> cell.tap(v.getContext(), album, container));
            // KHANDAQ (MSG-45): an item opens on a tap, which waits for a double tap where the album takes one.
            AirQuickReaction.mark(this, QuickReaction.Part.PICTURE);
            return cell;
        }

        private void clearPicture(final Context context)
        {
            shape = 0;
            if (shown != null)
            {
                GlideApp.with(context).clear(picture);
                picture.setImageDrawable(null);
                shown = null;
            }
        }

        private void showPicture(final Context context, final Cell cell)
        {
            final String key = cell.id + ":" + cell.path;
            if (key.equals(shown))
            {
                return;
            }
            // Not the shape of the item this cell showed before.
            shape = 0;
            try
            {
                if (cell.video)
                {
                    shown = key;
                    shape = MediaAlbumShapes.known(cell.path);
                    // KHANDAQ (task 14, part 2): its shape is read with its first picture and told with its length.
                    // KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the frame alone; the cell draws its play glyph.
                    ChatMediaHelper.bindVideoPreviewSavedLater(context, cell.path, cell.id, cell.exportPathLater(),
                                                               picture, durationMs -> {
                                                                   showLength(key, durationMs);
                                                                   takeShape(key, MediaAlbumShapes.known(cell.path));
                                                               }, false);
                    return;
                }
                final Object model = cell.model();
                if (model == null)
                {
                    return;
                }
                GlideApp.with(context).load(model).apply(new RequestOptions().centerCrop())
                        .diskCacheStrategy(DiskCacheStrategy.NONE).priority(Priority.LOW).into(picture);
                shown = key;
                // KHANDAQ (task 14, part 2): the shape of the photo, from its file, not from the picture loaded.
                shape = MediaAlbumShapes.known(cell.path);
                if (shape == 0)
                {
                    MediaAlbumShapes.findPhoto(context, cell.path, q -> takeShape(key, q));
                }
            }
            catch (Exception e)
            {
                android.util.Log.i(TAG, "showPicture:EE:" + e.getMessage());
            }
        }
    }

    /**
     * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the play glyph of a video in a cell of an album, drawn as
     * composeVideoThumb draws it on the frame of a video on its own, as large as the view.
     */
    static final class PlayGlyphView extends View
    {
        PlayGlyphView(final Context context)
        {
            super(context);
        }

        @Override
        protected void onDraw(final Canvas canvas)
        {
            super.onDraw(canvas);
            ChatMediaHelper.drawPlay(canvas, getWidth() / 2f, getHeight() / 2f, Math.min(getWidth(), getHeight()) / 2f);
        }
    }

    /** What a cell shows of one item, and what a tap on it does. */
    static final class Cell
    {
        Message message;
        GroupMessage groupMessage;
        long id;
        boolean video;
        boolean own;
        boolean here;
        boolean storageFramework;
        String path;
        String exportPath;
        /** Drawn on the main thread (drawnDirect): where it was saved to the phone is read later (exportPathLater). */
        boolean exportLater;
        ChatTransferProgressHelper.Snapshot snapshot;
        /** Theirs, offered and not accepted: a tap accepts it (between two people) or fetches it (in a group). */
        boolean waiting;

        /**
         * Whether the bytes of a file between two people are on this device, as its cell says: ours always, theirs once
         * complete. KHANDAQ (inbox #122): without the cell's transfer state, which asks the core about the person.
         */
        static boolean hereDirect(final Message m)
        {
            return (m.direction == 1) || HelperFiletransfer.is_message_file_complete(m);
        }

        /** Whether the bytes of a file of a group are on this device, as its cell says. */
        static boolean hereGroup(final GroupMessage g)
        {
            return HelperFiletransfer.isGroupMessageMediaReady(g, null);
        }

        static Cell ofDirect(final Context context, final Message m)
        {
            return ofDirect(context, m, false);
        }

        /**
         * KHANDAQ (ANR, 17.12.2026): a cell as a bind draws it on the main thread: whether it is here by its facts
         * (FileRowFacts.complete), and where it was saved to the phone left to its preview's thread (exportPathLater).
         * Every bind of an album asked FileDB twice, the store and the phone's folder for each cell of theirs.
         */
        static Cell drawnDirect(final Context context, final Message m)
        {
            return ofDirect(context, m, true);
        }

        private static Cell ofDirect(final Context context, final Message m, final boolean drawn)
        {
            final Cell c = new Cell();
            c.message = m;
            c.id = m.id;
            c.own = m.direction == 1;
            final String mime = HelperFiletransfer.guess_message_file_mime_type(context, m);
            c.video = (mime != null) && mime.startsWith("video/");
            c.storageFramework = m.storage_frame_work;
            c.path = m.filename_fullpath;
            c.exportLater = !c.own && drawn;
            c.exportPath = (c.own || drawn) ? null : HelperFiletransfer.check_if_incoming_file_was_exported(m);
            c.here = c.own || (drawn ? FileRowFacts.complete(m) : hereDirect(m));
            c.snapshot = ChatTransferProgressHelper.snapshotFromMessage(context, m, c.own);
            c.waiting = !c.own && !c.here && !m.ft_accepted && (m.state == TOX_FILE_CONTROL_PAUSE.value);
            return c;
        }

        static Cell ofGroup(final Context context, final GroupMessage g)
        {
            final Cell c = new Cell();
            c.groupMessage = g;
            c.id = g.id;
            c.own = g.direction == 1;
            c.video = HelperFiletransfer.isGroupVideoMessage(context, g);
            c.path = HelperFiletransfer.resolveGroupMessageMediaPath(g);
            c.here = hereGroup(g);
            c.snapshot = ChatTransferProgressHelper.snapshotFromGroupMessage(context, g, c.own);
            c.waiting = !c.own && !c.here
                        && !HelperGroup.ngc_incoming_download_allowed(g);
            return c;
        }

        Object model()
        {
            return modelOf(path, storageFramework);
        }

        /**
         * What Glide loads the picture of a file from: the system's URI of one chosen through it, the plain file, or
         * the file of the encrypted store; null for no path. KHANDAQ (MED-29): the tiles of the chat's gallery too.
         */
        @Nullable
        static Object modelOf(@Nullable final String path, final boolean storageFramework)
        {
            if (path == null)
            {
                return null;
            }
            if (storageFramework)
            {
                return Uri.parse(path);
            }
            final java.io.File plain = new java.io.File(path);
            if (plain.isFile())
            {
                return plain;
            }
            return VFS_ENCRYPT ? new info.guardianproject.iocipher.File(path) : plain;
        }

        /** Where it was saved to the phone, for a thread off the main one: read there for a drawn cell. */
        Supplier<String> exportPathLater()
        {
            final String known = exportPath;
            final Message m = message;
            return (exportLater && (m != null)) ? () -> HelperFiletransfer.check_if_incoming_file_was_exported(m)
                                                : () -> known;
        }

        /** KHANDAQ (task 14): the bytes of its file as far as they are known: its transfer's, else the file's here. */
        long bytes()
        {
            if ((snapshot != null) && (snapshot.bytesTotal > 0L))
            {
                return snapshot.bytesTotal;
            }
            if ((path == null) || storageFramework)
            {
                return 0L;
            }
            try
            {
                final java.io.File plain = new java.io.File(path);
                if (plain.isFile())
                {
                    return plain.length();
                }
                if (VFS_ENCRYPT)
                {
                    final info.guardianproject.iocipher.File kept = new info.guardianproject.iocipher.File(path);
                    return kept.isFile() ? kept.length() : 0L;
                }
            }
            catch (Exception ignored)
            {
            }
            return 0L;
        }

        /**
         * KHANDAQ (task 14): what it does now, as the progress of the whole album counts it. One of theirs that waits
         * for Accept or stopped neither moves nor fails: only ours does.
         */
        MediaAlbum.ItemMove move()
        {
            if (waiting)
            {
                // Offered and not accepted: its snapshot may say it transfers, but nothing of it moves.
                return new MediaAlbum.ItemMove(MediaAlbum.Move.NOTHING, bytes(), 0L);
            }
            final ChatTransferProgressHelper.Phase phase = (snapshot == null) ? ChatTransferProgressHelper.Phase.IDLE
                                                                              : snapshot.phase;
            switch (phase)
            {
                case COMPLETE:
                    return new MediaAlbum.ItemMove(MediaAlbum.Move.WHOLE, bytes(), 0L);
                case TRANSFERRING:
                    return new MediaAlbum.ItemMove(MediaAlbum.Move.MOVES, bytes(), snapshot.bytesDone);
                case PENDING:
                    return new MediaAlbum.ItemMove(own ? MediaAlbum.Move.WAITS : MediaAlbum.Move.NOTHING, bytes(), 0L);
                case FAILED:
                    return new MediaAlbum.ItemMove(own ? MediaAlbum.Move.FAILED : MediaAlbum.Move.NOTHING, bytes(), 0L);
                default:
                    return new MediaAlbum.ItemMove((here && !own) ? MediaAlbum.Move.WHOLE : MediaAlbum.Move.NOTHING,
                                                   bytes(), 0L);
            }
        }

        /** KHANDAQ (task 14): one of ours that failed, which Send again sends alone. */
        boolean failedOurs()
        {
            return own && (snapshot != null) && (snapshot.phase == ChatTransferProgressHelper.Phase.FAILED);
        }

        /**
         * KHANDAQ (X-1): one of ours still going or waiting to go, which Cancel sending of the album's menu stops: its
         * bytes move, or it waits to (ChatTransferProgressHelper.isAbandonableQueuedSend).
         */
        boolean goingOurs()
        {
            return own && (snapshot != null) && ((snapshot.phase == ChatTransferProgressHelper.Phase.TRANSFERRING)
                                                 || ChatTransferProgressHelper.isAbandonableQueuedSend(snapshot.phase,
                                                                                                       true));
        }

        /** KHANDAQ (X-1): stops one of ours that goes or waits to go, as the Cancel of its cell does. */
        void cancel(final Context context)
        {
            final ChatTransferProgressHelper.Callbacks callbacks = (message != null)
                    ? ChatTransferProgressHelper.directCallbacks(context, null, message, own)
                    : ChatTransferProgressHelper.groupCallbacks(context, groupMessage, own);
            callbacks.onCancel();
        }

        /**
         * Sends a failed item of ours again, alone and under its id, or fetches one of theirs again: what a tap on its
         * cell does, and for ours Send again of the album's menu (task 14).
         */
        void retry(final Context context)
        {
            final ChatTransferProgressHelper.Callbacks callbacks = (message != null)
                    ? ChatTransferProgressHelper.directCallbacks(context, null, message, own)
                    : ChatTransferProgressHelper.groupCallbacks(context, groupMessage, own);
            callbacks.onRetry();
        }

        /**
         * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the state of the cell in words, for TalkBack: it is said even
         * where a plate over the grid hides its mark. Null for an item that is simply here.
         */
        @Nullable
        String spokenState(final Context context)
        {
            if (waiting)
            {
                return context.getString(R.string.air_file_accept);
            }
            if (snapshot == null)
            {
                return null;
            }
            switch (snapshot.phase)
            {
                case TRANSFERRING:
                    return String.format(Locale.ROOT, "%d%%", Math.max(0, Math.min(100, snapshot.percent)));
                case PENDING:
                    return here ? null : context.getString(R.string.air_file_waits_connection);
                case FAILED:
                    return context.getString(own ? R.string.air_file_failed_outgoing : R.string.air_file_failed_incoming);
                default:
                    return null;
            }
        }

        /** The state over the cell: the arrow of an offered item, its progress, the arrow of Send or Download again. */
        String stateText()
        {
            if (waiting)
            {
                return "↓";
            }
            if (snapshot == null)
            {
                return null;
            }
            switch (snapshot.phase)
            {
                case TRANSFERRING:
                    return String.format(Locale.ROOT, "%d%%", Math.max(0, Math.min(100, snapshot.percent)));
                case PENDING:
                    return here ? null : "…";
                case FAILED:
                    return "↻";
                default:
                    return null;
            }
        }

        /** Accepts or fetches an offered item, sends or fetches a failed one again, or opens one that is here. */
        void tap(final Context context, final Album album, final View container)
        {
            // While messages are being selected, a tap on the album selects it, as on any row.
            final boolean selecting = album.group ? !MainActivity.selected_group_messages.isEmpty()
                                                  : !MainActivity.selected_messages.isEmpty();
            if (selecting)
            {
                if (container != null)
                {
                    container.performClick();
                }
                return;
            }
            if (waiting)
            {
                if (message != null)
                {
                    HelperFiletransfer.accept_incoming_filetransfer_by_person(message);
                }
                else
                {
                    ChatMediaHelper.openGroupMessageMedia(context, groupMessage, null);
                }
                return;
            }
            if ((snapshot != null) && (snapshot.phase == ChatTransferProgressHelper.Phase.FAILED))
            {
                retry(context);
                return;
            }
            if (here)
            {
                MediaAlbumViewer.open(context, album, id);
            }
        }
    }

    private static String upper(final String s)
    {
        return (s == null) ? "" : s.toUpperCase(Locale.ROOT);
    }
}
