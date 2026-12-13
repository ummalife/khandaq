package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.OrmaDatabase;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): what auto-delete keeps on this device, with the profile.
 *
 * <ul>
 *   <li>The timer of each chat with a person (section 5.1): the change taken last, whether the contact confirmed our
 *   change, and the last {@link AutoDelete#KEPT_CHANGES} changes for the messages that come without an end. One
 *   g_opts row a chat (no change of the tables of messages), written by {@link #encode} and read by {@link #decode}.</li>
 *   <li>The end of each message that has one (section 6): table {@link #TABLE}, added empty by step 10252 of the
 *   database, as ChatBadgeBook adds its own. A message's row id names it in its chat; an end whose message is gone
 *   by another way goes at the next start ({@link #PRUNE_SQL}).</li>
 * </ul>
 * A chat is named as the chat list names it: "f:" and a person's key in upper case.
 */
final class AutoDeleteBook
{
    static final String TABLE = "AutoDeleteEnd";
    /** Step 10252 of the database: the table, empty. */
    static final String SCHEMA_SQL = "CREATE TABLE IF NOT EXISTS `" + TABLE + "` (`id` INTEGER PRIMARY KEY AUTOINCREMENT,"
                                     + " `chat_key` TEXT NOT NULL, `message_id` INTEGER NOT NULL,"
                                     + " `expires_ms` INTEGER NOT NULL, `first_hand` INTEGER NOT NULL DEFAULT 1,"
                                     + " UNIQUE (`chat_key`, `message_id`));"
                                     + "CREATE INDEX IF NOT EXISTS `index_expires_ms_on_" + TABLE + "` ON `" + TABLE
                                     + "` (`expires_ms`)";
    static final String PUT_SQL = "INSERT OR REPLACE INTO `" + TABLE
                                  + "` (`chat_key`, `message_id`, `expires_ms`, `first_hand`) VALUES (?, ?, ?, ?)";
    static final String DROP_SQL = "DELETE FROM `" + TABLE + "` WHERE `chat_key` = ? AND `message_id` = ?";
    static final String DROP_CHAT_SQL = "DELETE FROM `" + TABLE + "` WHERE `chat_key` = ?";
    static final String END_SQL = "SELECT `expires_ms`, `first_hand` FROM `" + TABLE
                                  + "` WHERE `chat_key` = ? AND `message_id` = ?";
    static final String DUE_SQL = "SELECT `chat_key`, `message_id`, `expires_ms` FROM `" + TABLE
                                  + "` WHERE `expires_ms` <= ? ORDER BY `expires_ms` LIMIT ?";
    static final String NEAREST_SQL = "SELECT MIN(`expires_ms`) FROM `" + TABLE + "`";
    /** The ends whose message is gone by a way that did not tell the book. */
    static final String PRUNE_SQL = "DELETE FROM `" + TABLE + "` WHERE `chat_key` LIKE 'f:%' AND NOT EXISTS"
                                    + " (SELECT 1 FROM `Message` WHERE `Message`.`id` = `" + TABLE + "`.`message_id`)";

    /** The g_opts key of the timer of a chat with a person. */
    static final String TIMER_KEY_PREFIX = "kqad_f_";
    private static final String FORMAT = "v1";

    private AutoDeleteBook()
    {
    }

    static String personChat(final String pubkey)
    {
        return "f:" + pubkey.toUpperCase(Locale.ROOT);
    }

    // =============================================================================================
    // The timer of a chat with a person
    // =============================================================================================

    /** What a device holds for a chat with a person. */
    static final class Held
    {
        static final Held NONE = new Held(AutoDelete.Timer.NONE, null, new ArrayList<>());

        final AutoDelete.Timer timer;
        /** Whether the contact holds our change; null when nothing was said yet. */
        @Nullable
        final Boolean confirmed;
        final List<AutoDelete.Change> changes;

        Held(final AutoDelete.Timer timer, @Nullable final Boolean confirmed, final List<AutoDelete.Change> changes)
        {
            this.timer = timer;
            this.confirmed = confirmed;
            this.changes = changes;
        }

        /** The same, with a change taken (or made): it is held now and kept among the changes. */
        Held taking(final AutoDelete.Timer taken, @Nullable final Boolean confirmedNow)
        {
            return new Held(taken, confirmedNow,
                            AutoDelete.keep(changes, new AutoDelete.Change(taken.version, taken.period, taken.atMs)));
        }

        Held confirming(@Nullable final Boolean confirmedNow)
        {
            return new Held(timer, confirmedNow, changes);
        }
    }

    /** "v1;period,version,changer,at,default,confirmed;version:period:at,..." (confirmed: 1, 0 or -1 for null). */
    static String encode(final Held held)
    {
        final StringBuilder s = new StringBuilder(FORMAT).append(';');
        final AutoDelete.Timer t = held.timer;
        s.append(t.period).append(',').append(t.version).append(',').append(t.changer).append(',').append(t.atMs)
         .append(',').append(t.byDefault ? 1 : 0).append(',')
         .append(held.confirmed == null ? -1 : (held.confirmed ? 1 : 0)).append(';');
        boolean first = true;
        for (final AutoDelete.Change c : held.changes)
        {
            if (!first)
            {
                s.append(',');
            }
            first = false;
            s.append(c.version).append(':').append(c.period).append(':').append(c.atMs);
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
                    changes.add(new AutoDelete.Change(Long.parseLong(f[0]), Long.parseLong(f[1]), Long.parseLong(f[2])));
                }
            }
            return new Held(timer, c < 0 ? null : c == 1, changes);
        }
        catch (Exception e)
        {
            return Held.NONE;
        }
    }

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

    /** Where the book is kept: the database, or a test's own. */
    interface Store
    {
        @Nullable
        String timer(String chat);

        void putTimer(String chat, String line);

        void putEnd(String chat, long messageId, long expiresMs, boolean firstHand);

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

        /** How many unread messages of a person's chat ended and are here still. */
        int endedUnread(String chat, String pubkey, long nowMs);
    }

    static final String ALL_SQL = "SELECT `chat_key`, `message_id`, `expires_ms` FROM `" + TABLE + "`";
    static final String ENDED_UNREAD_SQL = "SELECT COUNT(*) FROM `Message` WHERE `tox_friendpubkey` = ? AND"
                                           + " `is_new` IN (1, 'true') AND `id` IN (SELECT `message_id` FROM `"
                                           + TABLE + "` WHERE `chat_key` = ? AND `expires_ms` <= ?)";

    static final class DatabaseStore implements Store
    {
        /** chat "#" message id -> end: every end, read once at the first look, kept as the book changes. */
        private java.util.Map<String, Long> ends = null;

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
        public int endedUnread(final String chat, final String pubkey, final long nowMs)
        {
            for (final Object[] row : OrmaDatabase.run_query_rows_with_args(ENDED_UNREAD_SQL, 1, pubkey, chat, nowMs))
            {
                if (row[0] instanceof Number)
                {
                    return ((Number) row[0]).intValue();
                }
            }
            return 0;
        }

        @Override
        public String timer(final String chat)
        {
            final String line = HelperGeneric.get_g_opts(TIMER_KEY_PREFIX + chat.substring(2));
            return line == null || line.isEmpty() ? null : line;
        }

        @Override
        public void putTimer(final String chat, final String line)
        {
            HelperGeneric.set_g_opts(TIMER_KEY_PREFIX + chat.substring(2), line);
        }

        @Override
        public void putEnd(final String chat, final long messageId, final long expiresMs, final boolean firstHand)
        {
            OrmaDatabase.run_update_with_args(PUT_SQL, chat, messageId, expiresMs, firstHand ? 1L : 0L);
            ends().put(chat + "#" + messageId, expiresMs);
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
            ends = null;
        }
    }
}
