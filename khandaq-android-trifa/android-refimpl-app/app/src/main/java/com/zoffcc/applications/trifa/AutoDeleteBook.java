package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): what auto-delete keeps on this device, with the profile.
 *
 * <ul>
 *   <li>The timer of each chat with a person (section 5.1): the change taken last, whether the contact confirmed our
 *   change, and the last {@link AutoDelete#KEPT_CHANGES} changes for the messages that come without an end. One
 *   g_opts row a chat (no change of the tables of messages), written by {@link #encode} and read by {@link #decode}.</li>
 *   <li>Our own timer in each group (section 5.2): its period alone, one g_opts row a group
 *   ({@link #OWN_KEY_PREFIX}).</li>
 *   <li>The end of each message that has one (section 6): table {@link #TABLE}, added empty by step 10252 of the
 *   database, as ChatBadgeBook adds its own. A message's row id names it in its chat (Message for a person,
 *   GroupMessage for a group); with it the sent time and the period of the end, which a member relays before the row
 *   when it serves the history of a group (section 8). An end whose message is gone by another way goes at the next
 *   start ({@link #PRUNE_SQL}, {@link #PRUNE_GROUP_SQL}).</li>
 * </ul>
 * A chat is named as the chat list names it: "f:" and a person's key in upper case, "g:" and a group's id in lower
 * case.
 */
final class AutoDeleteBook
{
    static final String TABLE = "AutoDeleteEnd";
    /** Step 10252 of the database: the table, empty. */
    static final String SCHEMA_SQL = "CREATE TABLE IF NOT EXISTS `" + TABLE + "` (`id` INTEGER PRIMARY KEY AUTOINCREMENT,"
                                     + " `chat_key` TEXT NOT NULL, `message_id` INTEGER NOT NULL,"
                                     + " `expires_ms` INTEGER NOT NULL, `first_hand` INTEGER NOT NULL DEFAULT 1,"
                                     + " `sent_s` INTEGER NOT NULL DEFAULT 0, `period_s` INTEGER NOT NULL DEFAULT 0,"
                                     + " UNIQUE (`chat_key`, `message_id`));"
                                     + "CREATE INDEX IF NOT EXISTS `index_expires_ms_on_" + TABLE + "` ON `" + TABLE
                                     + "` (`expires_ms`)";
    static final String PUT_SQL = "INSERT OR REPLACE INTO `" + TABLE
                                  + "` (`chat_key`, `message_id`, `expires_ms`, `first_hand`, `sent_s`, `period_s`)"
                                  + " VALUES (?, ?, ?, ?, ?, ?)";
    static final String DROP_SQL = "DELETE FROM `" + TABLE + "` WHERE `chat_key` = ? AND `message_id` = ?";
    static final String DROP_CHAT_SQL = "DELETE FROM `" + TABLE + "` WHERE `chat_key` = ?";
    static final String END_SQL = "SELECT `expires_ms`, `first_hand` FROM `" + TABLE
                                  + "` WHERE `chat_key` = ? AND `message_id` = ?";
    static final String FACTS_SQL = "SELECT `sent_s`, `period_s` FROM `" + TABLE
                                    + "` WHERE `chat_key` = ? AND `message_id` = ?";
    static final String DUE_SQL = "SELECT `chat_key`, `message_id`, `expires_ms` FROM `" + TABLE
                                  + "` WHERE `expires_ms` <= ? ORDER BY `expires_ms` LIMIT ?";
    static final String NEAREST_SQL = "SELECT MIN(`expires_ms`) FROM `" + TABLE + "`";
    /** The ends whose message is gone by a way that did not tell the book. */
    static final String PRUNE_SQL = "DELETE FROM `" + TABLE + "` WHERE `chat_key` LIKE 'f:%' AND NOT EXISTS"
                                    + " (SELECT 1 FROM `Message` WHERE `Message`.`id` = `" + TABLE + "`.`message_id`)";
    static final String PRUNE_GROUP_SQL = "DELETE FROM `" + TABLE + "` WHERE `chat_key` LIKE 'g:%' AND NOT EXISTS"
                                          + " (SELECT 1 FROM `GroupMessage` WHERE `GroupMessage`.`id` = `" + TABLE
                                          + "`.`message_id`)";

    /** The g_opts key of the timer of a chat with a person. */
    static final String TIMER_KEY_PREFIX = "kqad_f_";
    /** Every key of TIMER_KEY_PREFIX, as LIKE takes it ('_' escaped). */
    private static final String TIMER_KEY_LIKE = "kqad\\_f\\_%";
    /** The g_opts key of our own timer in a group (section 5.2): its period in seconds. */
    static final String OWN_KEY_PREFIX = "kqad_g_";
    static final String PERSON = "f:";
    static final String GROUP = "g:";
    private static final String FORMAT = "v1";

    private AutoDeleteBook()
    {
    }

    static String personChat(final String pubkey)
    {
        return PERSON + pubkey.toUpperCase(Locale.ROOT);
    }

    static String groupChat(final String groupId)
    {
        return GROUP + groupId.toLowerCase(Locale.ROOT);
    }

    /** The g_opts key of the timer of a chat: a person's, or our own in a group. */
    static String timerKey(final String chat)
    {
        return (chat.startsWith(GROUP) ? OWN_KEY_PREFIX : TIMER_KEY_PREFIX) + chat.substring(2);
    }

    /** Our own period in a group as kept: whole seconds; 0 (off) for nothing or for what is no valid period. */
    static long decodeOwn(@Nullable final String line)
    {
        try
        {
            final long p = line == null || line.isEmpty() ? 0L : Long.parseLong(line.trim());
            return AutoDelete.validPeriod(p) ? p : 0L;
        }
        catch (Exception e)
        {
            return 0L;
        }
    }

    // =============================================================================================
    // The timer of a chat with a person
    // =============================================================================================

    /** What a device holds for a chat with a person. */
    static final class Held
    {
        static final Held NONE = new Held(AutoDelete.Timer.NONE, null, new ArrayList<>());
        /**
         * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the timer of a chat that did not read. It applies no timer, and
         * nothing is kept over it: told apart from NONE by what it is, never by what it holds.
         */
        static final Held UNREAD = new Held(AutoDelete.Timer.NONE, null, new ArrayList<>());

        final AutoDelete.Timer timer;
        /** Whether the contact holds our change; null when nothing was said yet. */
        @Nullable
        final Boolean confirmed;
        final List<AutoDelete.Change> changes;
        /**
         * When toxcore took our change that the person has not sent back, Unix ms; 0 for none (section 11, rule 3).
         * Kept, so that an app that never answered stays `unsupported` after a start.
         */
        final long sentAtMs;

        Held(final AutoDelete.Timer timer, @Nullable final Boolean confirmed, final List<AutoDelete.Change> changes)
        {
            this(timer, confirmed, changes, 0L);
        }

        Held(final AutoDelete.Timer timer, @Nullable final Boolean confirmed, final List<AutoDelete.Change> changes,
             final long sentAtMs)
        {
            this.timer = timer;
            this.confirmed = confirmed;
            this.changes = changes;
            this.sentAtMs = sentAtMs;
        }

        /** The same, with a change taken (or made): it is held now and kept among the changes. */
        Held taking(final AutoDelete.Timer taken, @Nullable final Boolean confirmedNow)
        {
            return new Held(taken, confirmedNow,
                            AutoDelete.keep(changes, new AutoDelete.Change(taken.version, taken.period, taken.atMs,
                                                                           taken.changer, taken.byDefault)),
                            Boolean.TRUE.equals(confirmedNow) ? 0L : sentAtMs);
        }

        /** The same, confirmed or not now; a confirmed change has no time of its send left. */
        Held confirming(@Nullable final Boolean confirmedNow)
        {
            return new Held(timer, confirmedNow, changes, Boolean.TRUE.equals(confirmedNow) ? 0L : sentAtMs);
        }

        /** The same, toxcore having taken our change for the person at atMs; 0: not yet. */
        Held sent(final long atMs)
        {
            return new Held(timer, confirmed, changes, atMs);
        }
    }

    /**
     * "v1;period,version,changer,at,default,confirmed,sent;version:period:at:changer:default,..." (confirmed: 1, 0 or
     * -1 for null; sent: Held.sentAtMs). A kept change of three fields (written before its changer was kept) reads with
     * nobody as changer; a line without sent (written before it was kept) reads with 0, and a version before it reads
     * the line without it.
     */
    static String encode(final Held held)
    {
        final StringBuilder s = new StringBuilder(FORMAT).append(';');
        final AutoDelete.Timer t = held.timer;
        s.append(t.period).append(',').append(t.version).append(',').append(t.changer).append(',').append(t.atMs)
         .append(',').append(t.byDefault ? 1 : 0).append(',')
         .append(held.confirmed == null ? -1 : (held.confirmed ? 1 : 0)).append(',').append(held.sentAtMs)
         .append(';');
        boolean first = true;
        for (final AutoDelete.Change c : held.changes)
        {
            if (!first)
            {
                s.append(',');
            }
            first = false;
            s.append(c.version).append(':').append(c.period).append(':').append(c.atMs).append(':').append(c.changer)
             .append(':').append(c.byDefault ? 1 : 0);
        }
        return s.toString();
    }

    /** What {@link #encode} wrote; {@link Held#NONE} for nothing or for a line this version cannot read. */
    static Held decode(@Nullable final String line)
    {
        if (line == null)
        {
            return Held.NONE;
        }
        try
        {
            final String[] parts = line.split(";", -1);
            if (parts.length != 3 || !FORMAT.equals(parts[0]))
            {
                return Held.NONE;
            }
            final String[] t = parts[1].split(",");
            final long period = Long.parseLong(t[0]);
            final long version = Long.parseLong(t[1]);
            final int changer = Integer.parseInt(t[2]);
            if ((period != 0 && !AutoDelete.validPeriod(period)) || version < 0 || changer < AutoDelete.Timer.NOBODY
                || changer > AutoDelete.Timer.THEM)
            {
                return Held.NONE;
            }
            final AutoDelete.Timer timer = new AutoDelete.Timer(period, version, changer, Long.parseLong(t[3]),
                                                                "1".equals(t[4]));
            final int c = Integer.parseInt(t[5]);
            final List<AutoDelete.Change> changes = new ArrayList<>();
            if (!parts[2].isEmpty())
            {
                for (final String one : parts[2].split(","))
                {
                    final String[] f = one.split(":");
                    if ((f.length != 3 && f.length != 5)
                        || (f.length == 5 && (Integer.parseInt(f[3]) < AutoDelete.Timer.NOBODY
                                              || Integer.parseInt(f[3]) > AutoDelete.Timer.THEM)))
                    {
                        return Held.NONE;
                    }
                    changes.add(f.length == 3
                                ? new AutoDelete.Change(Long.parseLong(f[0]), Long.parseLong(f[1]), Long.parseLong(f[2]))
                                : new AutoDelete.Change(Long.parseLong(f[0]), Long.parseLong(f[1]), Long.parseLong(f[2]),
                                                        Integer.parseInt(f[3]), "1".equals(f[4])));
                }
            }
            // A line written before the time of the send was kept has none (section 11, rule 3).
            final long sentAtMs = t.length > 6 ? Math.max(0L, Long.parseLong(t[6])) : 0L;
            return new Held(timer, c < 0 ? null : c == 1, changes, sentAtMs);
        }
        catch (Exception e)
        {
            return Held.NONE;
        }
    }

    // =============================================================================================
    // The backup (docs/AUTO-DELETE.md section 8.3)
    // =============================================================================================

    /**
     * The "autoDelete" of the chat line of a person: the kept changes, oldest first, each {"period", "version", "at",
     * "by", "default"} ("by" is "me" or the person's key); the last is the timer of the chat. Null when the chat had no
     * change. A kept change whose changer this device did not keep is left out.
     */
    @Nullable
    static List<Object> toBackup(final Held held, final String personKey)
    {
        if (held == null || held.timer.version == 0)
        {
            return null;
        }
        final List<Object> out = new ArrayList<>();
        for (final AutoDelete.Change c : held.changes)
        {
            if (c.changer != AutoDelete.Timer.ME && c.changer != AutoDelete.Timer.THEM)
            {
                continue;
            }
            final java.util.Map<String, Object> one = new java.util.LinkedHashMap<>();
            one.put("period", c.period);
            one.put("version", c.version);
            one.put("at", c.atMs);
            one.put("by", c.changer == AutoDelete.Timer.ME ? "me" : personKey.toUpperCase(Locale.ROOT));
            one.put("default", c.byDefault);
            out.add(one);
        }
        return out.isEmpty() ? null : out;
    }

    /**
     * What a restore keeps of a person's "autoDelete": its changes, and the last as the timer of the chat (confirmed:
     * nothing said); null when it does not read (a restore then leaves the chat without a timer, as an older backup).
     * "by" is "me" or the person's key as the backup writes every key, in upper case (the reference).
     */
    @Nullable
    static Held fromBackup(@Nullable final Object value, @Nullable final String personKey)
    {
        if (!(value instanceof List) || personKey == null || ((List<?>) value).isEmpty()
            || ((List<?>) value).size() > AutoDelete.KEPT_CHANGES)
        {
            return null;
        }
        final List<AutoDelete.Change> changes = new ArrayList<>();
        for (final Object one : (List<?>) value)
        {
            if (!(one instanceof java.util.Map))
            {
                return null;
            }
            final java.util.Map<?, ?> m = (java.util.Map<?, ?>) one;
            final Object by = m.get("by");
            if (!BackupContent.integer(m.get("period"), 0, AutoDelete.MAX_PERIOD)
                || !BackupContent.integer(m.get("version"), 1, 0xFFFFFFFFL)
                || !BackupContent.integer(m.get("at"), 1, BackupContent.SAFE_INTEGER)
                || !(m.get("default") instanceof Boolean)
                || !("me".equals(by) || personKey.equals(by)))
            {
                return null;
            }
            final long period = BackupContent.whole(m.get("period"));
            if (period != 0 && !AutoDelete.validPeriod(period))
            {
                return null;
            }
            changes.add(new AutoDelete.Change(BackupContent.whole(m.get("version")), period,
                                              BackupContent.whole(m.get("at")),
                                              "me".equals(by) ? AutoDelete.Timer.ME : AutoDelete.Timer.THEM,
                                              Boolean.TRUE.equals(m.get("default"))));
        }
        final AutoDelete.Change last = changes.get(changes.size() - 1);
        return new Held(new AutoDelete.Timer(last.period, last.version, last.changer, last.atMs, last.byDefault), null,
                        changes);
    }

    /** Our own period of a group as a backup carries it ("autoDeleteOwn"): 0 for none or one that does not read. */
    static long ownFromBackup(@Nullable final Object value)
    {
        if (!BackupContent.integer(value, 0, AutoDelete.MAX_PERIOD))
        {
            return 0L;
        }
        final long p = BackupContent.whole(value);
        return AutoDelete.validPeriod(p) ? p : 0L;
    }

    /** Where a restore writes what auto-delete keeps: the database being restored, or a test's own. */
    interface Restore
    {
        void timer(String chat, String line);

        void end(String chat, long messageId, long expiresMs);

        void defaultPeriod(long seconds);
    }

    static final Restore RESTORE_DATABASE = new Restore()
    {
        @Override
        public void timer(final String chat, final String line)
        {
            HelperGeneric.set_g_opts(timerKey(chat), line);
        }

        @Override
        public void end(final String chat, final long messageId, final long expiresMs)
        {
            OrmaDatabase.run_update_with_args(PUT_SQL, chat, messageId, expiresMs, 1L, 0L, 0L);
        }

        @Override
        public void defaultPeriod(final long seconds)
        {
            HelperGeneric.set_g_opts(AutoDeleteFriend.DEFAULT_KEY, Long.toString(seconds));
        }
    };

    // =============================================================================================
    // The ends of messages
    // =============================================================================================

    /** An end as the book keeps it. */
    static final class Due
    {
        final String chat;
        final long messageId;
        final long expiresMs;

        Due(final String chat, final long messageId, final long expiresMs)
        {
            this.chat = chat;
            this.messageId = messageId;
            this.expiresMs = expiresMs;
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the timer of a chat that did not read (its database failed the read). It
     * is never a chat without a timer.
     */
    static final class NotRead extends RuntimeException
    {
        NotRead(final String why)
        {
            super(why);
        }
    }

    /** Where the book is kept: the database, or a test's own. */
    interface Store
    {
        /** KHANDAQ (SYS-08): the line of a chat's timer, null for none; one that does not read throws NotRead. */
        @Nullable
        String timer(String chat);

        /**
         * KHANDAQ (SYS-08): as timer, read now past the pause that a read that failed leaves: for what the person
         * asks, and for a backup. A store without a pause reads as timer does.
         */
        @Nullable
        default String timerNow(final String chat)
        {
            return timer(chat);
        }

        void putTimer(String chat, String line);

        void putEnd(String chat, long messageId, long expiresMs, boolean firstHand);

        /** An end with the sent time (Unix seconds) and the period its packet carries, for the ends sent on. */
        default void putEnd(final String chat, final long messageId, final long expiresMs, final boolean firstHand,
                            final long sentSeconds, final long period)
        {
            putEnd(chat, messageId, expiresMs, firstHand);
        }

        /** The sent time and the period of an end held: {sentSeconds, period}, or null when it has none kept. */
        @Nullable
        default long[] facts(final String chat, final long messageId)
        {
            return null;
        }

        void dropEnd(String chat, long messageId);

        /** The end held for a message: {expiresMs, firstHand 1 or 0}, or null. */
        @Nullable
        long[] end(String chat, long messageId);

        /** The ends at or before now, the earliest first, at most most. */
        List<Due> due(long nowMs, int most);

        /** The earliest end held; 0 for none. */
        long nearest();

        /** The ends whose message is gone go (at a start). */
        void prune();

        /** Whether the message has an end and it came (it may be here still, until the sweep). */
        boolean ended(String chat, long messageId, long nowMs);

        /** How many unread messages of a chat ended and are here still; key: the person's key or the group's id. */
        int endedUnread(String chat, String key, long nowMs);

        /**
         * KHANDAQ (GRP-16, 12.15): as {@link #endedUnread} of a group, by the place each message stands in (its
         * forum_topic as kept, null for General). A store that cannot tell the places apart tells none.
         */
        default java.util.Map<String, Integer> endedUnreadByPlace(final String chat, final String key,
                                                                  final long nowMs)
        {
            return java.util.Collections.emptyMap();
        }
    }

    static final String ALL_SQL = "SELECT `chat_key`, `message_id`, `expires_ms` FROM `" + TABLE + "`";
    static final String ENDED_UNREAD_SQL = "SELECT COUNT(*) FROM `Message` WHERE `tox_friendpubkey` = ? AND"
                                           + " `is_new` IN (1, 'true') AND `id` IN (SELECT `message_id` FROM `"
                                           + TABLE + "` WHERE `chat_key` = ? AND `expires_ms` <= ?)";
    static final String ENDED_UNREAD_GROUP_SQL = "SELECT COUNT(*) FROM `GroupMessage` WHERE `group_identifier` = ? AND"
                                                 + " `is_new` IN (1, 'true') AND `id` IN (SELECT `message_id` FROM `"
                                                 + TABLE + "` WHERE `chat_key` = ? AND `expires_ms` <= ?)";
    /** KHANDAQ (GRP-16, 12.15): the same rows, counted by the place they stand in. */
    static final String ENDED_UNREAD_GROUP_BY_PLACE_SQL = "SELECT `forum_topic`, COUNT(*) FROM `GroupMessage` WHERE"
                                                          + " `group_identifier` = ? AND `is_new` IN (1, 'true') AND"
                                                          + " `id` IN (SELECT `message_id` FROM `" + TABLE
                                                          + "` WHERE `chat_key` = ? AND `expires_ms` <= ?)"
                                                          + " GROUP BY `forum_topic`";

    static final class DatabaseStore implements Store
    {
        /** chat "#" message id -> end: every end, read once at the first look, kept as the book changes. */
        private java.util.Map<String, Long> ends = null;
        /** chat -> its timer line as kept ("" for none), read once a chat, kept as the book changes: the header of a
         *  chat asks at each redraw. */
        private final java.util.Map<String, String> timers = new java.util.concurrent.ConcurrentHashMap<>();
        /**
         * KHANDAQ (SYS-08): the database where a read of a timer failed last, null for none, and when
         * (System.nanoTime): a read of it not asked for by the person waits out HelperGeneric.g_opts_unread_pause_ms
         * after it, so a read that keeps failing is not made again for each redraw.
         */
        private volatile Object readFailedIn = null;
        private volatile long readFailedAtNs = 0L;

        /**
         * KHANDAQ (ANR, 17.12.2026): the timer of every chat with a person, read at once off the main thread
         * (AutoDeleteFriend.start). The first look of a chat (its header) and the first file sent to a person read
         * it on the main thread, a chat at a time (the emulator walk 9 caught 337 ms there, in the timer of a file
         * sent). A timer kept since is not taken back.
         */
        void warmPersonTimers()
        {
            if (TrifaToxService.orma == null)
            {
                return;
            }
            final List<TRIFADatabaseGlobalsNew> rows;
            try
            {
                rows = HelperGeneric.read_g_opts_like(TIMER_KEY_LIKE);
            }
            catch (HelperGeneric.GOptsUnread e)
            {
                // KHANDAQ (SYS-08): nothing is kept of timers that did not read; each chat reads its own as it asks.
                return;
            }
            final java.util.Map<String, String> kept = new java.util.HashMap<>();
            for (final TRIFADatabaseGlobalsNew row : rows)
            {
                if ((row.key != null) && row.key.startsWith(TIMER_KEY_PREFIX))
                {
                    kept.put(row.key, (row.value == null) ? "" : row.value);
                }
            }
            for (final FriendList f : TrifaToxService.orma.selectFromFriendList().toList())
            {
                if (f.tox_public_key_string != null)
                {
                    final String chat = personChat(f.tox_public_key_string);
                    final String line = kept.get(timerKey(chat));
                    timers.putIfAbsent(chat, (line == null) ? "" : line);
                }
            }
        }

        private java.util.Map<String, Long> ends()
        {
            if (ends == null)
            {
                final java.util.Map<String, Long> all = new java.util.HashMap<>();
                for (final Object[] row : OrmaDatabase.run_query_rows_with_args(ALL_SQL, 3))
                {
                    if (row[0] != null && row[1] instanceof Number && row[2] instanceof Number)
                    {
                        all.put(row[0] + "#" + ((Number) row[1]).longValue(), ((Number) row[2]).longValue());
                    }
                }
                ends = all;
            }
            return ends;
        }

        @Override
        public boolean ended(final String chat, final long messageId, final long nowMs)
        {
            final Long end = ends().get(chat + "#" + messageId);
            return end != null && end <= nowMs;
        }

        @Override
        public int endedUnread(final String chat, final String key, final long nowMs)
        {
            for (final Object[] row : OrmaDatabase.run_query_rows_with_args(
                    chat.startsWith(GROUP) ? ENDED_UNREAD_GROUP_SQL : ENDED_UNREAD_SQL, 1, key, chat, nowMs))
            {
                if (row[0] instanceof Number)
                {
                    return ((Number) row[0]).intValue();
                }
            }
            return 0;
        }

        @Override
        public java.util.Map<String, Integer> endedUnreadByPlace(final String chat, final String key,
                                                                 final long nowMs)
        {
            final java.util.Map<String, Integer> ended = new java.util.HashMap<>();
            if (!chat.startsWith(GROUP))
            {
                return ended;
            }
            for (final Object[] row : OrmaDatabase.run_query_rows_with_args(ENDED_UNREAD_GROUP_BY_PLACE_SQL, 2, key,
                                                                            chat, nowMs))
            {
                if ((row[1] instanceof Number) && (((Number) row[1]).intValue() > 0))
                {
                    ended.merge((row[0] instanceof String) ? (String) row[0] : null, ((Number) row[1]).intValue(),
                                Integer::sum);
                }
            }
            return ended;
        }

        @Override
        public String timer(final String chat)
        {
            return timerOf(chat, false);
        }

        @Override
        public String timerNow(final String chat)
        {
            return timerOf(chat, true);
        }

        /**
         * KHANDAQ (SYS-08): a timer that does not read throws NotRead and is not kept, so the next ask reads again; one
         * not asked for by the person ({@code now} false) once the pause after the read that failed is over.
         */
        @Nullable
        private String timerOf(final String chat, final boolean now)
        {
            String line = timers.get(chat);
            if (line == null)
            {
                final Object source = TrifaToxService.orma;
                if (source == null)
                {
                    // Not before a profile is open: nothing could be read then.
                    return null;
                }
                if (!now && readFailedIn == source && System.nanoTime() - readFailedAtNs
                                                      < TimeUnit.MILLISECONDS.toNanos(
                        HelperGeneric.g_opts_unread_pause_ms))
                {
                    throw new NotRead("a timer did not read a moment ago");
                }
                try
                {
                    line = HelperGeneric.read_g_opts(timerKey(chat));
                }
                catch (HelperGeneric.GOptsUnread e)
                {
                    readFailedAtNs = System.nanoTime();
                    readFailedIn = source;
                    throw new NotRead(String.valueOf(e.getMessage()));
                }
                readFailedIn = null;
                line = line == null ? "" : line;
                timers.put(chat, line);
            }
            return line.isEmpty() ? null : line;
        }

        @Override
        public void putTimer(final String chat, final String line)
        {
            HelperGeneric.set_g_opts(timerKey(chat), line);
            timers.put(chat, line == null ? "" : line);
        }

        @Override
        public void putEnd(final String chat, final long messageId, final long expiresMs, final boolean firstHand)
        {
            putEnd(chat, messageId, expiresMs, firstHand, 0L, 0L);
        }

        @Override
        public void putEnd(final String chat, final long messageId, final long expiresMs, final boolean firstHand,
                           final long sentSeconds, final long period)
        {
            OrmaDatabase.run_update_with_args(PUT_SQL, chat, messageId, expiresMs, firstHand ? 1L : 0L, sentSeconds,
                                              period);
            ends().put(chat + "#" + messageId, expiresMs);
        }

        @Override
        public long[] facts(final String chat, final long messageId)
        {
            for (final Object[] row : OrmaDatabase.run_query_rows_with_args(FACTS_SQL, 2, chat, messageId))
            {
                if (row[0] instanceof Number && row[1] instanceof Number && ((Number) row[1]).longValue() > 0)
                {
                    return new long[]{((Number) row[0]).longValue(), ((Number) row[1]).longValue()};
                }
            }
            return null;
        }

        @Override
        public void dropEnd(final String chat, final long messageId)
        {
            OrmaDatabase.run_update_with_args(DROP_SQL, chat, messageId);
            ends().remove(chat + "#" + messageId);
        }

        @Override
        public long[] end(final String chat, final long messageId)
        {
            for (final Object[] row : OrmaDatabase.run_query_rows_with_args(END_SQL, 2, chat, messageId))
            {
                if (row[0] instanceof Number && row[1] instanceof Number)
                {
                    return new long[]{((Number) row[0]).longValue(), ((Number) row[1]).longValue()};
                }
            }
            return null;
        }

        @Override
        public List<Due> due(final long nowMs, final int most)
        {
            final List<Due> out = new ArrayList<>();
            for (final Object[] row : OrmaDatabase.run_query_rows_with_args(DUE_SQL, 3, nowMs, (long) most))
            {
                if (row[0] != null && row[1] instanceof Number && row[2] instanceof Number)
                {
                    out.add(new Due(row[0].toString(), ((Number) row[1]).longValue(), ((Number) row[2]).longValue()));
                }
            }
            return out;
        }

        @Override
        public long nearest()
        {
            for (final Object[] row : OrmaDatabase.run_query_rows_with_args(NEAREST_SQL, 1))
            {
                if (row[0] instanceof Number)
                {
                    return ((Number) row[0]).longValue();
                }
            }
            return 0L;
        }

        @Override
        public void prune()
        {
            OrmaDatabase.run_update_with_args(PRUNE_SQL);
            OrmaDatabase.run_update_with_args(PRUNE_GROUP_SQL);
            ends = null;
            // At a start: the profile open now may be another one.
            timers.clear();
        }
    }
}
