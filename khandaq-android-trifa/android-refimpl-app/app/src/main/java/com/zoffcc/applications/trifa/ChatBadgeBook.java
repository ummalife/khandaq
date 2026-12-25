package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * KHANDAQ (task 19 B, 03.12.2026): the marks of the chat list (docs/DESIGN-chatlist-badges.md): the new reactions to
 * our messages and the unread mentions of us, for every chat, with the summary its row reads from memory (§8). Every
 * mark is kept in the database (table {@link #TABLE}, step 10251), written in order on one background thread, and read
 * back in one query at the first use after a start; the marks whose message is gone meanwhile go then.
 *
 * <p>What reaches the marks comes through the static hooks below, from where the app stores a reaction or a message:
 * HelperMessageReaction, HelperGroup.insert_into_group_message_db, HelperMessageEdit and the places that delete. A chat
 * is known by the id of its row in the list (AirRepository: "f:" and a person's key in upper case, "g:" and a group's
 * id in lower case); a message by its row id in its table. Per device: nothing here goes to another device (§6).
 *
 * <p>Calls may come from any thread; listeners hear on the main thread.
 */
final class ChatBadgeBook
{
    private static final String TAG = "trifa.ChatBadgeBook";

    static final String TABLE = "ChatBadgeMark";
    /** The step of the database that adds the table, empty: nothing is backfilled (rule 2.1.8, 2.2.8). */
    static final String SCHEMA_SQL = "CREATE TABLE IF NOT EXISTS `" + TABLE + "` (`id` INTEGER PRIMARY KEY AUTOINCREMENT,"
                                     + " `chat_key` TEXT NOT NULL, `message_id` INTEGER NOT NULL,"
                                     + " `kind` INTEGER NOT NULL, `actor` TEXT NOT NULL,"
                                     + " `emoji` TEXT NOT NULL DEFAULT '', `message_ms` INTEGER NOT NULL,"
                                     + " UNIQUE (`chat_key`, `message_id`, `kind`, `actor`));"
                                     + "CREATE INDEX IF NOT EXISTS `index_chat_key_on_" + TABLE + "` ON `" + TABLE
                                     + "` (`chat_key`)";
    static final String LOAD_SQL = "SELECT `chat_key`, `message_id`, `kind`, `actor`, `emoji`, `message_ms` FROM `"
                                   + TABLE + "` ORDER BY `id`";
    static final String INSERT_SQL = "INSERT OR REPLACE INTO `" + TABLE
                                     + "` (`chat_key`, `message_id`, `kind`, `actor`, `emoji`, `message_ms`)"
                                     + " VALUES (?, ?, ?, ?, ?, ?)";
    static final String DELETE_SQL = "DELETE FROM `" + TABLE
                                     + "` WHERE `chat_key` = ? AND `message_id` = ? AND `kind` = ? AND `actor` = ?";
    static final String DELETE_CHAT_SQL = "DELETE FROM `" + TABLE + "` WHERE `chat_key` = ?";
    static final String DELETE_ALL_SQL = "DELETE FROM `" + TABLE + "`";
    /** The marks whose message is gone (by a way that did not tell the book): a look-up by id for each mark. */
    static final String[] PRUNE_SQL = {
            "DELETE FROM `" + TABLE + "` WHERE `chat_key` LIKE 'g:%' AND NOT EXISTS"
            + " (SELECT 1 FROM `GroupMessage` WHERE `GroupMessage`.`id` = `" + TABLE + "`.`message_id`)",
            "DELETE FROM `" + TABLE + "` WHERE `chat_key` LIKE 'f:%' AND NOT EXISTS"
            + " (SELECT 1 FROM `Message` WHERE `Message`.`id` = `" + TABLE + "`.`message_id`)"};

    /** One mark as the database keeps it. */
    static final class Kept
    {
        final String chat;
        final ChatBadges.Mark mark;

        Kept(final String chat, final ChatBadges.Mark mark)
        {
            this.chat = chat;
            this.mark = mark;
        }
    }

    /** Where the marks are kept. */
    interface Store
    {
        /** The marks whose message is gone go, then every mark, the oldest first. */
        List<Kept> load();

        void write(String chat, List<ChatBadges.Mark> gone, List<ChatBadges.Mark> added);

        void clearChat(String chat);

        void clearAll();
    }

    /** Hears which chat's marks changed, on the main thread. */
    interface Listener
    {
        void onChatBadgesChanged(String chat);
    }

    /** Our key in a group, as toxcore has it now; null when not known. A test puts its own. */
    interface SelfKeys
    {
        @Nullable
        String ofGroup(String groupIdentifier);
    }

    /** Whether this device blocks a key (AirBlockList). A test puts its own. */
    interface Blocked
    {
        boolean is(@Nullable String publicKey);
    }

    private static final Object SHARED_LOCK = new Object();
    private static ChatBadgeBook shared = null;
    /** The database the shared book was read from: another profile opens another one, and the book goes. */
    private static Object sharedSource = null;
    private static Store testStore = null;
    static SelfKeys selfKeys = groupIdentifier -> {
        try
        {
            return HelperGroup.resolve_group_self_pubkey(HelperGroup.tox_group_by_groupid__wrapper(groupIdentifier));
        }
        catch (Throwable ignored)
        {
            return null;
        }
    };
    /**
     * KHANDAQ (parity GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 2): a member whose messages are hidden here
     * brings no mark either, as a blocked key (rules 2.1.5 and 2.2.3).
     */
    static final Blocked BLOCKED_OR_HIDDEN = key -> AirBlockList.isBlocked(key) || GroupHiddenMembers.isHiddenKey(key);
    static Blocked blocked = BLOCKED_OR_HIDDEN;
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static boolean blocksHeard = false;

    private final Store store;
    private final Executor writer;
    private final Map<String, ChatBadges> chats = new HashMap<>();
    /**
     * KHANDAQ (GRP-16): the order the marks came in, over every chat (a mark's chat and key, as byKey keys it): the
     * marks of the places of a group, read together for its row and its feed, keep it ({@link #placesTogether}).
     */
    private final Map<String, Long> stamps = new HashMap<>();
    private long stamped = 0L;
    private boolean loaded = false;

    ChatBadgeBook(final Store store, final Executor writer)
    {
        this.store = store;
        this.writer = writer;
    }

    // ---- the book of the open profile ----

    /** The book of the profile open now; null while no database is open. */
    @Nullable
    static ChatBadgeBook get()
    {
        synchronized (SHARED_LOCK)
        {
            if (testStore != null)
            {
                if (shared == null)
                {
                    shared = new ChatBadgeBook(testStore, Runnable::run);
                }
                return shared;
            }
            final Object source = TrifaToxService.orma;
            if (source == null)
            {
                return null;
            }
            if (shared == null || sharedSource != source)
            {
                shared = new ChatBadgeBook(new DatabaseStore(), Executors.newSingleThreadExecutor());
                sharedSource = source;
                if (!blocksHeard)
                {
                    // A key blocked from any screen takes what it brought (rule 2.1.5).
                    blocksHeard = true;
                    AirBlockList.addListener(ChatBadgeBook::blockListChanged);
                }
            }
            return shared;
        }
    }

    /** A test keeps its marks in {@code store}, written at once; null goes back to the database. */
    static void useStoreForTest(@Nullable final Store store)
    {
        synchronized (SHARED_LOCK)
        {
            testStore = store;
            shared = null;
            sharedSource = null;
        }
    }

    static void addListener(final Listener listener)
    {
        LISTENERS.addIfAbsent(listener);
    }

    static void removeListener(final Listener listener)
    {
        LISTENERS.remove(listener);
    }

    /**
     * What the row of the chat with this id of the list shows; none for a chat without marks. Memory only. KHANDAQ
     * (GRP-16, docs/DESIGN-group-topics.md §5): the row of a group shows the marks of every place of it together.
     */
    static ChatBadges.Summary summaryOf(@Nullable final String entryId)
    {
        final ChatBadgeBook book = get();
        if (book == null || entryId == null)
        {
            return ChatBadges.Summary.NONE;
        }
        final String chat = chatOfEntry(entryId);
        return book.summary(isGroupChat(chat) ? everyPlaceOf(chat) : chat);
    }

    /** The chat of a row of the list, by its id, as the book keys it. */
    static String chatOfEntry(final String entryId)
    {
        if (entryId.startsWith(AirRepository.FRIEND_PREFIX))
        {
            return friendChat(entryId.substring(AirRepository.FRIEND_PREFIX.length()));
        }
        if (entryId.startsWith(AirRepository.GROUP_PREFIX))
        {
            return groupChat(entryId.substring(AirRepository.GROUP_PREFIX.length()));
        }
        return entryId;
    }

    static String friendChat(@Nullable final String publicKey)
    {
        return AirRepository.FRIEND_PREFIX + (publicKey == null ? "" : publicKey.trim().toUpperCase(Locale.ROOT));
    }

    static String groupChat(@Nullable final String groupIdentifier)
    {
        return AirRepository.GROUP_PREFIX
               + (groupIdentifier == null ? "" : groupIdentifier.trim().toLowerCase(Locale.ROOT));
    }

    /** The key a message is kept under in its chat: its row id. */
    static String entryOf(final long rowId)
    {
        return Long.toString(rowId);
    }

    // ---- the places of a group (KHANDAQ, GRP-16, docs/DESIGN-group-topics.md §5 and 12.15) ----

    /**
     * What stands after a group's chat in the chat of all its places together (ForumTopicPlace.viewId of its feed): its
     * row in the list and its feed read them so; no mark is kept under it.
     */
    static final String EVERY_PLACE = ForumTopicPlace.SEPARATOR + ForumTopicPlace.EVERY_TOPIC;

    /**
     * The chat the marks of a message of a group are kept by: the place it stands in, a topic's own (the group's chat,
     * '#' and the topic's id), or the group's for General as before.
     */
    static String groupChatOf(final GroupMessage gm)
    {
        return groupChat(ForumTopicPlace.chatIdOfRow(gm));
    }

    /** Whether {@code chat} is a group's chat itself: General's and that of a group without topics. */
    static boolean isGroupChat(@Nullable final String chat)
    {
        return (chat != null) && chat.startsWith(AirRepository.GROUP_PREFIX)
               && (chat.indexOf(ForumTopicPlace.SEPARATOR) < 0);
    }

    /** The chat of all the places of the group of {@code chat} together. */
    static String everyPlaceOf(final String chat)
    {
        return groupOf(chat) + EVERY_PLACE;
    }

    /** The group's chat of a place's chat, or of the chat of all its places; any other chat is its own. */
    static String groupOf(final String chat)
    {
        final int at = chat.indexOf(ForumTopicPlace.SEPARATOR);
        return (chat.startsWith(AirRepository.GROUP_PREFIX) && (at >= 0)) ? chat.substring(0, at) : chat;
    }

    private static boolean isEveryPlace(final String chat)
    {
        return chat.startsWith(AirRepository.GROUP_PREFIX) && chat.endsWith(EVERY_PLACE);
    }

    // ---- the hooks of the app ----

    /**
     * A person's reaction to a message between the two of us changed what the message shows (it is no copy of one it
     * held): {@code emoji} for an add, null for one taken back (rule 2.1).
     */
    static void friendReactionChanged(@Nullable final Message m, @Nullable final String actor,
                                      @Nullable final String emoji)
    {
        final ChatBadgeBook book = get();
        if (book == null || m == null || actor == null)
        {
            return;
        }
        book.reactionChanged(friendChat(m.tox_friendpubkey), m.id, m.sent_timestamp, m.direction == 1, actor,
                             blocked.is(actor), emoji);
    }

    /** The same in a group: {@code ours}, a message we sent or one under our key in the group. */
    static void groupReactionChanged(@Nullable final GroupMessage gm, final boolean ours, @Nullable final String actor,
                                     @Nullable final String emoji)
    {
        final ChatBadgeBook book = get();
        if (book == null || gm == null || actor == null)
        {
            return;
        }
        // KHANDAQ (GRP-16): kept by the place the message stands in.
        book.reactionChanged(groupChatOf(gm), gm.id, gm.sent_timestamp, ours, actor, blocked.is(actor), emoji);
    }

    /** A message of a group was stored at {@code rowId}, by whatever way it came (live, a relay, the history sync). */
    static void groupMessageStored(@Nullable final GroupMessage m, final long rowId)
    {
        final ChatBadgeBook book = get();
        if (book == null || m == null || rowId < 0)
        {
            return;
        }
        if (m.direction == 1 || m.private_message == 1)
        {
            // Ours, or private to us: never a mention (rule 2.2.3); our keys in the group are not asked for.
            return;
        }
        if (mentionsUs(m, ourKeysIn(m.group_identifier)))
        {
            // KHANDAQ (GRP-16): kept by the place the message stands in (its place is known as it is stored).
            book.addMention(groupChatOf(m), rowId, m.sent_timestamp, m.tox_group_peer_pubkey);
        }
    }

    /** The words of a message of a group were edited by its author (rule 2.2.5). */
    static void groupMessageEdited(@Nullable final GroupMessage m)
    {
        final ChatBadgeBook book = get();
        if (book == null || m == null)
        {
            return;
        }
        final String chat = groupChatOf(m);
        final String entry = entryOf(m.id);
        // Unseen: still new here, as the chat list counts it; a message that came while its chat was open is taken
        // as seen (the edit does not know whether it was on the screen).
        switch (ChatBadges.mentionAfterEdit(book.holdsMention(chat, entry), m.is_new,
                                            mentionsUs(m, ourKeysIn(m.group_identifier))))
        {
            case ADD:
                book.addMention(chat, m.id, m.sent_timestamp, m.tox_group_peer_pubkey);
                break;
            case DROP:
                book.dropMention(chat, entry);
                break;
            case NONE:
            default:
                break;
        }
    }

    /** A message between two people went, for us or for everyone. */
    static void friendMessageGone(@Nullable final String publicKey, final long rowId)
    {
        final ChatBadgeBook book = get();
        if (book != null && publicKey != null)
        {
            book.drop(friendChat(publicKey), entryOf(rowId));
        }
    }

    /** A message of a group went, for us or for everyone: from whichever place of the group it stood in. */
    static void groupMessageGone(@Nullable final String groupIdentifier, final long rowId)
    {
        final ChatBadgeBook book = get();
        if (book != null && groupIdentifier != null)
        {
            book.drop(everyPlaceOf(groupChat(groupIdentifier)), entryOf(rowId));
        }
    }

    /** The messages of a chat went: its history cleared, the chat deleted, the group left. */
    static void chatGone(@Nullable final String chat)
    {
        final ChatBadgeBook book = get();
        if (book != null && chat != null)
        {
            book.clear(chat);
        }
    }

    /** Every message went: a profile was imported over this one. */
    static void everythingGone()
    {
        final ChatBadgeBook book = get();
        if (book != null)
        {
            book.clearAll();
        }
    }

    /** These keys are blocked now: what they brought goes (rule 2.1.5). */
    static void keysBlocked(final Collection<String> keys)
    {
        final ChatBadgeBook book = get();
        if (book == null)
        {
            return;
        }
        for (final String key : keys)
        {
            book.dropActor(key);
        }
    }

    private static void blockListChanged()
    {
        final List<String> keys = new ArrayList<>();
        for (final AirBlockList.Entry entry : AirBlockList.snapshot())
        {
            keys.add(entry.publicKey);
        }
        keysBlocked(keys);
    }

    /**
     * KHANDAQ (parity GRP-15, docs/DESIGN-chatlist-badges.md 2.2 rule 1): our keys in a group, in upper case and each
     * once: the one toxcore gives now and those this profile had there before a rejoin, as OwnGroupKeys keeps them (the
     * one we have now is among them). NGC gives a new key at every join, and the history sync hands the texts of before
     * over again. iOS counts the same keys (chatBadgeOurKeysInChat: of objcTox).
     */
    static Set<String> ourKeysIn(@Nullable final String groupIdentifier)
    {
        final Set<String> keys = new LinkedHashSet<>();
        final String now = selfKeys.ofGroup(groupIdentifier);
        if (now != null && !now.trim().isEmpty())
        {
            keys.add(now.trim().toUpperCase(Locale.ROOT));
        }
        for (final String kept : OwnGroupKeys.keysOf(groupIdentifier))
        {
            keys.add(kept.toUpperCase(Locale.ROOT));
        }
        return keys;
    }

    /**
     * Whether a message of a group is an unread mention of us as it comes, {@code ourKeys} our keys in its group
     * ({@link #ourKeysIn}): a message under any of them is ours, one that lists any of them or replies to a message
     * under any of them names us.
     */
    static boolean mentionsUs(final GroupMessage m, final Collection<String> ourKeys)
    {
        final ChatBadges.MentionFacts facts = new ChatBadges.MentionFacts();
        facts.group = true;
        facts.ours = (m.direction == 1) || ChatBadges.isOneOf(m.tox_group_peer_pubkey, ourKeys);
        facts.isPrivate = m.private_message == 1;
        facts.authorBlocked = blocked.is(m.tox_group_peer_pubkey);
        facts.keyListed = ChatBadges.keyListed(m.text, ourKeys);
        facts.repliesToUs = MessageReplyHelper.repliesToOneOf(m.text, ourKeys);
        return ChatBadges.mentionsUs(facts);
    }

    // ---- the book ----

    /** What the row of {@code chat} shows. Memory only, after the first load. */
    synchronized ChatBadges.Summary summary(final String chat)
    {
        ensureLoaded();
        final ChatBadges badges = isEveryPlace(chat) ? placesTogether(chat) : chats.get(chat);
        return badges == null ? ChatBadges.Summary.NONE : badges.summary();
    }

    synchronized boolean holds(final String chat, final String entry)
    {
        ensureLoaded();
        final ChatBadges badges = isEveryPlace(chat) ? placesTogether(chat) : chats.get(chat);
        return badges != null && badges.holds(entry);
    }

    synchronized boolean holdsMention(final String chat, final String entry)
    {
        ensureLoaded();
        final ChatBadges badges = isEveryPlace(chat) ? placesTogether(chat) : chats.get(chat);
        return badges != null && badges.holdsMention(entry);
    }

    /** The marks of {@code chat}, the oldest first. */
    synchronized List<ChatBadges.Mark> marks(final String chat)
    {
        ensureLoaded();
        final ChatBadges badges = isEveryPlace(chat) ? placesTogether(chat) : chats.get(chat);
        return badges == null ? new ArrayList<>() : new ArrayList<>(badges.marks());
    }

    /**
     * KHANDAQ (GRP-16): the chats of the places of the group of {@code chat} that hold marks: General's (the group's)
     * and its topics'. Under the lock.
     */
    private List<String> placesOf(final String chat)
    {
        final String group = groupOf(chat);
        final List<String> places = new ArrayList<>();
        for (final String held : chats.keySet())
        {
            if (held.equals(group) || held.startsWith(group + ForumTopicPlace.SEPARATOR))
            {
                places.add(held);
            }
        }
        return places;
    }

    /**
     * KHANDAQ (GRP-16): the marks of every place of a group as one chat's, in the order they came; the group's own
     * when no topic of it holds one; null for none. Under the lock.
     */
    @Nullable
    private ChatBadges placesTogether(final String chat)
    {
        final List<String> places = placesOf(chat);
        if (places.size() <= 1)
        {
            return places.isEmpty() ? null : chats.get(places.get(0));
        }
        final List<Object[]> stamped_marks = new ArrayList<>();
        for (final String place : places)
        {
            for (final ChatBadges.Mark mark : chats.get(place).marks())
            {
                final Long stamp = stamps.get(stampKey(place, mark));
                stamped_marks.add(new Object[]{(stamp == null) ? 0L : stamp, mark});
            }
        }
        java.util.Collections.sort(stamped_marks, (a, b) -> Long.compare((Long) a[0], (Long) b[0]));
        final List<ChatBadges.Mark> marks = new ArrayList<>(stamped_marks.size());
        for (final Object[] one : stamped_marks)
        {
            marks.add((ChatBadges.Mark) one[1]);
        }
        return new ChatBadges(marks);
    }

    /** KHANDAQ (GRP-16): the chats a change of {@code chat} is made in: each place of a group for all of them. */
    private synchronized List<String> chatsOf(final String chat)
    {
        if (!isEveryPlace(chat))
        {
            return java.util.Collections.singletonList(chat);
        }
        ensureLoaded();
        return placesOf(chat);
    }

    private static String stampKey(final String chat, final ChatBadges.Mark mark)
    {
        return chat + "\n" + mark.kind.code + "|" + mark.entry + "|" + mark.actor;
    }

    void reactionChanged(final String chat, final long rowId, final long messageMs, final boolean ours,
                         final String actor, final boolean blocked, @Nullable final String emoji)
    {
        final String who = actor.trim().toUpperCase(Locale.ROOT);
        final boolean fromUs = isOwnKey(who);
        if (emoji != null && !emoji.isEmpty())
        {
            if (ChatBadges.reactionCounts(ours, fromUs, blocked))
            {
                change(chat, badges -> badges.setReaction(entryOf(rowId), messageMs, who, emoji));
            }
            else
            {
                // Not one that counts, as it now stands: a new reaction it was goes.
                change(chat, badges -> badges.setReaction(entryOf(rowId), messageMs, who, ""));
            }
        }
        else
        {
            change(chat, badges -> badges.setReaction(entryOf(rowId), messageMs, who, ""));
        }
    }

    void addMention(final String chat, final long rowId, final long messageMs, @Nullable final String author)
    {
        final String who = author == null ? "" : author.trim().toUpperCase(Locale.ROOT);
        change(chat, badges -> badges.addMention(entryOf(rowId), messageMs, who));
    }

    void dropMention(final String chat, final String entry)
    {
        change(chat, badges -> badges.dropMention(entry));
    }

    /** The messages at {@code entries} were seen in {@code chat}: their marks go, in one write. */
    void seen(final String chat, final Collection<String> entries)
    {
        for (final String place : chatsOf(chat))
        {
            change(place, badges -> {
                boolean any = false;
                for (final String entry : entries)
                {
                    any |= badges.seen(entry);
                }
                return any;
            });
        }
    }

    void drop(final String chat, final String entry)
    {
        for (final String place : chatsOf(chat))
        {
            change(place, badges -> badges.drop(entry));
        }
    }

    /** Mark all as read of a jump button: the marks of that kind go from {@code chat}. */
    void clear(final String chat, final ChatBadges.Kind kind)
    {
        for (final String place : chatsOf(chat))
        {
            change(place, badges -> badges.clear(kind));
        }
    }

    /**
     * Every mark of {@code chat} goes. KHANDAQ (GRP-16): a group's chat takes those of its topics with it (its history
     * cleared, the group deleted, left).
     */
    void clear(final String chat)
    {
        final List<String> had = new ArrayList<>();
        synchronized (this)
        {
            ensureLoaded();
            final List<String> gone = new ArrayList<>();
            if (isGroupChat(chat) || isEveryPlace(chat))
            {
                gone.add(groupOf(chat));
                for (final String held : placesOf(chat))
                {
                    if (!gone.contains(held))
                    {
                        gone.add(held);
                    }
                }
            }
            else
            {
                gone.add(chat);
            }
            for (final String one : gone)
            {
                final ChatBadges badges = chats.remove(one);
                if (badges != null && !badges.marks().isEmpty())
                {
                    had.add(one);
                }
                unstamp(one);
                writer.execute(() -> store.clearChat(one));
            }
        }
        for (final String one : had)
        {
            changed(one);
        }
    }

    void clearAll()
    {
        final Set<String> had;
        synchronized (this)
        {
            ensureLoaded();
            had = new HashSet<>(chats.keySet());
            chats.clear();
            stamps.clear();
            writer.execute(store::clearAll);
        }
        for (final String chat : had)
        {
            changed(chat);
        }
    }

    void dropActor(@Nullable final String actor)
    {
        if (actor == null || actor.trim().isEmpty())
        {
            return;
        }
        final List<String> touched;
        synchronized (this)
        {
            ensureLoaded();
            touched = new ArrayList<>(chats.keySet());
        }
        for (final String chat : touched)
        {
            change(chat, badges -> badges.dropActor(actor.trim()));
        }
    }

    private interface Change
    {
        boolean apply(ChatBadges badges);
    }

    /** Changes the marks of {@code chat}; what changed is written in order and told. */
    private void change(final String chat, final Change what)
    {
        synchronized (this)
        {
            ensureLoaded();
            ChatBadges badges = chats.get(chat);
            final boolean fresh = badges == null;
            if (fresh)
            {
                badges = new ChatBadges();
            }
            final Map<String, ChatBadges.Mark> before = byKey(badges.marks());
            if (!what.apply(badges))
            {
                return;
            }
            if (badges.marks().isEmpty())
            {
                chats.remove(chat);
            }
            else if (fresh)
            {
                chats.put(chat, badges);
            }
            final Map<String, ChatBadges.Mark> after = byKey(badges.marks());
            final List<ChatBadges.Mark> gone = new ArrayList<>();
            final List<ChatBadges.Mark> added = new ArrayList<>();
            for (final Map.Entry<String, ChatBadges.Mark> one : before.entrySet())
            {
                if (!one.getValue().equals(after.get(one.getKey())))
                {
                    gone.add(one.getValue());
                    stamps.remove(stampKey(chat, one.getValue()));
                }
            }
            for (final Map.Entry<String, ChatBadges.Mark> one : after.entrySet())
            {
                if (!one.getValue().equals(before.get(one.getKey())))
                {
                    added.add(one.getValue());
                    stamps.put(stampKey(chat, one.getValue()), ++stamped);
                }
            }
            writer.execute(() -> store.write(chat, gone, added));
        }
        changed(chat);
    }

    private static Map<String, ChatBadges.Mark> byKey(final List<ChatBadges.Mark> marks)
    {
        final Map<String, ChatBadges.Mark> keyed = new LinkedHashMap<>();
        for (final ChatBadges.Mark mark : marks)
        {
            keyed.put(mark.kind.code + "|" + mark.entry + "|" + mark.actor, mark);
        }
        return keyed;
    }

    private void ensureLoaded()
    {
        if (loaded)
        {
            return;
        }
        loaded = true;
        final Map<String, List<ChatBadges.Mark>> byChat = new LinkedHashMap<>();
        for (final Kept kept : store.load())
        {
            List<ChatBadges.Mark> marks = byChat.get(kept.chat);
            if (marks == null)
            {
                marks = new ArrayList<>();
                byChat.put(kept.chat, marks);
            }
            marks.add(kept.mark);
            // KHANDAQ (GRP-16): the order of the table is the order they came in, over every chat.
            stamps.put(stampKey(kept.chat, kept.mark), ++stamped);
        }
        for (final Map.Entry<String, List<ChatBadges.Mark>> one : byChat.entrySet())
        {
            final ChatBadges badges = new ChatBadges(one.getValue());
            if (!badges.marks().isEmpty())
            {
                chats.put(one.getKey(), badges);
            }
        }
    }

    private static boolean isOwnKey(final String key)
    {
        try
        {
            return HelperFriend.is_own_public_key(key);
        }
        catch (Throwable ignored)
        {
            return false;
        }
    }

    /** KHANDAQ (GRP-16): the stamps of a chat's marks go with them. Under the lock. */
    private void unstamp(final String chat)
    {
        final String prefix = chat + "\n";
        for (final java.util.Iterator<String> it = stamps.keySet().iterator(); it.hasNext(); )
        {
            if (it.next().startsWith(prefix))
            {
                it.remove();
            }
        }
    }

    private static void changed(final String chat)
    {
        AirRepository.requestRefresh();
        if (LISTENERS.isEmpty())
        {
            return;
        }
        // KHANDAQ (GRP-16): a place of a group changed all its places together too (its feed).
        final String every = (chat.startsWith(AirRepository.GROUP_PREFIX) && !isEveryPlace(chat)) ? everyPlaceOf(chat)
                                                                                                 : null;
        final Runnable tell = () -> {
            for (final Listener listener : LISTENERS)
            {
                listener.onChatBadgesChanged(chat);
                if (every != null)
                {
                    listener.onChatBadgesChanged(every);
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper())
        {
            tell.run();
        }
        else
        {
            new Handler(Looper.getMainLooper()).post(tell);
        }
    }

    /** The marks in the app's database, through statements with their values bound. */
    static final class DatabaseStore implements Store
    {
        @Override
        public List<Kept> load()
        {
            final List<Kept> kept = new ArrayList<>();
            for (final String prune : PRUNE_SQL)
            {
                OrmaDatabase.run_update_with_args(prune);
            }
            for (final Object[] row : OrmaDatabase.run_query_rows_with_args(LOAD_SQL, 6))
            {
                final Kept one = keptOf(row);
                if (one != null)
                {
                    kept.add(one);
                }
            }
            return kept;
        }

        @Override
        public void write(final String chat, final List<ChatBadges.Mark> gone, final List<ChatBadges.Mark> added)
        {
            for (final ChatBadges.Mark mark : gone)
            {
                OrmaDatabase.run_update_with_args(DELETE_SQL, deleteArgs(chat, mark));
            }
            for (final ChatBadges.Mark mark : added)
            {
                OrmaDatabase.run_update_with_args(INSERT_SQL, insertArgs(chat, mark));
            }
        }

        @Override
        public void clearChat(final String chat)
        {
            OrmaDatabase.run_update_with_args(DELETE_CHAT_SQL, chat);
        }

        @Override
        public void clearAll()
        {
            OrmaDatabase.run_update_with_args(DELETE_ALL_SQL);
        }
    }

    static Object[] insertArgs(final String chat, final ChatBadges.Mark mark)
    {
        return new Object[]{chat, parseId(mark.entry), (long) mark.kind.code, mark.actor, mark.emoji, mark.messageMs};
    }

    static Object[] deleteArgs(final String chat, final ChatBadges.Mark mark)
    {
        return new Object[]{chat, parseId(mark.entry), (long) mark.kind.code, mark.actor};
    }

    /** A row of {@link #LOAD_SQL}; null for one this version does not read. */
    @Nullable
    static Kept keptOf(@NonNull final Object[] row)
    {
        try
        {
            final ChatBadges.Kind kind = ChatBadges.Kind.of(((Number) row[2]).intValue());
            if (kind == null || row[0] == null)
            {
                return null;
            }
            return new Kept(row[0].toString(),
                            new ChatBadges.Mark(kind, entryOf(((Number) row[1]).longValue()),
                                                ((Number) row[5]).longValue(),
                                                row[3] == null ? "" : row[3].toString(),
                                                row[4] == null ? "" : row[4].toString()));
        }
        catch (Exception e)
        {
            Log.i(TAG, "keptOf:EE:" + e.getMessage());
            return null;
        }
    }

    private static long parseId(final String entry)
    {
        try
        {
            return Long.parseLong(entry);
        }
        catch (NumberFormatException e)
        {
            return -1L;
        }
    }
}
