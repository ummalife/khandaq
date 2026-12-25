package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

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
import java.util.Objects;
import java.util.Set;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;

/**
 * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the line of a forwarded file in the chat on
 * screen (ForwardLine). Each adapter keeps an {@link Index}, the line of each file of its rows, made again only when
 * its rows change. The row of a line collapses, as a merged caption does (ChatCaptionHelper); its file says
 * "Forwarded from" and the name over itself, as a forwarded text does (AirTranscript), on the side of whom sent it,
 * ours too, and a photo or a video shows the words of its line as its caption. An album draws its own: its caption is
 * its line (MediaAlbumUi).
 */
final class ForwardLineUi
{
    private static final String TAG = "trifa.ForwardLineUi";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private ForwardLineUi()
    {
    }

    // ---- the rows of a chat ----

    /** A row of the chat as ForwardLine looks among them; null for one that is neither a file nor a text. */
    @Nullable
    static ForwardLine.Row rowOf(@Nullable final Object o)
    {
        if (o instanceof Message)
        {
            final Message m = (Message) o;
            final String author = (m.direction == 1) ? MediaAlbumUi.SELF : upper(m.tox_friendpubkey);
            if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
            {
                return new ForwardLine.Row(true, author, m.sent_timestamp, m.ft_id_anchor_hex, null, false);
            }
            if (m.TRIFA_MESSAGE_TYPE != TRIFA_MSG_TYPE_TEXT.value)
            {
                return null;
            }
            final String text = HelperMessageEdit.directEditBody(m.text);
            return new ForwardLine.Row(false, author, m.sent_timestamp, m.msg_idv3_hash, text,
                                       HelperLocationMessage.parse(text) != null);
        }
        if (o instanceof GroupMessage)
        {
            final GroupMessage g = (GroupMessage) o;
            final boolean own = g.direction == 1;
            // A member's row is dated when it came (its offer, for a file), as an album's caption is looked for.
            final long ms = (!own && (g.rcvd_timestamp > 0)) ? g.rcvd_timestamp : g.sent_timestamp;
            // An author nobody confirmed (KQ-03) has a line only with a file like that, as with an album: one that
            // claims that key through the member that relayed the file (GRP-29, DESIGN-ngc-signed-history-sync.md
            // section 13, rule 6), or that was kept without such a member as the file was, as before.
            final String author = MediaAlbumUi.groupAuthorOf(g);
            if (g.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
            {
                return new ForwardLine.Row(true, author, ms, g.msg_id_hash, null, ms <= 0L);
            }
            if (g.TRIFA_MESSAGE_TYPE != TRIFA_MSG_TYPE_TEXT.value)
            {
                return null;
            }
            final String text = HelperMessageEdit.groupEditBody(g.text);
            // A private message, a place, a service line and a row whose time is not set are never a line.
            final boolean aside = (g.private_message != 0) || (ms <= 0L)
                                  || TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(g.tox_group_peer_pubkey)
                                  || (HelperLocationMessage.parse(g.text) != null);
            return new ForwardLine.Row(false, author, ms, null, text, aside);
        }
        return null;
    }

    /** The rows among {@code rows} that are the lines of files among them (ForwardLine.linesOf). */
    static Set<Object> linesAmong(final List<?> rows, final boolean group)
    {
        final int[] at = lineIndexes(rows, group);
        final Set<Object> lines = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (final int line : at)
        {
            if (line >= 0)
            {
                lines.add(rows.get(line));
            }
        }
        return lines;
    }

    /** For each row of {@code rows}, the index of its line among them (ForwardLine.linesOf), -1 for none. */
    static int[] lineIndexes(final List<?> rows, final boolean group)
    {
        final List<ForwardLine.Row> all = new ArrayList<>(rows.size());
        for (final Object o : rows)
        {
            all.add(rowOf(o));
        }
        return ForwardLine.linesOf(all, group);
    }

    /** The words a text row holds as a line is read: without a reply's header or a mention block. */
    @Nullable
    static String textOf(@Nullable final Object row)
    {
        if (row instanceof Message)
        {
            return HelperMessageEdit.directEditBody(((Message) row).text);
        }
        if (row instanceof GroupMessage)
        {
            return HelperMessageEdit.groupEditBody(((GroupMessage) row).text);
        }
        return null;
    }

    /**
     * The words a caption row stands for: the words of a line, without its header ("" for none), any other text as it
     * is. An ordinary caption never opens with the header of a forward (ChatCaptionHelper). KHANDAQ (GRP-16,
     * docs/DESIGN-group-topics.md 12.2 rule 4): either without the block of a topic it opens with.
     */
    @Nullable
    static String captionWords(@Nullable final String text)
    {
        final String words = ForumTopicRules.withoutBlock(text);
        final AirForward line = AirForward.ofLine(words);
        return (line == null) ? words : line.words;
    }

    /** As above, null for no words: what a reply names a picture by (ReplyTargetMatcher). */
    @Nullable
    static String wordsOf(@Nullable final String text)
    {
        final String words = captionWords(text);
        return ((words == null) || words.trim().isEmpty()) ? null : words;
    }

    /** A cheap first look: the id begins as a tag that may say a line follows does (forward, album or circle). */
    static boolean mayBeForwarded(@Nullable final String id)
    {
        return (id != null) && (id.length() == 2 * ForwardLine.TAG_BYTES)
               && (id.regionMatches(true, 0, "4B514601", 0, 8) || id.regionMatches(true, 0, "4B514101", 0, 8)
                   || id.regionMatches(true, 0, VideoMessages.TAG_PREFIX_HEX, 0, 8));
    }

    /** Whether the file {@code row} is a photo or a video, whose line has words for its caption; a circle has none. */
    static boolean isPicture(@Nullable final Object row)
    {
        final String name;
        if (row instanceof Message)
        {
            name = CircleRows.directName((Message) row);
        }
        else if (row instanceof GroupMessage)
        {
            final GroupMessage g = (GroupMessage) row;
            name = ((g.file_name != null) && !g.file_name.isEmpty())
                   ? g.file_name : ChatMediaHelper.fileDisplayName(g.text, null, g.filename_fullpath);
        }
        else
        {
            return false;
        }
        if (CircleRows.of(row) != null)
        {
            return false;
        }
        final VideoMessages.Kind kind = VideoMessages.kindOfName(name);
        return (kind == VideoMessages.Kind.PHOTO) || (kind == VideoMessages.Kind.VIDEO);
    }

    /**
     * How the chat shows the line {@code line} of the file {@code file}: the side of the file, the line over it (null
     * for none, as over a text of ours in Saved Messages) and the words of its caption.
     */
    static AirForward.Shown shown(final Object file, @Nullable final Object line)
    {
        if (file instanceof GroupMessage)
        {
            final GroupMessage g = (GroupMessage) file;
            return AirForward.showLine(AirForward.Where.GROUP, AirTranscript.ours(g), AirTranscript.authorConfirmed(g),
                                       textOf(line), () -> HelperGroup.own_author_name(g));
        }
        final Message m = (Message) file;
        final boolean saved = FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey);
        return AirForward.showLine(saved ? AirForward.Where.SAVED : AirForward.Where.PERSON, saved || m.direction == 1,
                                   true, textOf(line), () -> AirTranscript.contactsOwnName(m.tox_friendpubkey));
    }

    /** The words of the line over {@code file}, "Forwarded from" and the name; null for none. */
    @Nullable
    static String said(final Context context, final Object file, @Nullable final AirForward.Shown shown)
    {
        if ((shown == null) || (shown.line == null))
        {
            return null;
        }
        return AirTranscript.forwardLine(context, shown.line, () -> (file instanceof GroupMessage)
                ? HelperFriend.member_fallback_label(((GroupMessage) file).tox_group_peer_pubkey)
                : HelperFriend.contact_fallback_label(((Message) file).tox_friendpubkey));
    }

    // ---- the chat on screen ----

    /**
     * KHANDAQ (Saved Messages, section 5.1): how a file kept in Saved Messages with its line stands, as the chat on
     * screen joined them; null for any other row, and for a file there with no line.
     */
    @Nullable
    static AirForward.Shown shownInSaved(final Message m)
    {
        if ((m.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value) || !mayBeForwarded(m.ft_id_anchor_hex)
            || !FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey))
        {
            return null;
        }
        final MessageListFragment log = MainActivity.message_list_fragment;
        if ((log == null) || (log.adapter == null))
        {
            return null;
        }
        // An album's line is its caption.
        final MediaAlbumUi.Album album = ForwardLine.read(m.ft_id_anchor_hex).kind.equals("album")
                                         ? log.adapter.album_index.albumOf(m.id) : null;
        final Object line = (album != null) ? (album.forwarded() ? album.caption : null)
                                            : log.adapter.line_index.lineOf(m.id);
        return (line == null) ? null : shown(m, line);
    }

    // ---- the unread count (15.12.2026, docs/DESIGN-forward-multi.md 5.1, Unread) ----

    /**
     * The unread count of a person, {@code total} unread rows, a file and its line once: the unread files that say a
     * line follows and the unread lines, found by their tags (ForwardLine.linesCountedWithTheirFiles).
     */
    static int countedFriendUnread(final String friendPubkey, final int total)
    {
        if ((total < 2) || (TrifaToxService.orma == null))
        {
            return total;
        }
        try
        {
            final List<ForwardLine.Row> rows = new ArrayList<>();
            // KHANDAQ (task 48, PWR-03): both reads by index_unread_on_Message (Message.is_newUnread).
            for (final Message m : TrifaToxService.orma.selectFromMessage().tox_friendpubkeyEq(friendPubkey)
                    .is_newUnread().TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).toList())
            {
                if (ForwardLineAlerts.saysALineFollows(ForwardLine.read(m.ft_id_anchor_hex)))
                {
                    rows.add(rowOf(m));
                }
            }
            if (rows.isEmpty())
            {
                return total;
            }
            for (final Message m : TrifaToxService.orma.selectFromMessage().tox_friendpubkeyEq(friendPubkey)
                    .is_newUnread().msg_idv3_hashLike(ForwardLine.TAG_PREFIX_HEX + "%").toList())
            {
                rows.add(rowOf(m));
            }
            return Math.max(0, total - ForwardLine.linesCountedWithTheirFiles(rows, false));
        }
        catch (Exception e)
        {
            return total;
        }
    }

    /**
     * The unread count of a group, {@code total} unread rows, a file and its line once: the unread files that say a
     * line follows and the unread texts that may be their lines, at most 5 s after one of them, in their order.
     */
    static int countedGroupUnread(final String groupIdentifierLower, final int total)
    {
        if ((total < 2) || (TrifaToxService.orma == null))
        {
            return total;
        }
        try
        {
            final Map<String, List<ForwardLine.Row>> byPlace = unreadLineRowsOfGroup(groupIdentifierLower, false);
            final List<ForwardLine.Row> rows = byPlace.isEmpty() ? null : byPlace.values().iterator().next();
            return (rows == null) ? total : Math.max(0, total - ForwardLine.linesCountedWithTheirFiles(rows, true));
        }
        catch (Exception e)
        {
            return total;
        }
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the same for each place of a group with topics, its unread
     * rows counted in {@code totals} by place (ForumTopicRules.GENERAL, or a topic's id): a file and its line stand in
     * one place (rule 33), so each place counts its own; the group's rows are read once for all of them.
     */
    static Map<String, Integer> countedGroupUnreadByPlace(final String groupIdentifierLower,
                                                           final Map<String, Integer> totals)
    {
        final Map<String, Integer> counted = new HashMap<>(totals);
        boolean any = false;
        for (final int total : totals.values())
        {
            any |= (total >= 2);
        }
        if (!any || (TrifaToxService.orma == null))
        {
            return counted;
        }
        try
        {
            for (final Map.Entry<String, List<ForwardLine.Row>> place
                    : unreadLineRowsOfGroup(groupIdentifierLower, true).entrySet())
            {
                final Integer total = totals.get(place.getKey());
                if ((total != null) && (total >= 2))
                {
                    counted.put(place.getKey(),
                                Math.max(0, total - ForwardLine.linesCountedWithTheirFiles(place.getValue(), true)));
                }
            }
        }
        catch (Exception e)
        {
            return new HashMap<>(totals);
        }
        return counted;
    }

    /**
     * The unread files of a group that say a line follows, and the unread texts that may be their lines, in their
     * order: in one list, or by place ({@code byPlace}, ForumTopicScreens.placeKey); none for no such file.
     */
    private static Map<String, List<ForwardLine.Row>> unreadLineRowsOfGroup(final String groupIdentifierLower,
                                                                            final boolean byPlace)
    {
        final Map<String, List<ForwardLine.Row>> rows = new HashMap<>();
        long first = Long.MAX_VALUE;
        long last = Long.MIN_VALUE;
        // KHANDAQ (task 48, PWR-03): both reads by index_unread_on_GroupMessage (GroupMessage.is_newUnread).
        for (final GroupMessage g : TrifaToxService.orma.selectFromGroupMessage()
                .group_identifierEq(groupIdentifierLower).is_newUnread()
                .TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).toList())
        {
            final ForwardLine.Row row = rowOf(g);
            if ((row != null) && ForwardLineAlerts.saysALineFollows(ForwardLine.read(row.id)))
            {
                rowsOf(rows, byPlace ? ForumTopicScreens.placeKey(g.forum_topic) : "").add(row);
                first = Math.min(first, row.ms);
                last = Math.max(last, row.ms);
            }
        }
        if (rows.isEmpty())
        {
            return rows;
        }
        for (final GroupMessage g : TrifaToxService.orma.selectFromGroupMessage()
                .group_identifierEq(groupIdentifierLower).is_newUnread()
                .TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).toList())
        {
            final ForwardLine.Row row = rowOf(g);
            if ((row != null) && (row.ms >= first) && (row.ms <= last + ForwardLine.LINE_MS))
            {
                rowsOf(rows, byPlace ? ForumTopicScreens.placeKey(g.forum_topic) : "").add(row);
            }
        }
        for (final List<ForwardLine.Row> place : rows.values())
        {
            Collections.sort(place, (a, b) -> Long.compare(a.ms, b.ms));
        }
        return rows;
    }

    private static List<ForwardLine.Row> rowsOf(final Map<String, List<ForwardLine.Row>> rows, final String place)
    {
        List<ForwardLine.Row> of = rows.get(place);
        if (of == null)
        {
            of = new ArrayList<>();
            rows.put(place, of);
        }
        return of;
    }

    /** The row id of the line of the file {@code id} of the chat or the group on screen, -1 for none. */
    static long lineIdOf(final boolean group, final long id)
    {
        if (group)
        {
            final GroupMessageListFragment log = MainActivity.group_message_list_fragment;
            final Object line = ((log == null) || (log.adapter == null)) ? null : log.adapter.line_index.lineOf(id);
            return (line == null) ? -1L : MediaAlbumUi.idOf(line);
        }
        final MessageListFragment log = MainActivity.message_list_fragment;
        final Object line = ((log == null) || (log.adapter == null)) ? null : log.adapter.line_index.lineOf(id);
        return (line == null) ? -1L : MediaAlbumUi.idOf(line);
    }

    // ---- an adapter's lines ----

    /** The lines of the files of one adapter's rows, made again when its rows change. Main thread. */
    static final class Index
    {
        final boolean group;
        private final RecyclerView.Adapter<?> adapter;
        private final List<?> list;
        private long signature = Long.MIN_VALUE;
        private Map<Long, Object> lines = Collections.emptyMap();
        private Map<Long, Long> files = Collections.emptyMap();
        /** What each row with a part last drew: a change draws it again. */
        private Map<Long, String> parts = Collections.emptyMap();

        Index(final RecyclerView.Adapter<?> adapter, final List<?> list, final boolean group)
        {
            this.adapter = adapter;
            this.list = list;
            this.group = group;
        }

        /** The row of the line of the file {@code fileId}, or null. */
        @Nullable
        Object lineOf(final long fileId)
        {
            current();
            return lines.get(fileId);
        }

        /**
         * Whether the row {@code id} is the line of a file here, which that file draws, as the last bind knew it: a row
         * asks it of its neighbours (AirBubbles), so the list is not walked again for each of them.
         */
        boolean hides(final long id)
        {
            return files.containsKey(id);
        }

        /** The row id of the file whose line is the row {@code lineId}, -1 for none. */
        long fileOf(final long lineId)
        {
            current();
            final Long file = files.get(lineId);
            return (file == null) ? -1L : file;
        }

        /** The lines of the adapter's rows now. */
        void current()
        {
            final long sig = signatureOf(list);
            if (sig == signature)
            {
                return;
            }
            signature = sig;
            final List<Object> snapshot = new ArrayList<>(list);
            final List<ForwardLine.Row> rows = new ArrayList<>(snapshot.size());
            for (final Object o : snapshot)
            {
                rows.add(rowOf(o));
            }
            final int[] at = ForwardLine.linesOf(rows, group);
            final Map<Long, Object> nowLines = new HashMap<>();
            final Map<Long, Long> nowFiles = new HashMap<>();
            final Map<Long, String> nowParts = new HashMap<>();
            for (int i = 0; i < at.length; i++)
            {
                // An album draws its line itself: its caption (MediaAlbumUi).
                if ((at[i] < 0) || ForwardLine.read(rows.get(i).id).kind.equals("album"))
                {
                    continue;
                }
                final long file = MediaAlbumUi.idOf(snapshot.get(i));
                final Object line = snapshot.get(at[i]);
                final long lineId = MediaAlbumUi.idOf(line);
                nowLines.put(file, line);
                nowFiles.put(lineId, file);
                nowParts.put(file, "file " + lineId + " " + Objects.hashCode(rows.get(at[i]).text));
                nowParts.put(lineId, "line");
            }
            final Set<Long> changed = new HashSet<>(parts.keySet());
            changed.addAll(nowParts.keySet());
            for (final long id : changed)
            {
                if (!Objects.equals(parts.get(id), nowParts.get(id)))
                {
                    post(id);
                }
            }
            lines = nowLines;
            files = nowFiles;
            parts = nowParts;
        }

        /** Draws the row {@code id} again after this frame, and its neighbours' runs. */
        private void post(final long id)
        {
            MAIN.post(() -> {
                final int at = MediaAlbumUi.positionOf(list, id);
                if (at < 0)
                {
                    return;
                }
                adapter.notifyItemChanged(at);
                if (at > 0)
                {
                    adapter.notifyItemChanged(at - 1, MessagelistAdapter.PAYLOAD_CAPTION);
                }
                if (at + 1 < list.size())
                {
                    adapter.notifyItemChanged(at + 1, MessagelistAdapter.PAYLOAD_CAPTION);
                }
            });
        }

        /** What changes the lines: the rows, the ids that may say one follows, the times and the words of texts. */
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
                    sig = sig * 31 + m.id * (file ? 17 : 3) + (mayBeForwarded(id) ? id.hashCode() : 0);
                }
                else if (o instanceof GroupMessage)
                {
                    final GroupMessage g = (GroupMessage) o;
                    final boolean file = g.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value;
                    sig = sig * 31 + g.id * (file ? 17 : 3)
                          + (file ? (mayBeForwarded(g.msg_id_hash) ? g.msg_id_hash.hashCode() : 0)
                                  : ((g.text == null) ? 0 : g.text.length()) * 7L + g.private_message)
                          + g.sent_timestamp * 5 + g.rcvd_timestamp + (ChatCaptionHelper.author_confirmed(g) ? 0 : 11);
                }
            }
            return sig;
        }
    }

    // ---- binding a row ----

    /**
     * After the row at {@code position} is bound (whole or in part): the line of a file collapses, as a merged caption
     * does; any other row stands as it is. ChatCaptionHelper brings a text row back on each bind before this.
     */
    static void afterBind(final Index index, final int position, final RecyclerView.ViewHolder holder)
    {
        try
        {
            if ((position < 0) || (position >= index.list.size()))
            {
                return;
            }
            index.current();
            if (index.hides(MediaAlbumUi.idOf(index.list.get(position))))
            {
                ChatCaptionHelper.collapse_row(holder.itemView, true);
            }
        }
        catch (Exception e)
        {
            android.util.Log.i(TAG, "afterBind:EE:" + e.getMessage());
        }
    }

    /**
     * The line over the file entry {@code itemRoot} of {@code file} (AirFileEntry), and the words of its line as the
     * caption of a photo or a video; none over a file without one. Before the entry is framed and said (its caption
     * then reads as a text does, and TalkBack says the line after the author).
     */
    static void bindFile(final View itemRoot, final Object file, @Nullable final Object line, final AirBubbleFill fill)
    {
        final Context context = itemRoot.getContext();
        final AirForward.Shown shown = (line == null) ? null : shown(file, line);
        final String said = said(context, file, shown);
        showSaid(itemRoot, said, fill);
        if ((shown != null) && isPicture(file))
        {
            ChatCaptionHelper.show_caption(itemRoot, shown.words.trim().isEmpty() ? null : shown.words.trim(), false);
        }
    }

    /** "Forwarded from" and the name over an entry of a file or an album, in the meta of its bubble; null for none. */
    static void showSaid(final View itemRoot, @Nullable final String said, final AirBubbleFill fill)
    {
        itemRoot.setTag(R.id.air_file_spoken_forward, said);
        final TextView view = itemRoot.findViewById(R.id.air_entry_forward);
        if (view == null)
        {
            return;
        }
        view.setVisibility((said == null) ? View.GONE : View.VISIBLE);
        if (said != null)
        {
            view.setText(said);
            view.setTextColor(AirUi.color(itemRoot.getContext(), fill.meta));
        }
    }

    private static String upper(@Nullable final String s)
    {
        return (s == null) ? "" : s.toUpperCase(Locale.ROOT);
    }
}
