package com.zoffcc.applications.trifa;

import android.util.Log;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rules 33 and 34): where a message of a group stands, put on its row
 * once, as the row is stored (HelperGroup.insert_into_group_message_db, AndroidBackupImport), into
 * GroupMessage.forum_topic: the id of its topic, null for General and for a private message. Nothing moves a row after:
 * an edit, a reaction and a deletion change the row they name and not its place, and a file, a caption or a quoted
 * message that comes later leaves the rows stored before it where they are.
 * <ul>
 * <li>A file: in the topic of its id (ForumTopicRules.fileTopic).</li>
 * <li>The caption of a photo or an album, the line of a forwarded file: where its file stands, as the row of the file
 * keeps it, the file as the chat draws them together today, among the latest rows of the group ({@link #LATEST_ROWS}:
 * they come within 5 s of it). A file stored before the topics stands in General, whatever its id names, and so do
 * its caption and its line, with it. An event is the caption and the line of no file.</li>
 * <li>An event: in the topic that it names.</li>
 * <li>A reply: where the message that it quotes stands, when it is here: the one the quote over the reply finds among
 * the rows of the while of its head (ReplyHeads.targetRowId), a picture by the words of its caption, the rows in the
 * order they were stored. When that message is private, or nobody confirmed its author, nothing is quoted: as a
 * text.</li>
 * <li>A text: in the topic of its block, else in General.</li>
 * </ul>
 */
final class ForumTopicPlaces
{
    private static final String TAG = "ForumTopicPlaces";

    /** The latest rows of a group read for the file of a caption or of a line. */
    static final int LATEST_ROWS = 32;

    /**
     * KHANDAQ (task 48): the groups this device knows to have topics, by their id as their rows keep it: a row of the
     * group stands in a topic, read as the profile opens ({@link #readGroupsWithTopics}) and kept as each row is
     * stored, or the group holds a topic ({@link #groupHasTopics}). A row of any other group stands in General unless
     * it carries a topic of its own, a block, an event or the id of a file of a topic: the message it quotes and the
     * file of its caption are rows of its group, which stand in General. So it is placed without a query, and a group
     * without topics pays nothing for them as its rows are stored.
     */
    private static final Set<String> WITH_TOPICS = ConcurrentHashMap.newKeySet();

    /**
     * The first group after the one bound that a row in a topic names: one step of index_forum_topic_on_GroupMessage,
     * which holds those rows alone (ForumTopicMigrationTest).
     */
    static final String NEXT_GROUP_WITH_TOPICS_SQL = "SELECT `group_identifier` FROM `GroupMessage` WHERE "
                                                     + "`forum_topic` IS NOT NULL AND `group_identifier` > ? ORDER BY "
                                                     + "`group_identifier` LIMIT 1";

    /**
     * The groups with a row in the table of the topics held (ForumTopicBook): a topic held, or the mute of one that
     * went. By the primary key of the table, no row of it read (ForumTopicMigrationTest).
     */
    static final String GROUPS_HOLDING_TOPICS_SQL = "SELECT DISTINCT `group_identifier` FROM `" + ForumTopicBook.TABLE
                                                    + "`";

    /** KHANDAQ (rule 42, 12.15): the groups we left, whose rows and topics held put none into topics. */
    static final String GROUPS_WE_LEFT_SQL = "SELECT `group_identifier` FROM `GroupDB` WHERE `group_we_left` IN (1, "
                                             + "'true')";

    /** The rows of a group that a place is looked for among. */
    interface Rows
    {
        /** The latest rows stored for the group, at most {@code max}, the latest first. */
        List<GroupMessage> latest(String group, int max);

        /**
         * The rows of the group sent or received after {@code fromMs} and before {@code toMs}, as sorm's Between, each
         * once: the ones sent first, then the ones received, each by its time of sending (HelperReply.rowsNear).
         */
        List<GroupMessage> dated(String group, long fromMs, long toMs);
    }

    /**
     * The rows of the profile's database. The latest of a group are read from its newest on, by
     * index_group_identifier_on_GroupMessage; the ones dated near a time by an index of the time, the few rows of those
     * seconds of every group (GroupMessage.group_identifierDatedEq): sent, by index_dated_on_GroupMessage; received, by
     * index_rcvd_timestamp_on_GroupMessage. Neither reads every row of the group as a row of it is stored (task 48).
     */
    static final Rows DATABASE = new Rows()
    {
        @Override
        public List<GroupMessage> latest(final String group, final int max)
        {
            final OrmaDatabase db = TrifaToxService.orma;
            if (db == null)
            {
                return Collections.emptyList();
            }
            return db.selectFromGroupMessage().group_identifierEq(group).orderByIdDesc().limit(max).toList();
        }

        @Override
        public List<GroupMessage> dated(final String group, final long fromMs, final long toMs)
        {
            final OrmaDatabase db = TrifaToxService.orma;
            if (db == null)
            {
                return Collections.emptyList();
            }
            final Map<Long, GroupMessage> dated = new LinkedHashMap<>();
            for (final GroupMessage row : db.selectFromGroupMessage().group_identifierDatedEq(group)
                                            .sent_timestampDatedBetween(fromMs, toMs).orderBySent_timestampAsc()
                                            .toList())
            {
                dated.put(row.id, row);
            }
            for (final GroupMessage row : db.selectFromGroupMessage().group_identifierDatedEq(group)
                                            .rcvd_timestampBetween(fromMs, toMs).orderBySent_timestampAsc().toList())
            {
                dated.put(row.id, row);
            }
            return new ArrayList<>(dated.values());
        }
    };

    /** No rows: a place by the message alone. */
    static final Rows NONE = new Rows()
    {
        @Override
        public List<GroupMessage> latest(final String group, final int max)
        {
            return Collections.emptyList();
        }

        @Override
        public List<GroupMessage> dated(final String group, final long fromMs, final long toMs)
        {
            return Collections.emptyList();
        }
    };

    private static volatile Rows rows = DATABASE;

    /** The id {@link #fileOf} gives the text whose file it looks for: no row's. */
    private static final long TEXT_ROW = Long.MAX_VALUE;

    private ForumTopicPlaces()
    {
    }

    /** For tests: the rows looked among; null for the database again. */
    static void useForTest(@Nullable final Rows forTest)
    {
        rows = (forTest == null) ? DATABASE : forTest;
    }

    /**
     * As a profile opens (MainActivity.open_profile_database), before a row of it is stored: the groups a row of which
     * stands in a topic, each by one step of their index, and those alone; then the groups with a row of the topics
     * held, in one statement. KHANDAQ (rule 42, 12.15): but no group we left, read first in one statement.
     */
    static void readGroupsWithTopics()
    {
        WITH_TOPICS.clear();
        final Set<String> left = new java.util.HashSet<>();
        for (final Object[] row : OrmaDatabase.run_query_rows_with_args(GROUPS_WE_LEFT_SQL, 1))
        {
            if (row[0] instanceof String)
            {
                left.add(((String) row[0]).toLowerCase(Locale.ROOT));
            }
        }
        String after = "";
        while (true)
        {
            final List<Object[]> next = OrmaDatabase.run_query_rows_with_args(NEXT_GROUP_WITH_TOPICS_SQL, 1, after);
            final Object group = next.isEmpty() ? null : next.get(0)[0];
            if (!(group instanceof String) || (((String) group).compareTo(after) <= 0))
            {
                break;
            }
            after = (String) group;
            if (!left.contains(after.toLowerCase(Locale.ROOT)))
            {
                groupHasTopics(after);
            }
        }
        for (final Object[] row : OrmaDatabase.run_query_rows_with_args(GROUPS_HOLDING_TOPICS_SQL, 1))
        {
            if ((row[0] instanceof String) && !left.contains(((String) row[0]).toLowerCase(Locale.ROOT)))
            {
                groupHasTopics((String) row[0]);
            }
        }
    }

    /**
     * The group {@code groupId} has topics: its rows are placed by the rows they follow from now on, and its peers that
     * join are told the topics (ForumTopics.onPeerJoined). Its id as the group's rows keep it, in any case.
     */
    static void groupHasTopics(@Nullable final String groupId)
    {
        if (groupId != null)
        {
            WITH_TOPICS.add(groupId.toLowerCase(Locale.ROOT));
        }
    }

    /** Whether this device knows the group {@code groupId} to have topics. */
    static boolean knowsTopicsOf(@Nullable final String groupId)
    {
        return (groupId != null) && WITH_TOPICS.contains(groupId.toLowerCase(Locale.ROOT));
    }

    /**
     * KHANDAQ (rule 42, 12.15): the group {@code groupId} was left or deleted here (ForumTopics.groupLeft,
     * HelperGroup.set_group_group_we_left): it is no group with topics any more, until a row of it in a topic or a
     * topic held for it comes again.
     */
    static void groupGone(@Nullable final String groupId)
    {
        if (groupId != null)
        {
            WITH_TOPICS.remove(groupId.toLowerCase(Locale.ROOT));
        }
    }

    /** A profile imported over this one (ForumTopics.everythingGone), and tests: no group is known to have topics. */
    static void everythingGone()
    {
        WITH_TOPICS.clear();
    }

    /** Puts on {@code m}, about to be stored, where it stands. */
    static void beforeInsert(@Nullable final GroupMessage m)
    {
        if (m == null)
        {
            return;
        }
        // KHANDAQ (rule 42, 12.15): a row of a member hidden here puts no group into topics: in a group not known to
        // have topics it stands in General, its block, the id of its file or the topic of its event read for nothing.
        // An event of theirs is still taken by the role of its author (rule 9, ForumTopics.beforeInsert).
        final boolean placed = knowsTopicsOf(m.group_identifier) || !GroupHiddenMembers.hides(m);
        try
        {
            m.forum_topic = placed ? placeOf(m, rows) : null;
        }
        catch (Throwable e)
        {
            // No database at hand: where the message puts itself.
            m.forum_topic = placed ? placeOf(m, NONE) : null;
            Log.i(TAG, "beforeInsert:EE:" + e.getMessage());
        }
        if (m.forum_topic != null)
        {
            groupHasTopics(m.group_identifier);
        }
    }

    /** Where the row {@code m} stands: the id of its topic; null for General and for none. */
    @Nullable
    static String placeOf(final GroupMessage m, final Rows rows)
    {
        if ((m.private_message != 0) || (m.group_identifier == null)
            || TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey))
        {
            // A private message stands in none; a line of this device is no message of the group.
            return null;
        }
        if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            return ForumTopicRules.fileTopic(m.msg_id_hash, true);
        }
        if (GroupBeginCaption.isCaptionRow(m))
        {
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4; rule 33): a row of the caption in the fields of its
            // file stands where its file stands, as the row of its file keeps it, whatever kind of file it is.
            final GroupMessage file = GroupBeginCaption.fileOf(m);
            return (file == null) ? null : topicOf(file.forum_topic);
        }
        final ForumTopicRules.Message message = new ForumTopicRules.Message();
        message.text = m.text;
        if (ForumTopicRules.readEvent(m.text).event == null)
        {
            if (!knowsTopicsOf(m.group_identifier) && (ForumTopicRules.readBlock(m.text).topic == null))
            {
                // A text of no topic in a group of none: General, with no query (WITH_TOPICS).
                return null;
            }
            final GroupMessage file = fileOf(m, rows.latest(m.group_identifier, LATEST_ROWS));
            if (file != null)
            {
                // Rule 33: where their file stands, as its row keeps it (rule 34), not as its id names.
                return topicOf(file.forum_topic);
            }
            message.quotedStandsIn = quotedPlace(m, rows);
        }
        return topicOf(ForumTopicRules.standsIn(message));
    }

    @Nullable
    private static String topicOf(@Nullable final String standsIn)
    {
        return ForumTopicRules.isTopicId(standsIn) ? standsIn : null;
    }

    /**
     * The file whose caption or line the text {@code m} is, among {@code latest} (the latest rows of its group, the
     * latest first), as the chat draws them, the text after every row of its time: the line of a forwarded file
     * (ForwardLine.lineOf), the caption of an album (MediaAlbum.assemble), else the caption of the photo or the video
     * right before it (ChatCaptionHelper.draws_as_group_caption). Null for none.
     */
    @Nullable
    static GroupMessage fileOf(final GroupMessage m, final List<GroupMessage> latest)
    {
        final List<GroupMessage> shown = new ArrayList<>(latest.size() + 1);
        for (final GroupMessage row : latest)
        {
            if ((row != null) && (row != m))
            {
                shown.add(row);
            }
        }
        // The order of the chat (GroupMessageLayoutHelper.sortMessagesForChatDisplay).
        Collections.sort(shown, (a, b) -> {
            final int byTime = Long.compare(GroupMessageLayoutHelper.effectiveSortTimestampMs(a),
                                            GroupMessageLayoutHelper.effectiveSortTimestampMs(b));
            return (byTime != 0) ? byTime : Long.compare(a.id, b.id);
        });
        final long time = GroupMessageLayoutHelper.effectiveSortTimestampMs(m);
        int at = shown.size();
        while ((at > 0) && (GroupMessageLayoutHelper.effectiveSortTimestampMs(shown.get(at - 1)) > time))
        {
            at--;
        }
        shown.add(at, m);

        final List<ForwardLine.Row> lines = new ArrayList<>(shown.size());
        for (final GroupMessage row : shown)
        {
            lines.add(ForwardLineUi.rowOf(row));
        }
        for (int i = at - 1; i >= 0; i--)
        {
            final ForwardLine.Row row = lines.get(i);
            if ((row != null) && row.file && (ForwardLine.lineOf(lines, i, true) == at))
            {
                return shown.get(i);
            }
        }

        final long now = System.currentTimeMillis();
        final List<MediaAlbum.Row> items = new ArrayList<>(shown.size());
        for (final GroupMessage row : shown)
        {
            final MediaAlbum.Row item = MediaAlbumUi.rowOf(row, now);
            items.add((row != m) ? item : new MediaAlbum.Row(TEXT_ROW, item.file, item.author, item.id, item.timeMs,
                                                              item.plain, item.movedMs));
        }
        final MediaAlbum.Assembly albums = MediaAlbum.assemble(false, now, items);
        for (final MediaAlbum.Grid grid : albums.grids)
        {
            if (grid.caption == TEXT_ROW)
            {
                final long last = grid.items.get(grid.shape.count - 1);
                return rowOf(shown, (last >= 0) ? last : grid.firstItem());
            }
        }

        if (at > 0)
        {
            final GroupMessage before = shown.get(at - 1);
            if ((albums.gridOf(before.id) == null)
                && ChatCaptionHelper.draws_as_group_caption(MainActivity.context_s, before, m))
            {
                return before;
            }
        }
        return null;
    }

    @Nullable
    private static GroupMessage rowOf(final List<GroupMessage> rows, final long id)
    {
        for (final GroupMessage row : rows)
        {
            if (row.id == id)
            {
                return row;
            }
        }
        return null;
    }

    /**
     * Where the message that the reply {@code m} quotes stands (ForumTopicRules.GENERAL or a topic), when that message
     * is here; null for no reply and for a reply whose message is not here. It is looked for among the rows of the
     * group dated near the time the head names, wherever they stand, as the quote over the reply finds it.
     */
    @Nullable
    static String quotedPlace(final GroupMessage m, final Rows rows)
    {
        final MessageReplyHelper.ReplyMeta head = MessageReplyHelper.parse(m.text).reply;
        if ((head == null) || head.legacyQuote || (head.sortTimestampMs <= 0L))
        {
            return null;
        }
        // As the quote over a reply finds its message: dated within ReplyTargetMatcher.SAME_TIME_MS, and the captions
        // of the pictures among them, which come up to MediaAlbum.CAPTION_WINDOW_MS after a picture.
        final long from = head.sortTimestampMs - ReplyTargetMatcher.SAME_TIME_MS - 1L;
        final long to = head.sortTimestampMs + ReplyTargetMatcher.SAME_TIME_MS + MediaAlbum.CAPTION_WINDOW_MS + 1L;
        final GroupMessage quoted = quoted(rows.dated(m.group_identifier, from, to), head);
        if (quoted == null)
        {
            return null;
        }
        return ForumTopicRules.isTopicId(quoted.forum_topic) ? quoted.forum_topic : ForumTopicRules.GENERAL;
    }

    /**
     * The message among {@code dated} that the head names, as the quote over the reply finds it
     * (ReplyHeads.targetRowId, tools/replies target): among the messages dated within ReplyTargetMatcher.SAME_TIME_MS
     * of its time, of any author and to anybody, by its words, then its author, then its time, a photo or a video by
     * the words of its caption. Null when that is none, or a private message, or one whose author nobody confirmed:
     * none of them is quoted to the group.
     */
    @Nullable
    private static GroupMessage quoted(final List<GroupMessage> dated, final MessageReplyHelper.ReplyMeta head)
    {
        // In the order this device stored them, as they came (docs/DESIGN-group-topics.md 12.8 rule 33): words stored
        // before a picture are no caption of it, whatever their times.
        final List<GroupMessage> stored = new ArrayList<>(dated);
        Collections.sort(stored, (a, b) -> Long.compare(a.id, b.id));
        final Map<Long, GroupMessage> captions = captionsOf(stored);
        final List<ReplyHeads.Near> near = new ArrayList<>(stored.size());
        for (final GroupMessage row : stored)
        {
            if (ReplyTargetMatcher.distance(row.sent_timestamp, row.rcvd_timestamp, head.sortTimestampMs)
                <= ReplyTargetMatcher.SAME_TIME_MS)
            {
                final GroupMessage caption = captions.get(row.id);
                near.add(ReplyHeads.Near.of(row, ReplyTargetMatcher.groupRow(
                        row, () -> (caption == null) ? null : caption.text)));
            }
        }
        final long found = ReplyHeads.targetRowId(near, head);
        return (found < 0L) ? null : rowOf(stored, found);
    }

    /**
     * The caption of each photo and video among {@code stored}, in the order this device stored them, by the id of its
     * row: the caption of its album (MediaAlbum.assemble), else the text stored right after it that draws as its
     * caption (ChatCaptionHelper.draws_as_group_caption). A picture says the words of its caption as the caption's row
     * holds them (tools/replies words_of), and nothing of the line of its forward.
     */
    private static Map<Long, GroupMessage> captionsOf(final List<GroupMessage> stored)
    {
        final long now = System.currentTimeMillis();
        final List<MediaAlbum.Row> items = new ArrayList<>(stored.size());
        for (final GroupMessage row : stored)
        {
            items.add(MediaAlbumUi.rowOf(row, now));
        }
        final MediaAlbum.Assembly albums = MediaAlbum.assemble(false, now, items);
        final Map<Long, GroupMessage> captions = new HashMap<>();
        for (final MediaAlbum.Grid grid : albums.grids)
        {
            final GroupMessage caption = (grid.caption >= 0) ? rowOf(stored, grid.caption) : null;
            if (caption != null)
            {
                for (final long row : grid.rows())
                {
                    captions.put(row, caption);
                }
            }
        }
        for (int at = 0; (at + 1) < stored.size(); at++)
        {
            final GroupMessage file = stored.get(at);
            if ((albums.gridOf(file.id) == null)
                && ChatCaptionHelper.draws_as_group_caption(MainActivity.context_s, file, stored.get(at + 1)))
            {
                captions.put(file.id, stored.get(at + 1));
            }
        }
        return captions;
    }
}
