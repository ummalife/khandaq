package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (parity GRP-09, docs/DESIGN-group-mentions-hidden.md section 3): the members of groups whose messages this
 * profile hides, by their key in the group. Hiding is a filter of what is shown: what they send is kept as it comes
 * (read, without a mark or a notification), and their messages, old and new, leave the group's log, its search, its
 * files and the last line of its row until Show their messages brings them all back.
 *
 * <p>The list is one value of the profile's encrypted globals table ({@code group_hidden_members}), one line per member,
 * {@code <chat id, lowercase hex>:<member key, uppercase hex>}, oldest first, as AirBlockList keeps the blocked keys:
 * the profile's database carries it (the encrypted backup and the full export too), the Tox savedata never does. It is
 * never sent.
 *
 * <p>Calls come from any thread: the toxcore callbacks read it for every message, the dossier and Settings change it.
 * Writes reach the database on one background thread, in order; listeners hear on the main thread.
 *
 * <p>KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): a read of the list that fails is never taken for a list of nobody: nothing
 * is kept for it, and it is read again as SettingRead tells. Meanwhile nobody counts as hidden, Hide and Show of the
 * person are refused, and what asks the list (an offer, the notification of a text) waits for it. Once it reads, the
 * texts of a member hidden that came meanwhile are kept read, as a hide keeps them, and what shows the list hears.
 */
final class GroupHiddenMembers
{
    private static final String TAG = "trifa.GroupHidden";

    static final String OPTS_KEY = "group_hidden_members";
    /** A guard for the stored value only: nobody hides this many members by hand. */
    static final int MAX_MEMBERS = 2000;

    private static final Pattern CHAT_ID = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern MEMBER_KEY = Pattern.compile("[0-9A-F]{64}");

    interface Listener
    {
        /** A member was hidden or shown again, on the main thread. */
        void onGroupHiddenMembersChanged(String groupId, String memberKey, boolean hidden);
    }

    /** Where the list is kept: the profile's globals table, or a test's memory. */
    interface Store
    {
        @Nullable
        String read();

        void write(@Nullable String value);
    }

    /** One hidden member: the group's chat id (lowercase) and their key in it (uppercase). */
    static final class Entry
    {
        final String groupId;
        final String memberKey;

        Entry(final String groupId, final String memberKey)
        {
            this.groupId = groupId;
            this.memberKey = memberKey;
        }

        String id()
        {
            return groupId + ":" + memberKey;
        }
    }

    private static final Object LOCK = new Object();
    /** Oldest first and unmodifiable; null until read. */
    private static List<Entry> cache = null;
    /** The ids of {@link #cache}, and its keys alone, for the checks of every message. */
    private static Set<String> cacheIds = Collections.emptySet();
    private static Set<String> cacheKeys = Collections.emptySet();
    /** The database the cache was read from: another profile opens another one, and the cache goes. */
    private static Object cacheSource = null;
    private static Store testStore = null;
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static ScheduledExecutorService writer = null;
    private static Handler mainHandler = null;
    /** KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the read of the list, which may fail. */
    private static final SettingRead READ = new SettingRead(OPTS_KEY, TAG, LOCK, GroupHiddenMembers::writer,
                                                            () -> loadedLocked(true) != null,
                                                            GroupHiddenMembers::readable);

    private GroupHiddenMembers()
    {
    }

    // ---- the list of the open profile ----

    /** Whether this profile hides the messages of {@code memberKey} in the group {@code groupId}. */
    static boolean isHidden(@Nullable final String groupId, @Nullable final String memberKey)
    {
        final String group = normalizedGroup(groupId);
        final String key = normalizedKey(memberKey);
        if ((group == null) || (key == null))
        {
            return false;
        }
        synchronized (LOCK)
        {
            // KHANDAQ (SYS-08): nobody counts as hidden while the list does not read.
            return (loadedLocked(false) != null) && cacheIds.contains(group + ":" + key);
        }
    }

    /**
     * Whether a member with this key is hidden in any group. A member's key is theirs in one group only, so this is the
     * same member; ChatBadgeBook asks it where it knows the key alone, as it asks the blocked keys.
     */
    static boolean isHiddenKey(@Nullable final String memberKey)
    {
        final String key = normalizedKey(memberKey);
        if (key == null)
        {
            return false;
        }
        synchronized (LOCK)
        {
            return (loadedLocked(false) != null) && cacheKeys.contains(key);
        }
    }

    /**
     * KHANDAQ (parity GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 7): whether a packet of the contact exchange
     * (GroupContactPackets) that {@code memberKey} sent in {@code groupId} goes on to GroupContactExchange. An offer of a
     * member hidden here is not taken, as one of a blocked key; their accept of an offer we made is, since the offer was
     * ours.
     */
    static boolean takesContactPacket(@Nullable final String groupId, @Nullable final String memberKey,
                                      @Nullable final byte[] data, final long length)
    {
        return !GroupContactPackets.isOfferPacket(data, length) || !isHidden(groupId, memberKey);
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): whether what asks the list (an offer that came, one we make) waits for it
     * to read: true while it does not, {@code again} asking it then, on the writer, in the same profile only.
     */
    static boolean holdsUntilRead(final Runnable again)
    {
        synchronized (LOCK)
        {
            if (loadedLocked(false) != null)
            {
                return false;
            }
            READ.hold(again);
            return true;
        }
    }

    /**
     * KHANDAQ (SYS-08): the notification of a member's text, {@code post}: posted unless the member is hidden. While
     * the list does not read it waits for it, and goes once it reads, unless the member is hidden then.
     */
    static void notifyUnlessHidden(@Nullable final String groupId, @Nullable final String memberKey,
                                   final Runnable post)
    {
        synchronized (LOCK)
        {
            if (loadedLocked(false) == null)
            {
                Log.i(TAG, "notification: waits for the list to read");
                READ.hold(() -> {
                    if (!isHidden(groupId, memberKey))
                    {
                        post.run();
                    }
                });
                return;
            }
        }
        if (!isHidden(groupId, memberKey))
        {
            post.run();
        }
    }

    /** Every hidden member, oldest first; KHANDAQ (SYS-08): nobody while the list does not read. */
    static List<Entry> snapshot()
    {
        synchronized (LOCK)
        {
            final List<Entry> list = loadedLocked(false);
            return (list == null) ? Collections.<Entry>emptyList() : list;
        }
    }

    /** The keys hidden in one group, uppercase. */
    static Set<String> keysIn(@Nullable final String groupId)
    {
        final String group = normalizedGroup(groupId);
        return (group == null) ? new HashSet<>() : keysOf(snapshot(), group);
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the keys hidden in one group for a backup, the list read again now;
     * throws while it does not read, so that no backup says that nobody is hidden.
     */
    static Set<String> keysInOrFail(@Nullable final String groupId) throws HelperGeneric.GOptsUnread
    {
        final String group = normalizedGroup(groupId);
        if (group == null)
        {
            return new HashSet<>();
        }
        final List<Entry> list;
        synchronized (LOCK)
        {
            list = loadedLocked(true);
        }
        if (list == null)
        {
            throw new HelperGeneric.GOptsUnread("the hidden members did not read");
        }
        return keysOf(list, group);
    }

    private static Set<String> keysOf(final List<Entry> list, final String group)
    {
        final Set<String> keys = new HashSet<>();
        for (final Entry entry : list)
        {
            if (entry.groupId.equals(group))
            {
                keys.add(entry.memberKey);
            }
        }
        return keys;
    }

    /**
     * Hides or shows again the messages of a member. Returns whether the list changed; false for a group id or a key
     * that is not one, and for a change already made. The listeners hear of a change on the main thread.
     */
    static boolean setHidden(@Nullable final String groupId, @Nullable final String memberKey, final boolean hidden)
    {
        return change(groupId, memberKey, hidden, false) == Changed.CHANGED;
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): what Hide or Show pressed by the person came to. */
    enum Changed
    {
        CHANGED, UNCHANGED, NOT_READ
    }

    /**
     * KHANDAQ (SYS-08): Hide or Show pressed by the person, in the dossier or the list of a member, as setHidden; the
     * list is read again now, and the change is refused (NOT_READ) while it still does not read.
     */
    static Changed setHiddenByThePerson(@Nullable final String groupId, @Nullable final String memberKey,
                                        final boolean hidden)
    {
        return change(groupId, memberKey, hidden, true);
    }

    private static Changed change(@Nullable final String groupId, @Nullable final String memberKey,
                                  final boolean hidden, final boolean now)
    {
        final String group = normalizedGroup(groupId);
        final String key = normalizedKey(memberKey);
        if ((group == null) || (key == null))
        {
            Log.i(TAG, "setHidden: not a group or not a member key");
            return Changed.UNCHANGED;
        }
        final String value;
        final String aside;
        final Object source;
        synchronized (LOCK)
        {
            final List<Entry> current = loadedLocked(now);
            if (current == null)
            {
                Log.i(TAG, "setHidden: the list does not read, nothing changed");
                return Changed.NOT_READ;
            }
            final List<Entry> next = hidden ? with(current, group, key) : without(current, group, key);
            if (next == current)
            {
                return Changed.UNCHANGED;
            }
            keep(next);
            value = next.isEmpty() ? null : encode(next);
            source = cacheSource;
            aside = READ.takeAside(source);
        }
        persist(value, aside, source);
        notifyListeners(group, key, hidden);
        return Changed.CHANGED;
    }

    /**
     * What a hide or a show changes besides the list, off the caller's thread: a hide marks the member's unread messages
     * in the group read and takes the marks they made (section 3.3 rule 2); either way the 190/03 sets go again (rule 8),
     * and the group's row and its log, when on screen, are drawn again from what they show now.
     */
    static void afterChange(@Nullable final String groupId, @Nullable final String memberKey, final boolean hidden)
    {
        final String group = normalizedGroup(groupId);
        final String key = normalizedKey(memberKey);
        if ((group == null) || (key == null))
        {
            return;
        }
        final Thread thread = new Thread(() -> drawnAgain(group, hidden ? Collections.singletonList(key)
                                                                        : Collections.<String>emptyList()),
                                         "group-hidden-change");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Of the group {@code group}, as the list shows it now: the unread messages of {@code hiddenKeys}, members hidden
     * in it, are marked read and the marks they made go (section 3.3 rule 2); the 190/03 sets go again (rule 8), and
     * the group's row and its log, when on screen, are drawn again. Off the caller's thread.
     */
    private static void drawnAgain(final String group, final List<String> hiddenKeys)
    {
        try
        {
            if (!hiddenKeys.isEmpty() && (TrifaToxService.orma != null))
            {
                // KHANDAQ (task 48, PWR-03): by index_unread_on_GroupMessage, the unread rows of the group, not
                // those of every chat (GroupMessage.is_newUnread).
                final List<GroupMessage> unread = TrifaToxService.orma.selectFromGroupMessage().
                        group_identifierEq(group).is_newUnread().directionEq(0).toList();
                for (final String key : hiddenKeys)
                {
                    for (final GroupMessage m : readOnHide(unread, key))
                    {
                        TrifaToxService.orma.updateGroupMessage().idEq(m.id).is_new(false).execute();
                    }
                }
                ChatBadgeBook.keysBlocked(hiddenKeys);
            }
            PushPreviewPeers.wakeSetsChanged();
            ChatListUiHelper.invalidate_unread_count_group(group);
            ChatListUiHelper.invalidate_group_last_message(group);
            HelperFriend.refresh_chat_list_group_row_wrapper(group);
            final GroupMessageListFragment log = MainActivity.group_message_list_fragment;
            if ((log != null) && group.equalsIgnoreCase(log.current_group_id))
            {
                log.update_all_messages_async();
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "afterChange:EE:" + e.getClass().getSimpleName());
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the list of {@code source} read after reads of it that failed. Meanwhile
     * nobody counted as hidden: the texts of its members hidden that came then are kept read now, as a hide keeps them,
     * each group is drawn again, and what shows the list hears, once for each group.
     */
    private static void afterRead(final Object source, final List<Entry> list)
    {
        final Map<String, List<String>> byGroup = new LinkedHashMap<>();
        for (final Entry entry : list)
        {
            byGroup.computeIfAbsent(entry.groupId, group -> new ArrayList<>()).add(entry.memberKey);
        }
        Log.i(TAG, "the list read after reads of it failed: " + byGroup.size() + " groups with members hidden");
        if (byGroup.isEmpty())
        {
            return;
        }
        final Thread thread = new Thread(() -> {
            for (final Map.Entry<String, List<String>> group : byGroup.entrySet())
            {
                if (TrifaToxService.orma != source)
                {
                    // Another profile opened since: these are not its groups.
                    return;
                }
                drawnAgain(group.getKey(), group.getValue());
                notifyListeners(group.getKey(), group.getValue().get(0), true);
            }
        }, "group-hidden-read");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): an import over the profile took rows of this store at the start
     * (ImportLeftovers): what was read of them goes, so that nothing writes it back, and they are read again.
     */
    static void forgetRead()
    {
        synchronized (LOCK)
        {
            cache = null;
            cacheIds = Collections.emptySet();
            cacheKeys = Collections.emptySet();
            cacheSource = null;
        }
    }

    static void addListener(@Nullable final Listener listener)
    {
        if (listener != null)
        {
            LISTENERS.addIfAbsent(listener);
        }
    }

    static void removeListener(@Nullable final Listener listener)
    {
        LISTENERS.remove(listener);
    }

    /** A test keeps the list in {@code store}, written at once; null goes back to the database. */
    static void useStoreForTest(@Nullable final Store store)
    {
        synchronized (LOCK)
        {
            testStore = store;
            cache = null;
            cacheSource = null;
            cacheIds = Collections.emptySet();
            cacheKeys = Collections.emptySet();
        }
    }

    /** For a unit test: returns once what the writer thread was given until now has run. */
    static void awaitWritesForTest() throws Exception
    {
        writer().submit(() -> {
        }).get(20, TimeUnit.SECONDS);
    }

    /**
     * The list of the open profile, read when it is not in memory. KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): null while
     * a read of it fails, nothing kept for it; a read not asked for by the person ({@code now} false) waits out the
     * pause after the read that failed, giving null without a read then.
     */
    @Nullable
    private static List<Entry> loadedLocked(final boolean now)
    {
        final Object source = (testStore != null) ? testStore : TrifaToxService.orma;
        if (source == null)
        {
            // The database is not open yet (or any more): nothing can be read, and nobody is hidden.
            return (cache == null) ? Collections.<Entry>emptyList() : cache;
        }
        if ((cache != null) && (cacheSource == source))
        {
            return cache;
        }
        if (testStore != null)
        {
            keep(decode(testStore.read()));
            cacheSource = source;
            return cache;
        }
        final boolean wasUnread = READ.unread(source);
        final String stored;
        try
        {
            stored = READ.read(source, now);
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            return null;
        }
        keep(decode(stored));
        cacheSource = source;
        READ.settled(source);
        if (wasUnread)
        {
            afterRead(source, cache);
        }
        return cache;
    }

    private static void keep(final List<Entry> list)
    {
        cache = list;
        final Set<String> ids = new HashSet<>();
        final Set<String> keys = new HashSet<>();
        for (final Entry entry : list)
        {
            ids.add(entry.id());
            keys.add(entry.memberKey);
        }
        cacheIds = ids;
        cacheKeys = keys;
    }

    private static void persist(@Nullable final String value, @Nullable final String aside, final Object source)
    {
        final Store store;
        synchronized (LOCK)
        {
            store = testStore;
        }
        if (store != null)
        {
            store.write(value);
            return;
        }
        writer().execute(() -> {
            // None is open, or another profile opened since: the change was made in this one.
            if ((TrifaToxService.orma == null) || (TrifaToxService.orma != source))
            {
                return;
            }
            if (aside != null)
            {
                // KHANDAQ (SYS-08): a list this version could not read, set aside before the change goes over it.
                HelperGeneric.set_g_opts_aside(OPTS_KEY, aside);
            }
            if (value == null)
            {
                HelperGeneric.del_g_opts(OPTS_KEY);
            }
            else
            {
                HelperGeneric.set_g_opts(OPTS_KEY, value);
            }
        });
    }

    private static ScheduledExecutorService writer()
    {
        synchronized (LOCK)
        {
            if (writer == null)
            {
                writer = Executors.newSingleThreadScheduledExecutor(runnable -> {
                    final Thread thread = new Thread(runnable, "group-hidden-writer");
                    thread.setDaemon(true);
                    return thread;
                });
            }
            return writer;
        }
    }

    private static void notifyListeners(final String groupId, final String memberKey, final boolean hidden)
    {
        if (LISTENERS.isEmpty())
        {
            return;
        }
        final Runnable tell = () -> {
            for (final Listener listener : LISTENERS)
            {
                listener.onGroupHiddenMembersChanged(groupId, memberKey, hidden);
            }
        };
        final Handler handler;
        synchronized (LOCK)
        {
            if (mainHandler == null)
            {
                mainHandler = new Handler(Looper.getMainLooper());
            }
            handler = mainHandler;
        }
        handler.post(tell);
    }

    // ---- what is shown (unit tested) ----

    /**
     * The messages of a group's log without those of its hidden members ({@code hiddenKeys}, uppercase): an incoming
     * message whose author is hidden is left out. Ours and the group's own lines stay. The list given is not changed.
     */
    static List<GroupMessage> shown(@Nullable final List<GroupMessage> messages, @Nullable final Set<String> hiddenKeys)
    {
        if ((messages == null) || (hiddenKeys == null) || hiddenKeys.isEmpty())
        {
            return messages;
        }
        final List<GroupMessage> kept = new ArrayList<>(messages.size());
        for (final GroupMessage m : messages)
        {
            if (!hides(m, hiddenKeys))
            {
                kept.add(m);
            }
        }
        return kept;
    }

    /** Of a group's unread messages, those a hide of {@code memberKey} marks read: theirs (section 3.3 rule 2). */
    static List<GroupMessage> readOnHide(@Nullable final List<GroupMessage> unread, @Nullable final String memberKey)
    {
        final List<GroupMessage> marked = new ArrayList<>();
        final String key = normalizedKey(memberKey);
        if ((unread == null) || (key == null))
        {
            return marked;
        }
        for (final GroupMessage m : unread)
        {
            if (hides(m, Collections.singleton(key)))
            {
                marked.add(m);
            }
        }
        return marked;
    }

    /** Whether the message is one of a hidden member: received, and its author's key on {@code hiddenKeys}. */
    static boolean hides(@Nullable final GroupMessage m, @Nullable final Set<String> hiddenKeys)
    {
        if ((m == null) || (hiddenKeys == null) || hiddenKeys.isEmpty() || (m.direction != 0))
        {
            return false;
        }
        final String key = normalizedKey(m.tox_group_peer_pubkey);
        return (key != null) && hiddenKeys.contains(key);
    }

    /** Whether the message is one of a member hidden in its group, by the list of the open profile. */
    static boolean hides(@Nullable final GroupMessage m)
    {
        return (m != null) && (m.direction == 0) && isHidden(m.group_identifier, m.tox_group_peer_pubkey);
    }

    /**
     * The reactions of a message as drawn (HelperMessageReaction's JSON: entries {"e": emoji, "p": [actors]}), without
     * the actors on {@code hiddenKeys}; an entry they alone made goes. An entry without them (the entry of the times of
     * the group reactions, whose list is empty, included) stays as it is. The JSON given when nobody is hidden or it cannot be read.
     */
    @Nullable
    static String withoutHiddenReactions(@Nullable final String reactionsJson, @Nullable final Set<String> hiddenKeys)
    {
        if ((reactionsJson == null) || reactionsJson.isEmpty() || (hiddenKeys == null) || hiddenKeys.isEmpty())
        {
            return reactionsJson;
        }
        try
        {
            final JSONArray in = new JSONArray(reactionsJson);
            final JSONArray out = new JSONArray();
            boolean changed = false;
            for (int i = 0; i < in.length(); i++)
            {
                final JSONObject entry = in.optJSONObject(i);
                final JSONArray actors = (entry == null) ? null : entry.optJSONArray("p");
                if ((actors == null) || !entry.has("e"))
                {
                    out.put(in.get(i));
                    continue;
                }
                final JSONArray kept = new JSONArray();
                for (int j = 0; j < actors.length(); j++)
                {
                    final String actor = actors.optString(j, "");
                    final String key = normalizedKey(actor);
                    if ((key == null) || !hiddenKeys.contains(key))
                    {
                        kept.put(actor);
                    }
                }
                if (kept.length() == actors.length())
                {
                    // Nobody of it hidden, the entry of the times with its empty list included: as it is.
                    out.put(entry);
                    continue;
                }
                changed = true;
                if (kept.length() > 0)
                {
                    final JSONObject copy = new JSONObject(entry.toString());
                    copy.put("p", kept);
                    out.put(copy);
                }
            }
            return changed ? out.toString() : reactionsJson;
        }
        catch (Exception e)
        {
            return reactionsJson;
        }
    }

    /** The reactions of a group message as its row draws them: without those of the members hidden in its group. */
    @Nullable
    static String shownReactions(@Nullable final GroupMessage m)
    {
        if (m == null)
        {
            return null;
        }
        return withoutHiddenReactions(m.reactions, keysIn(m.group_identifier));
    }

    // ---- the stored value (unit tested) ----

    /** A group's chat id as the list keeps it: 64 hex in lower case; null for anything else. */
    @Nullable
    static String normalizedGroup(@Nullable final String groupId)
    {
        if (groupId == null)
        {
            return null;
        }
        final String group = groupId.trim().toLowerCase(Locale.ROOT);
        return CHAT_ID.matcher(group).matches() ? group : null;
    }

    /** A member's key as the list keeps it: 64 hex in upper case; null for anything else. */
    @Nullable
    static String normalizedKey(@Nullable final String memberKey)
    {
        if (memberKey == null)
        {
            return null;
        }
        final String key = memberKey.trim().toUpperCase(Locale.ROOT);
        return MEMBER_KEY.matcher(key).matches() ? key : null;
    }

    /** The list with the member at its end; the same list when they are there already. Past MAX_MEMBERS the oldest go. */
    static List<Entry> with(final List<Entry> current, final String groupId, final String memberKey)
    {
        for (final Entry entry : current)
        {
            if (entry.groupId.equals(groupId) && entry.memberKey.equals(memberKey))
            {
                return current;
            }
        }
        final List<Entry> next = new ArrayList<>(current.size() + 1);
        next.addAll(current);
        next.add(new Entry(groupId, memberKey));
        while (next.size() > MAX_MEMBERS)
        {
            next.remove(0);
        }
        return Collections.unmodifiableList(next);
    }

    /** The list without the member; the same list when they were not there. */
    static List<Entry> without(final List<Entry> current, final String groupId, final String memberKey)
    {
        final List<Entry> next = new ArrayList<>(current.size());
        for (final Entry entry : current)
        {
            if (!(entry.groupId.equals(groupId) && entry.memberKey.equals(memberKey)))
            {
                next.add(entry);
            }
        }
        return (next.size() == current.size()) ? current : Collections.unmodifiableList(next);
    }

    static String encode(final List<Entry> list)
    {
        final StringBuilder out = new StringBuilder(list.size() * 130);
        for (final Entry entry : list)
        {
            if (out.length() > 0)
            {
                out.append('\n');
            }
            out.append(entry.id());
        }
        return out.toString();
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): whether this version reads a stored list whole: none, or lines of a chat
     * id and a key each. One with any other line is read as far as it goes, and set aside before a change goes over it.
     */
    static boolean readable(@Nullable final String value)
    {
        if ((value == null) || value.trim().isEmpty())
        {
            return true;
        }
        for (final String line : value.split("\n"))
        {
            if (line.trim().isEmpty())
            {
                continue;
            }
            final int colon = line.indexOf(':');
            if ((colon < 0) || (normalizedGroup(line.substring(0, colon)) == null)
                || (normalizedKey(line.substring(colon + 1)) == null))
            {
                return false;
            }
        }
        return true;
    }

    /** The stored value read back: a line that is not a chat id and a key is skipped, a member listed twice once. */
    static List<Entry> decode(@Nullable final String value)
    {
        if ((value == null) || value.trim().isEmpty())
        {
            return Collections.emptyList();
        }
        List<Entry> list = new ArrayList<>();
        for (final String line : value.split("\n"))
        {
            final int colon = line.indexOf(':');
            if (colon < 0)
            {
                continue;
            }
            final String group = normalizedGroup(line.substring(0, colon));
            final String key = normalizedKey(line.substring(colon + 1));
            if ((group != null) && (key != null))
            {
                list = new ArrayList<>(with(list, group, key));
            }
        }
        return Collections.unmodifiableList(list);
    }
}
