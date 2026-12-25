package com.zoffcc.applications.trifa;

import android.util.Log;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.OrmaDatabase;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.5 and 12.10 rule 40): the topics that this device holds for each
 * group, and this device's own mute of a topic. Table {@link #TABLE}, added by step 10264 of the database, a row by
 * group (its id in small letters, as GroupMessage keeps it) and topic id (16 small hex digits).
 * <ul>
 * <li>Each of the three parts of a topic held (rule 16) is unknown while its time is 0: opened ({@code opened_at}, and
 * in {@code opened_by} the key in the group of whoever opened it), named ({@code named_at}, {@code icon}, "" for none,
 * and {@code title}) and the state ({@code state_at}, {@code closed}). The times are Unix seconds, unsigned, as an
 * event's {@code at} is: compared with Long.compareUnsigned.</li>
 * <li>{@code muted_until}: the topic's mute on this device, a Unix time in seconds as a chat's (ChatMute), 0 for none.
 * A row with no part known holds only the mute of a topic that is not held, and is not held.</li>
 * </ul>
 * The topics held stand apart from the messages: clearing the history, deleting an event and a purge leave them, and
 * leaving the group forgets them (rule 21). The profile's backup carries none: they come from a manager of the group
 * at the next join. What changes them goes through {@link #offer}, one at a time on this class's lock, whichever
 * thread it comes on: an event as its row is stored, a topic of a packet on ForumTopics' thread; a mute goes through
 * {@link #mute}, on the same lock (rule 66).
 */
final class ForumTopicBook
{
    private static final String TAG = "trifa.ForumTopicBook";

    static final String TABLE = "ForumTopic";

    /** Step 10264 of the database: the table, empty (one statement for run_multi_sql). */
    static final String SCHEMA_SQL = "CREATE TABLE IF NOT EXISTS `" + TABLE + "` (`group_identifier` TEXT NOT NULL,"
                                     + " `topic_id` TEXT NOT NULL, `opened_at` INTEGER NOT NULL DEFAULT 0,"
                                     + " `opened_by` TEXT, `named_at` INTEGER NOT NULL DEFAULT 0, `icon` TEXT,"
                                     + " `title` TEXT, `state_at` INTEGER NOT NULL DEFAULT 0,"
                                     + " `closed` INTEGER NOT NULL DEFAULT 0, `muted_until` INTEGER NOT NULL DEFAULT 0,"
                                     + " PRIMARY KEY (`group_identifier`, `topic_id`))";

    private static final String HELD_SQL = "SELECT `topic_id`, `opened_at`, `opened_by`, `named_at`, `icon`, `title`,"
                                           + " `state_at`, `closed` FROM `" + TABLE + "` WHERE `group_identifier` = ?"
                                           + " AND (`opened_at` <> 0 OR `named_at` <> 0 OR `state_at` <> 0)";
    private static final String UPDATE_SQL = "UPDATE `" + TABLE + "` SET `opened_at` = ?, `opened_by` = ?,"
                                             + " `named_at` = ?, `icon` = ?, `title` = ?, `state_at` = ?,"
                                             + " `closed` = ? WHERE `group_identifier` = ? AND `topic_id` = ?";
    private static final String INSERT_SQL = "INSERT INTO `" + TABLE + "` (`opened_at`, `opened_by`, `named_at`,"
                                             + " `icon`, `title`, `state_at`, `closed`, `group_identifier`,"
                                             + " `topic_id`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
    /** A topic that went (rule 19) is as one that never came: its row goes, or keeps only a mute of it. */
    private static final String GONE_SQL = "DELETE FROM `" + TABLE + "` WHERE `group_identifier` = ? AND `topic_id` = ?"
                                           + " AND `muted_until` = 0";
    private static final String UNKNOWN_SQL = "UPDATE `" + TABLE + "` SET `opened_at` = 0, `opened_by` = NULL,"
                                              + " `named_at` = 0, `icon` = NULL, `title` = NULL, `state_at` = 0,"
                                              + " `closed` = 0 WHERE `group_identifier` = ? AND `topic_id` = ?";
    private static final String FORGET_SQL = "DELETE FROM `" + TABLE + "` WHERE `group_identifier` = ?";
    private static final String ALL_GONE_SQL = "DELETE FROM `" + TABLE + "`";
    /** Rule 66: a topic's own mute, on its row. */
    private static final String MUTE_SQL = "UPDATE `" + TABLE + "` SET `muted_until` = ? WHERE `group_identifier` = ?"
                                           + " AND `topic_id` = ?";
    /** Rule 66: the mute of a topic with no row, in a row of the mute alone. */
    private static final String MUTE_ROW_SQL = "INSERT INTO `" + TABLE + "` (`muted_until`, `group_identifier`,"
                                               + " `topic_id`) VALUES (?, ?, ?)";
    /** A row with no part known and no mute holds nothing. */
    private static final String NOTHING_SQL = "DELETE FROM `" + TABLE + "` WHERE `group_identifier` = ?"
                                              + " AND `topic_id` = ? AND `opened_at` = 0 AND `named_at` = 0"
                                              + " AND `state_at` = 0 AND `muted_until` = 0";
    private static final String MUTES_SQL = "SELECT `topic_id`, `muted_until` FROM `" + TABLE + "`"
                                            + " WHERE `group_identifier` = ? AND `muted_until` <> 0";
    private static final String ALL_MUTES_SQL = "SELECT `group_identifier`, `topic_id`, `muted_until` FROM `" + TABLE
                                                + "` WHERE `muted_until` <> 0";

    private ForumTopicBook()
    {
    }

    /** The topics held for a group, by id; none for a group id that is none. */
    static synchronized Map<String, ForumTopicListRules.Topic> held(@Nullable final String groupId)
    {
        final Map<String, ForumTopicListRules.Topic> out = new HashMap<>();
        final String g = GroupPhotoBook.id(groupId);
        if (g == null)
        {
            return out;
        }
        for (final Object[] row : OrmaDatabase.run_query_rows_with_args(HELD_SQL, 8, g))
        {
            final String id = (row[0] instanceof String) ? (String) row[0] : null;
            final ForumTopicListRules.Topic topic = topicOf(row);
            if (ForumTopicRules.isTopicId(id) && (topic != null))
            {
                out.put(id, topic);
            }
        }
        return out;
    }

    /**
     * Rules 18 and 19: {@code came} merged into what this device holds for the topic {@code id} of the group, within
     * the limit; what went for it goes from the table first, so that it never holds more than 100. A store that fails
     * leaves the topic as it was, and the outcome says unchanged.
     */
    static synchronized ForumTopicListRules.Offer offer(final String groupId, final String id,
                                                        final ForumTopicListRules.Topic came)
    {
        final String g = GroupPhotoBook.id(groupId);
        if ((g == null) || !ForumTopicRules.isTopicId(id))
        {
            return new ForumTopicListRules.Offer(ForumTopicListRules.UNCHANGED, null);
        }
        final Map<String, ForumTopicListRules.Topic> held = held(g);
        final ForumTopicListRules.Offer out = ForumTopicListRules.offer(held, id, came);
        if (!ForumTopicListRules.TAKEN.equals(out.outcome))
        {
            return out;
        }
        if ((out.gone != null) && !gone(g, out.gone))
        {
            return new ForumTopicListRules.Offer(ForumTopicListRules.UNCHANGED, null);
        }
        if (!put(g, id, held.get(id)))
        {
            return new ForumTopicListRules.Offer(ForumTopicListRules.UNCHANGED, out.gone);
        }
        // Task 48: the group holds a topic now, so it pays for the topics as its rows are stored and its peers join.
        ForumTopicPlaces.groupHasTopics(g);
        // KHANDAQ (GRP-16, 12.15): the screens read what it holds again.
        ForumTopicScreens.heldChanged(g);
        return out;
    }

    /** Rule 21: leaving the group forgets what is held for it, the mutes of its topics too. */
    static synchronized void forget(@Nullable final String groupId)
    {
        final String g = GroupPhotoBook.id(groupId);
        if ((g != null) && (OrmaDatabase.run_update_with_args(FORGET_SQL, g) < 0))
        {
            Log.i(TAG, "forget:EE");
        }
        if (g != null)
        {
            ForumTopicScreens.heldChanged(g);
        }
    }

    /** A profile imported over this one: every group's topics go with every row. */
    static synchronized void everythingGone()
    {
        if (OrmaDatabase.run_update_with_args(ALL_GONE_SQL) < 0)
        {
            Log.i(TAG, "everythingGone:EE");
        }
        ForumTopicScreens.heldChanged(null);
    }

    /**
     * Rule 66: this device's own mute of the topic {@code topicId} of the group, until {@code mutedUntil} as a chat's
     * (ChatMute), 0 for none. A topic not held keeps it in a row of the mute alone, and an unmute takes such a row
     * away; a topic held keeps its row. Whether it was kept; the screens read it again.
     */
    static synchronized boolean mute(@Nullable final String groupId, @Nullable final String topicId,
                                     final long mutedUntil)
    {
        final String g = GroupPhotoBook.id(groupId);
        if ((g == null) || !ForumTopicRules.isTopicId(topicId))
        {
            return false;
        }
        final long until = Math.max(0L, mutedUntil);
        final int updated = OrmaDatabase.run_update_with_args(MUTE_SQL, until, g, topicId);
        if ((updated < 0) || ((updated == 0) && (until != 0L)
                              && (OrmaDatabase.run_update_with_args(MUTE_ROW_SQL, until, g, topicId) != 1)))
        {
            Log.i(TAG, "mute:EE:" + topicId);
            return false;
        }
        if ((until == 0L) && (OrmaDatabase.run_update_with_args(NOTHING_SQL, g, topicId) < 0))
        {
            Log.i(TAG, "mute:EE:row:" + topicId);
        }
        ForumTopicScreens.heldChanged(g);
        return true;
    }

    /** Rule 66: this device's own mutes of the topics of a group, each one's end by the topic; none for no group. */
    static synchronized Map<String, Long> mutes(@Nullable final String groupId)
    {
        final Map<String, Long> out = new HashMap<>();
        final String g = GroupPhotoBook.id(groupId);
        if (g == null)
        {
            return out;
        }
        for (final Object[] row : OrmaDatabase.run_query_rows_with_args(MUTES_SQL, 2, g))
        {
            final String id = (row[0] instanceof String) ? (String) row[0] : null;
            final long until = number(row[1]);
            if (ForumTopicRules.isTopicId(id) && (until > 0L))
            {
                out.put(id, until);
            }
        }
        return out;
    }

    /**
     * Rules 67 and 68: the mutes of the topics of every group, each one's end by the key of its place
     * (ForumTopicPlace.chatId), for the copy the push preview handler reads (PushPreviewPeers).
     */
    static synchronized Map<String, Long> allMutes()
    {
        final Map<String, Long> out = new HashMap<>();
        for (final Object[] row : OrmaDatabase.run_query_rows_with_args(ALL_MUTES_SQL, 3))
        {
            final String g = GroupPhotoBook.id((row[0] instanceof String) ? (String) row[0] : null);
            final String id = (row[1] instanceof String) ? (String) row[1] : null;
            final long until = number(row[2]);
            if ((g != null) && ForumTopicRules.isTopicId(id) && (until > 0L))
            {
                out.put(ForumTopicPlace.ofTopic(id).chatId(g), until);
            }
        }
        return out;
    }

    private static boolean put(final String g, final String id, final ForumTopicListRules.Topic t)
    {
        final Object[] values = {t.openedAt, t.opened() ? keyHex(t.opener) : null, t.namedAt,
                                 t.named() ? t.iconText() : null, t.named() ? t.titleText() : null, t.stateAt,
                                 t.closed ? 1L : 0L, g, id};
        final int updated = OrmaDatabase.run_update_with_args(UPDATE_SQL, values);
        if (updated > 0)
        {
            return true;
        }
        if ((updated == 0) && (OrmaDatabase.run_update_with_args(INSERT_SQL, values) == 1))
        {
            return true;
        }
        Log.i(TAG, "put:EE:" + id);
        return false;
    }

    private static boolean gone(final String g, final String id)
    {
        if ((OrmaDatabase.run_update_with_args(GONE_SQL, g, id) < 0)
            || (OrmaDatabase.run_update_with_args(UNKNOWN_SQL, g, id) < 0))
        {
            Log.i(TAG, "gone:EE:" + id);
            return false;
        }
        return true;
    }

    /** A row of {@link #HELD_SQL} as a topic held; null for one that the rules of a record would not take. */
    @Nullable
    private static ForumTopicListRules.Topic topicOf(final Object[] row)
    {
        final long openedAt = number(row[1]);
        final byte[] opener = openedAt == 0L ? null : keyBytes(row[2]);
        final long namedAt = number(row[3]);
        final String icon = (row[4] instanceof String) ? (String) row[4] : "";
        final String title = (row[5] instanceof String) ? (String) row[5] : null;
        final long stateAt = number(row[6]);
        if (((openedAt != 0L) && (opener == null)) || ((namedAt != 0L) && (title == null)))
        {
            return null;
        }
        return new ForumTopicListRules.Topic(openedAt, opener, namedAt, icon.getBytes(StandardCharsets.UTF_8),
                                             title == null ? null : title.getBytes(StandardCharsets.UTF_8), stateAt,
                                             number(row[7]) == 1L);
    }

    private static long number(@Nullable final Object value)
    {
        return (value instanceof Number) ? ((Number) value).longValue() : 0L;
    }

    /** A key as GroupMessage keeps a member's: 64 hex digits, capitals. */
    static String keyHex(final byte[] key)
    {
        return ForumTopicListRules.hex(key).toUpperCase(Locale.ROOT);
    }

    @Nullable
    static byte[] keyBytes(@Nullable final Object hex)
    {
        final byte[] key = (hex instanceof String) ? ForwardLine.bytes((String) hex) : null;
        return (key != null) && (key.length == ForumTopicListRules.KEY_BYTES) ? key : null;
    }
}
