package com.zoffcc.applications.trifa;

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
 * at the next join.
 */
final class ForumTopicBook
{
    static final String TABLE = "ForumTopic";

    /** Step 10264 of the database: the table, empty (one statement for run_multi_sql). */
    static final String SCHEMA_SQL = "CREATE TABLE IF NOT EXISTS `" + TABLE + "` (`group_identifier` TEXT NOT NULL,"
                                     + " `topic_id` TEXT NOT NULL, `opened_at` INTEGER NOT NULL DEFAULT 0,"
                                     + " `opened_by` TEXT, `named_at` INTEGER NOT NULL DEFAULT 0, `icon` TEXT,"
                                     + " `title` TEXT, `state_at` INTEGER NOT NULL DEFAULT 0,"
                                     + " `closed` INTEGER NOT NULL DEFAULT 0, `muted_until` INTEGER NOT NULL DEFAULT 0,"
                                     + " PRIMARY KEY (`group_identifier`, `topic_id`))";

    private ForumTopicBook()
    {
    }
}
