package com.zoffcc.applications.sorm;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * KHANDAQ (unit tests, inbox #65): an OrmaDatabase whose tables are lists in memory, so that a unit test runs a
 * receive path as it is, its database included.
 *
 * <p>A query is the object sorm builds, with its clauses as sorm writes them (where, set, order by, limit). They are
 * read back here instead of going to SQLite, so every column helper of a table works without a stand-in of its own,
 * and a clause this does not read fails the test (AssertionError) instead of being passed over. SQL's NULL holds: a
 * comparison with a null column is false, IS NULL finds it. A column may be quoted, as Filetransfer's are.
 *
 * <p>The tables of a group's history: GroupMessage, TRIFADatabaseGlobalsNew (g_opts), GroupDB, GroupPeerDB, Message
 * and FriendList; Filetransfer and FileDB, of a person's files; and ConferenceDB, the last of the lists of chats. Any
 * other table is sorm's own, with no database behind it: every read of it is empty.
 */
public class InMemoryOrma extends OrmaDatabase
{
    public final Rows<GroupMessage> groupMessages = new Rows<>(GroupMessage.class, "id");
    public final Rows<TRIFADatabaseGlobalsNew> globals = new Rows<>(TRIFADatabaseGlobalsNew.class, "key");
    public final Rows<GroupDB> groups = new Rows<>(GroupDB.class, "group_identifier");
    public final Rows<GroupPeerDB> groupPeers = new Rows<>(GroupPeerDB.class, "id");
    public final Rows<Message> messages = new Rows<>(Message.class, "id");
    public final Rows<FriendList> friends = new Rows<>(FriendList.class, "tox_public_key_string");
    public final Rows<ConferenceDB> conferences = new Rows<>(ConferenceDB.class, "conference_identifier");
    public final Rows<Filetransfer> transfers = new Rows<>(Filetransfer.class, "id");
    public final Rows<FileDB> files = new Rows<>(FileDB.class, "id");
    /** The where clause of every read of Message, as sorm wrote it, in their order: for a test of how it reads. */
    public final List<String> messageReads = Collections.synchronizedList(new ArrayList<>());
    /**
     * Every read of GroupMessage in their order, each term with its value, then its order and its limit
     * ({@code group_identifier=... and sent_timestamp>... | order by sent_timestamp DESC | limit 9}): for a test of
     * what a read asks of the database.
     */
    public final List<String> groupMessageReads = Collections.synchronizedList(new ArrayList<>());
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): while true, a read of TRIFADatabaseGlobalsNew does not go through, as
     * sorm's on a database that fails: toList() gives none, count() 0, and toListOrFail() throws. Writes go through.
     */
    public volatile boolean globalsReadsFail = false;
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08, level R): for a key, what runs once, on the thread that reads, in the
     * next toListOrFail() of TRIFADatabaseGlobalsNew that asks for it and goes through, before it gives its rows: for
     * a test of another database opened during a read, as HelperGeneric.read_g_opts reads.
     */
    public final java.util.Map<String, Runnable> duringGlobalsRead = new java.util.concurrent.ConcurrentHashMap<>();
    /** KHANDAQ (SYS-08): as {@link #globalsReadsFail}, for the reads that ask for one of these keys (or patterns). */
    public final java.util.Set<String> failingGlobals = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1): the tables whose reads do not go through now (FriendList, GroupDB,
     * ConferenceDB, Message, GroupMessage, and FileDB since H1c), as sorm's on a database that fails: toList() gives
     * none, count() 0, and toListOrFail() throws. Writes go through.
     */
    public final java.util.Set<String> failingTables = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public InMemoryOrma()
    {
        super("", "", false);
    }

    private enum Mode
    {
        SELECT, UPDATE, DELETE
    }

    // ---- GroupMessage ----

    private final class GroupMessageQuery extends GroupMessage
    {
        private final Mode mode;

        GroupMessageQuery(final Mode mode)
        {
            this.mode = mode;
        }

        @Override
        public List<GroupMessage> toList()
        {
            groupMessageReads.add(groupMessages.describe(sql_where, bind_where_vars, sql_orderby, sql_limit));
            if (failingTables.contains("GroupMessage"))
            {
                return new ArrayList<>();
            }
            return groupMessages.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public List<GroupMessage> toListOrFail() throws java.sql.SQLException
        {
            groupMessageReads.add(groupMessages.describe(sql_where, bind_where_vars, sql_orderby, sql_limit));
            if (failingTables.contains("GroupMessage"))
            {
                throw new java.sql.SQLException("disk I/O error");
            }
            return groupMessages.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public int count()
        {
            if (failingTables.contains("GroupMessage"))
            {
                return 0;
            }
            return groupMessages.select(mode, sql_where, bind_where_vars, "", "").size();
        }

        @Override
        public void execute()
        {
            groupMessages.execute(mode, sql_where, bind_where_vars, sql_set, bind_set_vars);
        }
    }

    @Override
    public GroupMessage selectFromGroupMessage()
    {
        return new GroupMessageQuery(Mode.SELECT);
    }

    @Override
    public long insertIntoGroupMessage(final GroupMessage obj)
    {
        return groupMessages.insert(obj);
    }

    @Override
    public GroupMessage updateGroupMessage()
    {
        return new GroupMessageQuery(Mode.UPDATE);
    }

    @Override
    public GroupMessage deleteFromGroupMessage()
    {
        return new GroupMessageQuery(Mode.DELETE);
    }

    // ---- TRIFADatabaseGlobalsNew ----

    private final class GlobalsQuery extends TRIFADatabaseGlobalsNew
    {
        private final Mode mode;

        GlobalsQuery(final Mode mode)
        {
            this.mode = mode;
        }

        /** Whether this read is one that does not go through now (globalsReadsFail, failingGlobals). */
        private boolean fails()
        {
            if (globalsReadsFail)
            {
                return true;
            }
            for (final OrmaBindvar bound : bind_where_vars)
            {
                if ((bound.value instanceof String) && failingGlobals.contains(bound.value))
                {
                    return true;
                }
            }
            return false;
        }

        @Override
        public List<TRIFADatabaseGlobalsNew> toList()
        {
            if (fails())
            {
                return new ArrayList<>();
            }
            return globals.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public List<TRIFADatabaseGlobalsNew> toListOrFail() throws java.sql.SQLException
        {
            if (fails())
            {
                throw new java.sql.SQLException("disk I/O error");
            }
            during();
            return globals.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        /** What duringGlobalsRead holds for a key this read asks for runs, once. */
        private void during()
        {
            for (final OrmaBindvar bound : bind_where_vars)
            {
                final Runnable then = (bound.value instanceof String) ? duringGlobalsRead.remove(bound.value) : null;
                if (then != null)
                {
                    then.run();
                }
            }
        }

        @Override
        public int count()
        {
            if (fails())
            {
                return 0;
            }
            return globals.select(mode, sql_where, bind_where_vars, "", "").size();
        }

        @Override
        public void execute()
        {
            globals.execute(mode, sql_where, bind_where_vars, sql_set, bind_set_vars);
        }
    }

    @Override
    public TRIFADatabaseGlobalsNew selectFromTRIFADatabaseGlobalsNew()
    {
        return new GlobalsQuery(Mode.SELECT);
    }

    @Override
    public long insertIntoTRIFADatabaseGlobalsNew(final TRIFADatabaseGlobalsNew obj)
    {
        return globals.insert(obj);
    }

    @Override
    public TRIFADatabaseGlobalsNew updateTRIFADatabaseGlobalsNew()
    {
        return new GlobalsQuery(Mode.UPDATE);
    }

    @Override
    public TRIFADatabaseGlobalsNew deleteFromTRIFADatabaseGlobalsNew()
    {
        return new GlobalsQuery(Mode.DELETE);
    }

    // ---- GroupDB ----

    private final class GroupQuery extends GroupDB
    {
        private final Mode mode;

        GroupQuery(final Mode mode)
        {
            this.mode = mode;
        }

        @Override
        public List<GroupDB> toList()
        {
            if (failingTables.contains("GroupDB"))
            {
                return new ArrayList<>();
            }
            return groups.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public List<GroupDB> toListOrFail() throws java.sql.SQLException
        {
            if (failingTables.contains("GroupDB"))
            {
                throw new java.sql.SQLException("disk I/O error");
            }
            return groups.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public int count()
        {
            if (failingTables.contains("GroupDB"))
            {
                return 0;
            }
            return groups.select(mode, sql_where, bind_where_vars, "", "").size();
        }

        @Override
        public void execute()
        {
            groups.execute(mode, sql_where, bind_where_vars, sql_set, bind_set_vars);
            // As the database does (GroupDB.execute): what HelperGroup reads of a group from memory (GroupStateCache,
            // keyed by this count) is read again after a write.
            if (mode != Mode.SELECT)
            {
                group_db_writes.incrementAndGet();
            }
        }
    }

    @Override
    public GroupDB selectFromGroupDB()
    {
        return new GroupQuery(Mode.SELECT);
    }

    @Override
    public long insertIntoGroupDB(final GroupDB obj)
    {
        final long id = groups.insert(obj);
        group_db_writes.incrementAndGet();
        return id;
    }

    @Override
    public GroupDB updateGroupDB()
    {
        return new GroupQuery(Mode.UPDATE);
    }

    @Override
    public GroupDB deleteFromGroupDB()
    {
        return new GroupQuery(Mode.DELETE);
    }

    // ---- GroupPeerDB ----

    private final class GroupPeerQuery extends GroupPeerDB
    {
        private final Mode mode;

        GroupPeerQuery(final Mode mode)
        {
            this.mode = mode;
        }

        @Override
        public List<GroupPeerDB> toList()
        {
            return groupPeers.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public int count()
        {
            return groupPeers.select(mode, sql_where, bind_where_vars, "", "").size();
        }

        @Override
        public void execute()
        {
            groupPeers.execute(mode, sql_where, bind_where_vars, sql_set, bind_set_vars);
        }
    }

    @Override
    public GroupPeerDB selectFromGroupPeerDB()
    {
        return new GroupPeerQuery(Mode.SELECT);
    }

    @Override
    public long insertIntoGroupPeerDB(final GroupPeerDB obj)
    {
        return groupPeers.insert(obj);
    }

    @Override
    public GroupPeerDB updateGroupPeerDB()
    {
        return new GroupPeerQuery(Mode.UPDATE);
    }

    @Override
    public GroupPeerDB deleteFromGroupPeerDB()
    {
        return new GroupPeerQuery(Mode.DELETE);
    }

    // ---- Message ----

    private final class MessageQuery extends Message
    {
        private final Mode mode;

        MessageQuery(final Mode mode)
        {
            this.mode = mode;
        }

        @Override
        public List<Message> toList()
        {
            messageReads.add(sql_where);
            if (failingTables.contains("Message"))
            {
                return new ArrayList<>();
            }
            return messages.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public List<Message> toListOrFail() throws java.sql.SQLException
        {
            messageReads.add(sql_where);
            if (failingTables.contains("Message"))
            {
                throw new java.sql.SQLException("disk I/O error");
            }
            return messages.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public int count()
        {
            messageReads.add(sql_where);
            if (failingTables.contains("Message"))
            {
                return 0;
            }
            return messages.select(mode, sql_where, bind_where_vars, "", "").size();
        }

        @Override
        public void execute()
        {
            messages.execute(mode, sql_where, bind_where_vars, sql_set, bind_set_vars);
        }
    }

    @Override
    public Message selectFromMessage()
    {
        return new MessageQuery(Mode.SELECT);
    }

    @Override
    public long insertIntoMessage(final Message obj)
    {
        return messages.insert(obj);
    }

    @Override
    public Message updateMessage()
    {
        return new MessageQuery(Mode.UPDATE);
    }

    @Override
    public Message deleteFromMessage()
    {
        return new MessageQuery(Mode.DELETE);
    }

    // ---- FriendList ----

    private final class FriendQuery extends FriendList
    {
        private final Mode mode;

        FriendQuery(final Mode mode)
        {
            this.mode = mode;
        }

        @Override
        public List<FriendList> toList()
        {
            if (failingTables.contains("FriendList"))
            {
                return new ArrayList<>();
            }
            return friends.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public List<FriendList> toListOrFail() throws java.sql.SQLException
        {
            if (failingTables.contains("FriendList"))
            {
                throw new java.sql.SQLException("disk I/O error");
            }
            return friends.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public int count()
        {
            if (failingTables.contains("FriendList"))
            {
                return 0;
            }
            return friends.select(mode, sql_where, bind_where_vars, "", "").size();
        }

        @Override
        public void execute()
        {
            friends.execute(mode, sql_where, bind_where_vars, sql_set, bind_set_vars);
        }
    }

    @Override
    public FriendList selectFromFriendList()
    {
        return new FriendQuery(Mode.SELECT);
    }

    @Override
    public long insertIntoFriendList(final FriendList obj)
    {
        return friends.insert(obj);
    }

    @Override
    public FriendList updateFriendList()
    {
        return new FriendQuery(Mode.UPDATE);
    }

    @Override
    public FriendList deleteFromFriendList()
    {
        return new FriendQuery(Mode.DELETE);
    }

    // ---- ConferenceDB ----

    private final class ConferenceQuery extends ConferenceDB
    {
        private final Mode mode;

        ConferenceQuery(final Mode mode)
        {
            this.mode = mode;
        }

        @Override
        public List<ConferenceDB> toList()
        {
            if (failingTables.contains("ConferenceDB"))
            {
                return new ArrayList<>();
            }
            return conferences.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public List<ConferenceDB> toListOrFail() throws java.sql.SQLException
        {
            if (failingTables.contains("ConferenceDB"))
            {
                throw new java.sql.SQLException("disk I/O error");
            }
            return conferences.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public int count()
        {
            if (failingTables.contains("ConferenceDB"))
            {
                return 0;
            }
            return conferences.select(mode, sql_where, bind_where_vars, "", "").size();
        }

        @Override
        public void execute()
        {
            conferences.execute(mode, sql_where, bind_where_vars, sql_set, bind_set_vars);
        }
    }

    @Override
    public ConferenceDB selectFromConferenceDB()
    {
        return new ConferenceQuery(Mode.SELECT);
    }

    @Override
    public long insertIntoConferenceDB(final ConferenceDB obj)
    {
        return conferences.insert(obj);
    }

    @Override
    public ConferenceDB updateConferenceDB()
    {
        return new ConferenceQuery(Mode.UPDATE);
    }

    @Override
    public ConferenceDB deleteFromConferenceDB()
    {
        return new ConferenceQuery(Mode.DELETE);
    }

    // ---- Filetransfer ----

    private final class FiletransferQuery extends Filetransfer
    {
        private final Mode mode;

        FiletransferQuery(final Mode mode)
        {
            this.mode = mode;
        }

        @Override
        public List<Filetransfer> toList()
        {
            return transfers.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public int count()
        {
            return transfers.select(mode, sql_where, bind_where_vars, "", "").size();
        }

        @Override
        public void execute()
        {
            transfers.execute(mode, sql_where, bind_where_vars, sql_set, bind_set_vars);
        }
    }

    @Override
    public Filetransfer selectFromFiletransfer()
    {
        return new FiletransferQuery(Mode.SELECT);
    }

    @Override
    public long insertIntoFiletransfer(final Filetransfer obj)
    {
        return transfers.insert(obj);
    }

    @Override
    public Filetransfer updateFiletransfer()
    {
        return new FiletransferQuery(Mode.UPDATE);
    }

    @Override
    public Filetransfer deleteFromFiletransfer()
    {
        return new FiletransferQuery(Mode.DELETE);
    }

    // ---- FileDB ----

    private final class FileDBQuery extends FileDB
    {
        private final Mode mode;

        FileDBQuery(final Mode mode)
        {
            this.mode = mode;
        }

        @Override
        public List<FileDB> toList()
        {
            if (failingTables.contains("FileDB"))
            {
                return new ArrayList<>();
            }
            return files.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public List<FileDB> toListOrFail() throws java.sql.SQLException
        {
            if (failingTables.contains("FileDB"))
            {
                throw new java.sql.SQLException("disk I/O error");
            }
            return files.select(mode, sql_where, bind_where_vars, sql_orderby, sql_limit);
        }

        @Override
        public int count()
        {
            if (failingTables.contains("FileDB"))
            {
                return 0;
            }
            return files.select(mode, sql_where, bind_where_vars, "", "").size();
        }

        @Override
        public void execute()
        {
            files.execute(mode, sql_where, bind_where_vars, sql_set, bind_set_vars);
        }
    }

    @Override
    public FileDB selectFromFileDB()
    {
        return new FileDBQuery(Mode.SELECT);
    }

    @Override
    public long insertIntoFileDB(final FileDB obj)
    {
        return files.insert(obj);
    }

    @Override
    public FileDB updateFileDB()
    {
        return new FileDBQuery(Mode.UPDATE);
    }

    @Override
    public FileDB deleteFromFileDB()
    {
        return new FileDBQuery(Mode.DELETE);
    }

    // ---- the rows of one table ----

    /**
     * The rows of one table. What goes in and what comes out are copies, as with a database: a row read is a new
     * object, and changing it changes nothing stored. Thread-safe: the receive paths read and write from threads of
     * their own (a delivery receipt, a list refresh).
     */
    public static final class Rows<T>
    {
        // KHANDAQ (ANR, 16.12.2026): "direction + 0" and "+state", sorm's terms of the queries in transit
        // (Message.directionInTransitEq), compare as the column itself.
        private static final Pattern COMPARE = Pattern.compile(
                "^\\+?\"?([A-Za-z0-9_]+)\"?(?:\\s*\\+\\s*0)?\\s*(<>|<=|>=|=|<|>)\\s*\\?(\\d+)$");
        // KHANDAQ (task 48, PWR-03): "is_new + 0=1", the term of a chat's unread messages as the chat list counts them
        // (GroupMessage.is_newUnread, Message.is_newUnread), compares the column with a number written in the term.
        private static final Pattern COMPARE_NUMBER = Pattern.compile(
                "^\"?([A-Za-z0-9_]+)\"?(?:\\s*\\+\\s*0)?\\s*(<>|<=|>=|=|<|>)\\s*(-?\\d+)$");
        // KHANDAQ (task 48, PWR-03): "substr(group_identifier, 1, 8)=substr(?N, 1, 8)", the first term of the chat
        // list's newest messages of a chat (GroupMessage.group_identifierNewestEq, Message.tox_friendpubkeyNewestEq),
        // compares the first characters of the column with those of the value. Read only from the first character and
        // with one length on both sides, as sorm writes it.
        private static final Pattern FIRST_CHARACTERS = Pattern.compile(
                "^substr\\(\\s*\"?([A-Za-z0-9_]+)\"?\\s*,\\s*1\\s*,\\s*([1-9][0-9]*)\\s*\\)"
                + "\\s*=\\s*substr\\(\\s*\\?(\\d+)\\s*,\\s*1\\s*,\\s*([1-9][0-9]*)\\s*\\)$");
        // KHANDAQ (GRP-16, task 48): "sent_timestamp + 0 IS NOT NULL", the term of the rows sent near a time
        // (GroupMessage.sent_timestampDatedBetween), tests the column itself.
        private static final Pattern NULL_TEST =
                Pattern.compile("^\"?([A-Za-z0-9_]+)\"?(?:\\s*\\+\\s*0)?\\s+IS\\s+(NOT\\s+)?NULL$");
        private static final Pattern LIKE =
                Pattern.compile("^\"?([A-Za-z0-9_]+)\"?\\s+(NOT\\s+)?LIKE\\s+\\?(\\d+)\\s+ESCAPE\\s+'\\\\'$");
        private static final Pattern ORDER = Pattern.compile("^\"?([A-Za-z0-9_]+)\"?\\s+(ASC|DESC)$");
        private static final Pattern LIMIT = Pattern.compile("^limit\\s+(\\d+)\\s*(?:,\\s*(\\d+))?$");
        private static final Pattern SET = Pattern.compile("^\"?([A-Za-z0-9_]+)\"?\\s*=\\s*\\?(\\d+)$");

        private final Class<T> type;
        private final List<Field> columns = new ArrayList<>();
        private final Field key;
        private final boolean autoId;
        private final List<T> stored = new ArrayList<>();
        private long lastId = 0L;

        Rows(final Class<T> type, final String keyColumn)
        {
            this.type = type;
            for (final Field f : type.getDeclaredFields())
            {
                final int mod = f.getModifiers();
                if (Modifier.isPublic(mod) && !Modifier.isStatic(mod) && !Modifier.isFinal(mod))
                {
                    columns.add(f);
                }
            }
            this.key = column(keyColumn);
            this.autoId = (key.getType() == long.class);
        }

        /** A copy of every row, in the order they went in. */
        public synchronized List<T> all()
        {
            final List<T> out = new ArrayList<>();
            for (final T row : stored)
            {
                out.add(copy(row));
            }
            return out;
        }

        /** Stores a copy of the row, as an insert does; the id of an auto-increment table is the next one. */
        public synchronized long insert(final T row)
        {
            final T copy = copy(row);
            if (autoId)
            {
                lastId++;
                write(key, copy, lastId);
                stored.add(copy);
                return lastId;
            }
            final Object k = read(key, copy);
            for (final T existing : stored)
            {
                if (Objects.equals(read(key, existing), k))
                {
                    // What sorm's insert does on a constraint: it throws (HelperGeneric.set_g_opts updates then).
                    throw new RuntimeException("UNIQUE constraint failed: " + type.getSimpleName() + "." + key.getName());
                }
            }
            stored.add(copy);
            return stored.size();
        }

        synchronized List<T> select(final Mode mode, final String where, final List<OrmaBindvar> whereVars,
                                    final String orderBy, final String limit)
        {
            if (mode != Mode.SELECT)
            {
                throw new AssertionError("a read of an " + mode + " query of " + type.getSimpleName());
            }
            final List<Term> terms = terms(where, whereVars);
            final List<T> found = new ArrayList<>();
            for (final T row : stored)
            {
                if (matches(row, terms))
                {
                    found.add(row);
                }
            }
            final Comparator<T> order = order(orderBy);
            if (order != null)
            {
                found.sort(order);
            }
            int from = 0;
            int to = found.size();
            final String lim = (limit == null) ? "" : limit.trim();
            if (!lim.isEmpty())
            {
                final Matcher m = LIMIT.matcher(lim);
                if (!m.matches())
                {
                    throw new AssertionError("a limit this does not read: " + limit);
                }
                final int first = Integer.parseInt(m.group(1));
                if (m.group(2) == null)
                {
                    to = Math.min(to, first);
                }
                else
                {
                    from = Math.min(to, first);
                    to = Math.min(to, from + Integer.parseInt(m.group(2)));
                }
            }
            final List<T> out = new ArrayList<>();
            for (int i = from; i < to; i++)
            {
                out.add(copy(found.get(i)));
            }
            return out;
        }

        /** A read as {@link #groupMessageReads} lists it. */
        String describe(final String where, final List<OrmaBindvar> whereVars, final String orderBy, final String limit)
        {
            final StringBuilder out = new StringBuilder();
            for (final Term t : terms(where, whereVars))
            {
                out.append(out.length() == 0 ? "" : " and ")
                   .append(t.characters == 0 ? t.column.getName()
                                             : "substr(" + t.column.getName() + ", 1, " + t.characters + ")")
                   .append(t.op.startsWith("IS") || t.op.endsWith("LIKE") ? " " + t.op + " " : t.op)
                   .append(t.value == null ? "" : String.valueOf(t.value));
            }
            return out + " | " + ((orderBy == null) ? "" : orderBy.trim().replaceAll("\\s+", " ")) + " | "
                   + ((limit == null) ? "" : limit.trim().replaceAll("\\s+", " "));
        }

        synchronized void execute(final Mode mode, final String where, final List<OrmaBindvar> whereVars,
                                  final String set, final List<OrmaBindvar> setVars)
        {
            final List<Term> terms = terms(where, whereVars);
            if (mode == Mode.DELETE)
            {
                stored.removeIf(row -> matches(row, terms));
                return;
            }
            if (mode != Mode.UPDATE)
            {
                throw new AssertionError("execute() of a select of " + type.getSimpleName());
            }
            final String s = (set == null) ? "" : set.trim();
            if (!s.startsWith("set "))
            {
                throw new AssertionError("an update without a set clause: " + set);
            }
            final List<Field> fields = new ArrayList<>();
            final List<Object> values = new ArrayList<>();
            for (final String part : s.substring(4).split(","))
            {
                final Matcher m = SET.matcher(part.trim());
                if (!m.matches())
                {
                    throw new AssertionError("a set clause this does not read: " + part);
                }
                fields.add(column(m.group(1)));
                values.add(bound(setVars, m.group(2), BINDVAR_OFFSET_SET).value);
            }
            for (final T row : stored)
            {
                if (matches(row, terms))
                {
                    for (int i = 0; i < fields.size(); i++)
                    {
                        write(fields.get(i), row, values.get(i));
                    }
                }
            }
        }

        // ---- clauses ----

        private static final class Term
        {
            final Field column;
            final String op;
            final Object value;
            /** 0: the column; else its first characters, substr(column, 1, characters), and value is those of ?N. */
            final int characters;

            Term(final Field column, final String op, final Object value)
            {
                this(column, op, value, 0);
            }

            Term(final Field column, final String op, final Object value, final int characters)
            {
                this.column = column;
                this.op = op;
                this.value = value;
                this.characters = characters;
            }
        }

        private List<Term> terms(final String where, final List<OrmaBindvar> vars)
        {
            final String w = (where == null) ? "" : where.trim();
            if (!w.startsWith("where 1=1"))
            {
                throw new AssertionError("a where clause this does not read: " + where);
            }
            final List<Term> terms = new ArrayList<>();
            final String rest = w.substring("where 1=1".length()).trim();
            if (rest.isEmpty())
            {
                return terms;
            }
            if (!rest.startsWith("and "))
            {
                throw new AssertionError("a where clause this does not read: " + where);
            }
            for (final String part : rest.substring(4).split("\\s+and\\s+"))
            {
                final String p = part.trim();
                Matcher m = COMPARE.matcher(p);
                if (m.matches())
                {
                    terms.add(new Term(column(m.group(1)), m.group(2), bound(vars, m.group(3), BINDVAR_OFFSET_WHERE).value));
                    continue;
                }
                m = COMPARE_NUMBER.matcher(p);
                if (m.matches())
                {
                    terms.add(new Term(column(m.group(1)), m.group(2), Long.parseLong(m.group(3))));
                    continue;
                }
                m = NULL_TEST.matcher(p);
                if (m.matches())
                {
                    terms.add(new Term(column(m.group(1)), m.group(2) == null ? "IS NULL" : "IS NOT NULL", null));
                    continue;
                }
                m = LIKE.matcher(p);
                if (m.matches())
                {
                    terms.add(new Term(column(m.group(1)), m.group(2) == null ? "LIKE" : "NOT LIKE",
                                       bound(vars, m.group(3), BINDVAR_OFFSET_WHERE).value));
                    continue;
                }
                m = FIRST_CHARACTERS.matcher(p);
                if (m.matches() && m.group(2).equals(m.group(4)))
                {
                    final int characters = Integer.parseInt(m.group(2));
                    terms.add(new Term(column(m.group(1)), "=",
                                       firstCharacters(bound(vars, m.group(3), BINDVAR_OFFSET_WHERE).value, characters),
                                       characters));
                    continue;
                }
                throw new AssertionError("a where term this does not read: " + p);
            }
            return terms;
        }

        private static OrmaBindvar bound(final List<OrmaBindvar> vars, final String number, final int offset)
        {
            final int index = Integer.parseInt(number) - offset;
            if (vars == null || index < 0 || index >= vars.size())
            {
                throw new AssertionError("no value bound to ?" + number);
            }
            return vars.get(index);
        }

        private boolean matches(final T row, final List<Term> terms)
        {
            for (final Term t : terms)
            {
                final Object have = read(t.column, row);
                if (!holds(t.characters == 0 ? have : firstCharacters(have, t.characters), t.op, t.value))
                {
                    return false;
                }
            }
            return true;
        }

        /**
         * SQLite's substr(value, 1, characters): the first characters of a text, a shorter text whole, NULL for NULL.
         * SQLite counts the characters of a text (bytes only in a BLOB), so a character here is a code point.
         */
        private static Object firstCharacters(final Object value, final int characters)
        {
            if (value == null)
            {
                return null;
            }
            if (!(value instanceof String))
            {
                throw new AssertionError("the first characters of what is not a text: " + value);
            }
            final String text = (String) value;
            final int end = text.offsetByCodePoints(0, Math.min(characters, text.codePointCount(0, text.length())));
            return text.substring(0, end);
        }

        private static boolean holds(final Object have, final String op, final Object want)
        {
            switch (op)
            {
                case "IS NULL":
                    return have == null;
                case "IS NOT NULL":
                    return have != null;
                default:
                    break;
            }
            if (have == null || want == null)
            {
                return false;
            }
            if (op.equals("LIKE") || op.equals("NOT LIKE"))
            {
                final boolean like = likePattern(String.valueOf(want)).matcher(String.valueOf(have)).matches();
                return op.equals("LIKE") == like;
            }
            final int c;
            if ((have instanceof String) && (want instanceof String))
            {
                c = ((String) have).compareTo((String) want);
            }
            else if (!(have instanceof String) && !(want instanceof String))
            {
                c = Long.compare(number(have), number(want));
            }
            else
            {
                throw new AssertionError("a text compared with a number: " + have + " " + op + " " + want);
            }
            switch (op)
            {
                case "=":
                    return c == 0;
                case "<>":
                    return c != 0;
                case "<":
                    return c < 0;
                case "<=":
                    return c <= 0;
                case ">":
                    return c > 0;
                case ">=":
                    return c >= 0;
                default:
                    throw new AssertionError(op);
            }
        }

        private static long number(final Object v)
        {
            if (v instanceof Boolean)
            {
                return ((Boolean) v) ? 1L : 0L;
            }
            return ((Number) v).longValue();
        }

        /** SQLite's LIKE with ESCAPE '\': % any run, _ one character, ASCII letters in either case. */
        private static Pattern likePattern(final String like)
        {
            final StringBuilder re = new StringBuilder();
            for (int i = 0; i < like.length(); i++)
            {
                final char ch = like.charAt(i);
                if (ch == '\\' && i + 1 < like.length())
                {
                    re.append(Pattern.quote(String.valueOf(like.charAt(++i))));
                }
                else if (ch == '%')
                {
                    re.append(".*");
                }
                else if (ch == '_')
                {
                    re.append('.');
                }
                else
                {
                    re.append(Pattern.quote(String.valueOf(ch)));
                }
            }
            return Pattern.compile(re.toString(), Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        }

        private Comparator<T> order(final String orderBy)
        {
            final String o = (orderBy == null) ? "" : orderBy.trim();
            if (o.isEmpty())
            {
                return null;
            }
            if (!o.startsWith("order by"))
            {
                throw new AssertionError("an order this does not read: " + orderBy);
            }
            Comparator<T> all = null;
            for (final String part : o.substring("order by".length()).split(","))
            {
                final Matcher m = ORDER.matcher(part.trim());
                if (!m.matches())
                {
                    throw new AssertionError("an order this does not read: " + part);
                }
                final Field f = column(m.group(1));
                Comparator<T> one = (a, b) -> compareColumn(read(f, a), read(f, b));
                if (m.group(2).equals("DESC"))
                {
                    one = one.reversed();
                }
                all = (all == null) ? one : all.thenComparing(one);
            }
            return all;
        }

        /** NULL first, as SQLite sorts it ascending. */
        @SuppressWarnings({"unchecked", "rawtypes"})
        private static int compareColumn(final Object a, final Object b)
        {
            if (a == null || b == null)
            {
                return (a == null) ? ((b == null) ? 0 : -1) : 1;
            }
            if (a instanceof Boolean)
            {
                return Long.compare(number(a), number(b));
            }
            return ((Comparable) a).compareTo(b);
        }

        // ---- columns ----

        private Field column(final String name)
        {
            for (final Field f : columns)
            {
                if (f.getName().equals(name))
                {
                    return f;
                }
            }
            throw new AssertionError(type.getSimpleName() + " has no column " + name);
        }

        private T copy(final T row)
        {
            try
            {
                final T out = type.getDeclaredConstructor().newInstance();
                for (final Field f : columns)
                {
                    f.set(out, f.get(row));
                }
                return out;
            }
            catch (ReflectiveOperationException e)
            {
                throw new AssertionError(e);
            }
        }

        private static Object read(final Field f, final Object row)
        {
            try
            {
                return f.get(row);
            }
            catch (IllegalAccessException e)
            {
                throw new AssertionError(e);
            }
        }

        private static void write(final Field f, final Object row, final Object value)
        {
            try
            {
                final Class<?> t = f.getType();
                if (t == int.class)
                {
                    f.setInt(row, (int) number(value));
                }
                else if (t == long.class)
                {
                    f.setLong(row, number(value));
                }
                else if (t == boolean.class)
                {
                    f.setBoolean(row, number(value) != 0L);
                }
                else
                {
                    f.set(row, value);
                }
            }
            catch (IllegalAccessException e)
            {
                throw new AssertionError(e);
            }
        }
    }
}
