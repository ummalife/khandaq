package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): where a whole of a group stands. A whole is one message, where its
 * first part stands, with the whole's words (GroupWholeBook): in the log, the list of chats, what a search finds and
 * the reader of a long text; its other parts stand nowhere. So it is while the book keeps it and none of its rows is
 * ours that waits: while a part of a whole of ours waits as its rest, for the group or refused, the whole shows as its
 * parts, each a message of its own and those that wait with their clock, until its rest went (7.1). A whole the book
 * keeps no more (one no more, its first row gone) is its rows, each a message of its own. The rows a place read are
 * given back changed in place, the first of a whole with the whole's words, as the place's reads are its own; nothing
 * is read where no row is of a whole. Each change of a whole asks the log of its group, the open one and a read of it
 * under way, and the list of chats to show it again (changed).
 */
final class GroupWholeShown
{
    private static final String TAG = "trifa.GroupWholeShown";

    /** The most wholes named in one read, well under the 999 values SQLite binds in one statement. */
    static final int NAMES_MAX = 500;
    /** The most wholes a search finds by their words alone, the newest: a search shows 40 messages at most. */
    static final int FOUND_BY_WORDS_MAX = 100;

    /** Of the wholes named by the rows of their firsts (a ? for each), the words of those made, then PENDING. */
    private static final String MADE_SQL_HEAD = "SELECT `message_id`, `words` FROM `" + GroupWholeBook.TABLE
                                                + "` WHERE `message_id` IN (";
    /** A row of ours that waits is found by index_message_id_tox_on_GroupMessage: the + leaves direction's out. */
    private static final String MADE_SQL_TAIL = ") AND `message_id` NOT IN (SELECT `whole_first` FROM `GroupMessage`"
                                                + " WHERE `message_id_tox` = ? AND +`direction` = 1 AND"
                                                + " `whole_first` > 0)";
    /** The firsts of the wholes whose words a search finds, the newest first. */
    private static final String BY_WORDS_SQL = "SELECT `b`.`message_id` FROM `" + GroupWholeBook.TABLE + "` AS `b`"
                                               + " JOIN `GroupMessage` AS `g` ON `g`.`id` = `b`.`message_id` WHERE"
                                               + " `b`.`words` LIKE ? ESCAPE '\\' ORDER BY `g`.`sent_timestamp` DESC"
                                               + " LIMIT ?";

    /** For each group, by its id in small letters: how often a whole of it changed (generation). */
    private static final ConcurrentHashMap<String, AtomicLong> CHANGES = new ConcurrentHashMap<>();

    private GroupWholeShown()
    {
    }

    /**
     * The rows as the log shows them, in their order: a row of a whole made stands at its first alone, which shows the
     * whole's words; every other row as it is. The same list when no row of it is of a whole made.
     */
    @Nullable
    static List<GroupMessage> shown(@Nullable final List<GroupMessage> rows)
    {
        if (rows == null)
        {
            return null;
        }
        final Set<Long> firsts = firstsOf(rows);
        if (firsts.isEmpty())
        {
            return rows;
        }
        final Map<Long, String> made = made(firsts);
        if (made.isEmpty())
        {
            return rows;
        }
        final List<GroupMessage> out = new ArrayList<>(rows.size());
        for (final GroupMessage m : rows)
        {
            final String words = (m == null) ? null : made.get(m.whole_first);
            if (words == null)
            {
                out.add(m);
            }
            else if (m.id == m.whole_first)
            {
                m.text = words;
                out.add(m);
            }
        }
        return out;
    }

    /** The row as the log shows it: null where it stands nowhere, else the row, the first of a whole with its words. */
    @Nullable
    static GroupMessage one(@Nullable final GroupMessage row)
    {
        if ((row == null) || (row.whole_first <= 0L))
        {
            return row;
        }
        final List<GroupMessage> shown = shown(Collections.singletonList(row));
        return shown.isEmpty() ? null : shown.get(0);
    }

    /**
     * The message the row stands in, as the log shows it (docs/LONG-TEXTS.md 7.6 rule 4): for any part of a whole made,
     * the row of its first part with the whole's words, which a reply, a forward and a copy of it take; every other row
     * as it is, and the row itself where the first of its whole cannot be read.
     */
    @Nullable
    static GroupMessage whole(@Nullable final GroupMessage row)
    {
        final GroupMessage shown = one(row);
        if ((shown != null) || (row == null))
        {
            return shown;
        }
        final GroupMessage first = one(rowOf(row.whole_first));
        return (first == null) ? row : first;
    }

    /** Whether the row is a part of a whole of ours that waits, for the group or refused (7.1). */
    static boolean waits(@Nullable final GroupMessage row)
    {
        return (row != null) && (row.direction == 1) && (row.whole_first > 0L)
               && HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(row.message_id_tox);
    }

    /**
     * What a search by likePattern (HelperGeneric.get_sqlite_search_string) finds of the rows found by their words, as
     * the log shows them: a whole made once, at its first with the whole's words, found by any of its parts or by its
     * words, across the cut between two parts too, which no row holds; every other row as it is. The rows' order, then
     * the wholes found by their words alone, the newest first, FOUND_BY_WORDS_MAX at most.
     */
    @Nullable
    static List<GroupMessage> found(@Nullable final List<GroupMessage> rows, @Nullable final String likePattern)
    {
        if (rows == null)
        {
            return null;
        }
        final List<Long> byWords = byWords(likePattern);
        final Set<Long> firsts = firstsOf(rows);
        firsts.addAll(byWords);
        if (firsts.isEmpty())
        {
            return rows;
        }
        final Map<Long, String> made = made(firsts);
        if (made.isEmpty())
        {
            return rows;
        }
        final Map<Long, GroupMessage> standing = new HashMap<>();
        for (final GroupMessage m : rows)
        {
            if ((m != null) && (m.whole_first > 0L) && (m.id == m.whole_first))
            {
                standing.put(m.id, m);
            }
        }
        final Set<Long> taken = new HashSet<>();
        final List<GroupMessage> out = new ArrayList<>(rows.size() + byWords.size());
        for (final GroupMessage m : rows)
        {
            final String words = (m == null) ? null : made.get(m.whole_first);
            if (words == null)
            {
                out.add(m);
            }
            else if (taken.add(m.whole_first))
            {
                add(out, standing.get(m.whole_first), m.whole_first, words);
            }
        }
        for (final long first : byWords)
        {
            final String words = made.get(first);
            if ((words != null) && taken.add(first))
            {
                add(out, null, first, words);
            }
        }
        return out;
    }

    /** How often a whole of the group changed: a read of its log that saw it grow meanwhile is read again. */
    static long generation(@Nullable final String groupId)
    {
        final AtomicLong changes = (groupId == null) ? null : CHANGES.get(groupId.toLowerCase(Locale.ROOT));
        return (changes == null) ? 0L : changes.get();
    }

    /** A whole of the group shows otherwise from now on: a read of its log under way is read again. */
    static void again(@Nullable final String groupId)
    {
        if (groupId != null)
        {
            CHANGES.computeIfAbsent(groupId.toLowerCase(Locale.ROOT), group -> new AtomicLong()).incrementAndGet();
        }
    }

    /**
     * The book bound the whole whose first part's row is firstId (bound: GroupWholeBook.ourFirst, theirs) or unbound it
     * (unbind): a read of its group's log under way is read again, the list of chats reads its row again, and the open
     * log of the group shows the whole again after the rows handed to it before (HelperGroup.after_group_row_adds);
     * unbound, its rows name no whole any more, and the log is read again.
     */
    static void changed(@Nullable final String groupId, final long firstId, final boolean bound)
    {
        if ((groupId == null) || (firstId <= 0L))
        {
            return;
        }
        again(groupId);
        HelperFriend.refresh_chat_list_group_row_wrapper(groupId.toLowerCase(Locale.ROOT));
        final GroupMessageListFragment open = MainActivity.group_message_list_fragment;
        if ((open == null) || !groupId.equalsIgnoreCase(open.current_group_id))
        {
            return;
        }
        if (bound)
        {
            HelperGroup.after_group_row_adds(() -> open.whole_shown_again(firstId));
        }
        else
        {
            open.update_all_messages_async();
        }
    }

    /** The firsts the rows of wholes name, in their order. */
    private static Set<Long> firstsOf(final List<GroupMessage> rows)
    {
        final Set<Long> firsts = new LinkedHashSet<>();
        for (final GroupMessage m : rows)
        {
            if ((m != null) && (m.whole_first > 0L))
            {
                firsts.add(m.whole_first);
            }
        }
        return firsts;
    }

    /** Of the wholes whose firsts are named, the words of those made, by their first; none when it cannot be read. */
    private static Map<Long, String> made(final Collection<Long> firsts)
    {
        final Map<Long, String> made = new HashMap<>();
        final List<Long> names = new ArrayList<>(firsts);
        for (int from = 0; from < names.size(); from += NAMES_MAX)
        {
            final List<Long> chunk = names.subList(from, Math.min(names.size(), from + NAMES_MAX));
            final StringBuilder sql = new StringBuilder(MADE_SQL_HEAD);
            final Object[] args = new Object[chunk.size() + 1];
            for (int i = 0; i < chunk.size(); i++)
            {
                sql.append((i == 0) ? "?" : ", ?");
                args[i] = chunk.get(i);
            }
            args[chunk.size()] = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
            for (final Object[] row : OrmaDatabase.run_query_rows_with_args(sql.append(MADE_SQL_TAIL).toString(), 2,
                                                                            args))
            {
                if ((row[0] instanceof Number) && (row[1] instanceof String))
                {
                    made.put(((Number) row[0]).longValue(), (String) row[1]);
                }
            }
        }
        return made;
    }

    /** The firsts of the wholes whose words likePattern finds, the newest first; none for no pattern. */
    private static List<Long> byWords(@Nullable final String likePattern)
    {
        final List<Long> out = new ArrayList<>();
        if ((likePattern == null) || likePattern.isEmpty())
        {
            return out;
        }
        for (final Object[] row : OrmaDatabase.run_query_rows_with_args(BY_WORDS_SQL, 1, likePattern,
                                                                        (long) FOUND_BY_WORDS_MAX))
        {
            if (row[0] instanceof Number)
            {
                out.add(((Number) row[0]).longValue());
            }
        }
        return out;
    }

    /** The first of a whole made with its words: the row a search found, else read by its id; none once it is gone. */
    private static void add(final List<GroupMessage> out, @Nullable final GroupMessage found, final long first,
                            final String words)
    {
        final GroupMessage row = (found != null) ? found : rowOf(first);
        if (row != null)
        {
            row.text = words;
            out.add(row);
        }
    }

    @Nullable
    private static GroupMessage rowOf(final long id)
    {
        try
        {
            final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().idEq(id).toList();
            return ((rows == null) || rows.isEmpty()) ? null : rows.get(0);
        }
        catch (Exception e)
        {
            Log.i(TAG, "row:EE:" + e.getMessage());
            return null;
        }
    }
}
