package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Consumer;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.HelperGeneric.del_g_opts;
import static com.zoffcc.applications.trifa.HelperGeneric.normalize_chat_input_text;
import static com.zoffcc.applications.trifa.HelperGeneric.set_g_opts;

final class ChatDraftHelper
{
    private static final String TAG = "trifa.ChatDraftHelper";
    private static final String DRAFT_KEY_FRIEND_PREFIX = "draft_f_";
    private static final String DRAFT_KEY_GROUP_PREFIX = "draft_g_";
    // KHANDAQ (inbox #99): the message the draft of a chat answers, kept beside its words.
    private static final String DRAFT_REPLY_KEY_FRIEND_PREFIX = "draft_reply_f_";
    private static final String DRAFT_REPLY_KEY_GROUP_PREFIX = "draft_reply_g_";
    /** Every key above, as sorm's LIKE takes it (ESCAPE '\'): its "_" is no wildcard. */
    private static final String DRAFT_KEYS_LIKE = "draft\\_%";

    /**
     * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out"): how long a chat's open waits on the main thread
     * for its draft at most, when the draft is not in memory yet and is read on {@link #WRITER}.
     */
    static final long FIRST_DRAFT_WAIT_MS = 100L;

    /**
     * KHANDAQ (ANR, 16.12.2026): the drafts of the open profile are kept in memory. A chat's open read its draft and
     * the reply it answers on the main thread (g_opts, twice), and its leave wrote both there (an INSERT or a DELETE
     * each, also for a field left empty); the database's one connection made each of them wait for any long write.
     * They are read once on WRITER now (read_all, from the profile's start), a change is kept here at once and written
     * on WRITER, in the order made.
     *
     * <p>KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): a read of them that fails is never taken for no draft: nothing is kept
     * for it, and they are read again as SettingRead tells, a chat opened meanwhile getting its draft once they read
     * (after_read). A change of a key whose stored value is not known yet waits for the read and is written then, a
     * stored value it goes over set aside first, for nobody saw it (HelperGeneric.set_g_opts_aside); an empty leave or
     * a clear leaves a draft that does not read as it is.
     */
    private static final Object LOCK = new Object();
    /** A draft's key to its value, "" for a key known to have none; of the database in {@link #source}. */
    private static final HashMap<String, String> kept = new HashMap<>();
    /** The database {@link #kept} is of: another profile opens another one, and what was kept goes. */
    private static Object source = null;
    /** Every draft of {@link #source} is in {@link #kept}: a key it does not have has none. */
    private static boolean all_read = false;
    /**
     * The chats that opened before their draft was read, each with the open that waits (the last one, the screen made
     * again): a leave with nothing of their own keeps what is stored.
     */
    private static final HashMap<String, Waiting> waiting = new HashMap<>();
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the changes of keys whose stored value is not known yet, the last one of
     * each with its value ("" to remove it); written once the drafts read (write_held), a stored value they go over set
     * aside first.
     */
    private static final LinkedHashMap<String, String> held = new LinkedHashMap<>();
    /** KHANDAQ (SYS-08): keys cleared before their stored value was known; none once a read of the drafts failed. */
    private static final HashSet<String> clearing = new HashSet<>();
    /** KHANDAQ (SYS-08): what the read of the drafts found under a key of held or clearing, "" for none. */
    private static final HashMap<String, String> over = new HashMap<>();
    /** KHANDAQ (SYS-08): the chats whose words went over a draft they never showed: their reply goes aside too. */
    private static final HashSet<String> unseen_words = new HashSet<>();
    /** KHANDAQ (SYS-08): a read of the drafts of {@link #source} failed, and they have not all read since. */
    private static boolean read_failed = false;
    /** One writer: the changes land in the order they were made, and a read on it comes after those made before. */
    static final ScheduledExecutorService WRITER = Executors.newSingleThreadScheduledExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "kq-drafts");
        thread.setDaemon(true);
        return thread;
    });
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the lock of the reads of the drafts (READ), which may fail. Taken before
     * LOCK and never in it: no read is made under LOCK.
     */
    private static final Object READS = new Object();
    private static final SettingRead READ = new SettingRead(DRAFT_KEYS_LIKE, TAG, READS, () -> WRITER,
                                                            ChatDraftHelper::read_again);
    /** Made at the first open that waits: a unit test without Android loads this class too. */
    private static Handler main = null;

    private ChatDraftHelper()
    {
    }

    /** A chat's open that waits for its draft: the key of its reply, and what takes the draft once it is read. */
    private static final class Waiting
    {
        final String replyKey;
        final Consumer<Draft> late;

        Waiting(final String replyKey, final Consumer<Draft> late)
        {
            this.replyKey = replyKey;
            this.late = late;
        }
    }

    /** A chat's draft as its screen takes it back: the words and the reply they answer, each null for none. */
    static final class Draft
    {
        static final Draft NONE = new Draft(null, null);

        @Nullable
        final String text;
        @Nullable
        final MessageReplyHelper.ReplyMeta reply;

        Draft(@Nullable final String text, @Nullable final MessageReplyHelper.ReplyMeta reply)
        {
            this.text = text;
            this.reply = reply;
        }
    }

    /**
     * KHANDAQ (ANR, 16.12.2026): a chat's draft for its screen's open, on the main thread, which asks the database
     * nothing for it. Kept in memory, it is given at once; else it is read on WRITER, and the main thread waits
     * FIRST_DRAFT_WAIT_MS for it at most. Null when the read ends later: {@code late} gets the draft on the main thread
     * once it is read, unless the chat was left with words or a reply of its own, or its draft cleared, before.
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): so too while the drafts do not read, until they read.
     */
    @Nullable
    static Draft open_friend(final String friend_pubkey, final Consumer<Draft> late)
    {
        return open(draft_key_for_friend(friend_pubkey), reply_key_for_friend(friend_pubkey), late);
    }

    @Nullable
    static Draft open_group(final String group_identifier, final Consumer<Draft> late)
    {
        return open(draft_key_for_group(group_identifier), reply_key_for_group(group_identifier), late);
    }

    /** KHANDAQ (ANR, 16.12.2026): reads the open profile's drafts into memory on WRITER, before a chat opens. */
    static void read_all_later()
    {
        WRITER.execute(() -> read_and_write(false));
    }

    /**
     * KHANDAQ (inbox #99): the message the draft of a chat answers is kept with the draft and comes back with it.
     * Only the words were kept: a reply begun and left came back as bare text, and went out as a message of its own.
     * Null removes it: no reply is pending, or the one that was went out or was cancelled.
     */
    static void save_friend_reply(final String friend_pubkey, @Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        save_reply(reply_key_for_friend(friend_pubkey), draft_key_for_friend(friend_pubkey), reply);
    }

    static void save_group_reply(final String group_identifier, @Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        save_reply(reply_key_for_group(group_identifier), draft_key_for_group(group_identifier), reply);
    }

    @Nullable
    static MessageReplyHelper.ReplyMeta load_friend_reply(final String friend_pubkey)
    {
        return load_reply(reply_key_for_friend(friend_pubkey));
    }

    @Nullable
    static MessageReplyHelper.ReplyMeta load_group_reply(final String group_identifier)
    {
        return load_reply(reply_key_for_group(group_identifier));
    }

    /**
     * KHANDAQ (inbox #99): a reply as the draft keeps it: every field the bar over the field and the reply header
     * read. Null for none, and for one with no words to quote, which the bar never holds.
     */
    @Nullable
    static String encode_reply(@Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        if ((reply == null) || !has_quote(reply.previewText))
        {
            return null;
        }
        try
        {
            final JSONObject kept = new JSONObject();
            kept.put("id", reply.localMessageId);
            kept.put("tail", (reply.senderPubkeyTail == null) ? "" : reply.senderPubkeyTail);
            kept.put("ts", reply.sortTimestampMs);
            kept.put("name", (reply.senderName == null) ? "" : reply.senderName);
            kept.put("preview", reply.previewText);
            if (reply.localSenderName != null)
            {
                kept.put("self", reply.localSenderName);
            }
            // KHANDAQ (GRP-16, rule 53): the topic of the message it answers; none for General.
            if (ForumTopicRules.isTopicId(reply.forumTopic))
            {
                kept.put("topic", reply.forumTopic);
            }
            return kept.toString();
        }
        catch (JSONException e)
        {
            return null;
        }
    }

    /**
     * KHANDAQ (inbox #99): the reply encode_reply kept; null for none, and for a value that is not one. One that a
     * version up to 0.2.98 kept with a word in place of a name names nobody (inbox #115): its tail may be of an author
     * nobody confirmed, and stays only in a reply to a message of ours.
     */
    @Nullable
    static MessageReplyHelper.ReplyMeta decode_reply(@Nullable final String kept)
    {
        if (TextUtils.isEmpty(kept))
        {
            return null;
        }
        try
        {
            final JSONObject value = new JSONObject(kept);
            final MessageReplyHelper.ReplyMeta reply = new MessageReplyHelper.ReplyMeta();
            reply.localMessageId = value.getLong("id");
            reply.senderPubkeyTail = value.getString("tail");
            reply.sortTimestampMs = value.getLong("ts");
            final String name = value.getString("name");
            reply.senderName = ReplyHeads.carried(name);
            reply.previewText = value.getString("preview");
            reply.localSenderName = value.has("self") ? value.getString("self") : null;
            // KHANDAQ (GRP-16, rule 53): a draft kept before this version, of General, names none.
            final String topic = value.has("topic") ? value.getString("topic") : null;
            reply.forumTopic = ForumTopicRules.isTopicId(topic) ? topic : null;
            if (ReplyHeads.isUnknownWord(name) && !ChatReplyPreviewController.barRepliesToSelf(reply))
            {
                reply.senderPubkeyTail = "";
            }
            return has_quote(reply.previewText) ? reply : null;
        }
        catch (JSONException e)
        {
            return null;
        }
    }

    static void save_friend_draft(final String friend_pubkey, final String text)
    {
        save_draft(draft_key_for_friend(friend_pubkey), text);
    }

    static void save_group_draft(final String group_identifier, final String text)
    {
        save_draft(draft_key_for_group(group_identifier), text);
    }

    static String load_friend_draft(final String friend_pubkey)
    {
        return load_draft(draft_key_for_friend(friend_pubkey));
    }

    static String load_group_draft(final String group_identifier)
    {
        return load_draft(draft_key_for_group(group_identifier));
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): a chat's draft for a backup, read now when it is not in memory; throws
     * while it does not read, so that no backup goes without it.
     */
    static String load_friend_draft_or_fail(final String friend_pubkey) throws HelperGeneric.GOptsUnread
    {
        final String key = draft_key_for_friend(friend_pubkey);
        return (key == null) ? null : value_read(key, true);
    }

    /** KHANDAQ (SYS-08): a group's draft for a backup, as load_friend_draft_or_fail. */
    static String load_group_draft_or_fail(final String group_identifier) throws HelperGeneric.GOptsUnread
    {
        final String key = draft_key_for_group(group_identifier);
        return (key == null) ? null : value_read(key, true);
    }

    /**
     * KHANDAQ (GRP-16, docs/PROFILE-BACKUP.md 4.7): the drafts of the topics of a group for a backup, each by its
     * topic's id (16 small hex digits), the smallest id first: their words alone, the reply begun with them is not one
     * of them. Every draft is read into memory first (read_all, which keeps a change made meanwhile over the row it
     * reads), so one typed a moment ago and not written yet is among them. KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): read
     * now when they are not in memory; throws while they do not read, so that no backup goes without them.
     */
    static TreeMap<String, String> topic_drafts_of_or_fail(final String group_identifier)
            throws HelperGeneric.GOptsUnread
    {
        final TreeMap<String, String> drafts = new TreeMap<>();
        final String general = draft_key_for_group(group_identifier);
        if (general == null)
        {
            return drafts;
        }
        final OrmaDatabase db = TrifaToxService.orma;
        if (!read_all(true))
        {
            throw new HelperGeneric.GOptsUnread("the drafts did not read");
        }
        final String prefix = general + ForumTopicPlace.SEPARATOR;
        final boolean writes;
        synchronized (LOCK)
        {
            if (!all_read || (source != db) || (TrifaToxService.orma != db))
            {
                throw new HelperGeneric.GOptsUnread("the drafts did not read");
            }
            for (final Map.Entry<String, String> draft : kept.entrySet())
            {
                final String key = draft.getKey();
                final String words = real(draft.getValue());
                if ((words != null) && key.startsWith(prefix))
                {
                    final String topic = key.substring(prefix.length());
                    if (ForumTopicRules.isTopicId(topic))
                    {
                        drafts.put(topic, words);
                    }
                }
            }
            writes = !held.isEmpty() || !clearing.isEmpty();
        }
        if (writes)
        {
            // What waited for the read just made goes to the database after what WRITER has now.
            WRITER.execute(() -> write_held(db));
        }
        return drafts;
    }

    static void clear_friend_draft(final String friend_pubkey)
    {
        clear_draft(draft_key_for_friend(friend_pubkey));
        // KHANDAQ (inbox #99): and the message the draft answered.
        save_friend_reply(friend_pubkey, null);
    }

    static void clear_group_draft(final String group_identifier)
    {
        clear_draft(draft_key_for_group(group_identifier));
        // KHANDAQ (inbox #99): and the message the draft answered.
        save_group_reply(group_identifier, null);
    }

    static boolean has_friend_draft(final String friend_pubkey)
    {
        // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 6): a draft with no words is none to a list.
        return shown_draft(load_friend_draft(friend_pubkey)) != null;
    }

    static boolean has_group_draft(final String group_identifier)
    {
        return shown_draft(load_group_draft(group_identifier)) != null;
    }

    /**
     * KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 6): the draft a list of chats shows, null for none. A draft with no
     * words is none, as an empty one is, and the line shows the last message; a draft of a Hangul filler or of a
     * blank of Braille said "Draft:" and nothing more.
     */
    @Nullable
    static String shown_draft(@Nullable final String draft_text)
    {
        return (ChatListLine.words(ChatListUiHelper.plain_body(draft_text)) == null) ? null : draft_text;
    }

    static String format_draft_preview(final Context context, final String draft_text)
    {
        // KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 1 to 4): its words on one line, cut as before.
        final String words = ChatListLine.words(ChatListUiHelper.plain_body(draft_text));
        return context.getString(R.string.chat_list_preview_draft,
                                 (words == null) ? "" : ChatListUiHelper.cut_preview(words));
    }

    private static void save_draft(final String key, final String text)
    {
        if (TextUtils.isEmpty(key))
        {
            return;
        }

        final String normalized = normalize_chat_input_text(text);
        if (TextUtils.isEmpty(normalized))
        {
            // KHANDAQ (ANR, 16.12.2026): a chat left before its draft was read keeps the draft it did not show.
            if (still_waited(key))
            {
                return;
            }
            unseen_reply(key);
            write(key, null, false);
        }
        else
        {
            // Words of the chat's own: the draft read late does not come in over them. KHANDAQ (SYS-08): one the chat
            // never showed goes aside before they are written, and so does the reply left with them.
            final boolean unseen = stop_waiting(key);
            synchronized (LOCK)
            {
                if (unseen)
                {
                    unseen_words.add(key);
                }
                else
                {
                    unseen_words.remove(key);
                }
            }
            write(key, normalized, unseen);
        }
    }

    /**
     * KHANDAQ (ANR, 16.12.2026): a draft a backup brings (AndroidBackupImport), written at once on the import's own
     * thread into the database it builds. The import closes that database when it ends: a change left to WRITER could
     * find another one open, or none, and be lost.
     */
    static void restore_friend_draft(final String friend_pubkey, final String text)
    {
        restore_draft(draft_key_for_friend(friend_pubkey), text);
    }

    static void restore_group_draft(final String group_identifier, final String text)
    {
        restore_draft(draft_key_for_group(group_identifier), text);
    }

    /**
     * KHANDAQ (GRP-16, docs/PROFILE-BACKUP.md 4.7): the draft of a topic a backup brings, written as General's is,
     * under the key its topic's screen opens (ForumTopicPlace.chatId); nothing for a value that names no topic, so it
     * never reaches General's.
     */
    static void restore_topic_draft(final String group_identifier, final String topic, final String text)
    {
        if (TextUtils.isEmpty(group_identifier) || !ForumTopicRules.isTopicId(topic))
        {
            return;
        }
        restore_draft(draft_key_for_group(ForumTopicPlace.ofTopic(topic).chatId(group_identifier)), text);
    }

    private static void restore_draft(final String key, final String text)
    {
        final String normalized = normalize_chat_input_text(text);
        if (TextUtils.isEmpty(key) || TextUtils.isEmpty(normalized))
        {
            // The database is new: there is nothing to remove.
            return;
        }
        set_g_opts(key, normalized);
    }

    private static void clear_draft(final String key)
    {
        if (TextUtils.isEmpty(key))
        {
            return;
        }
        // Cleared (sent, the contact removed): the draft read late does not come back either.
        stop_waiting(key);
        write(key, null, false);
    }

    private static String load_draft(final String key)
    {
        if (TextUtils.isEmpty(key))
        {
            return null;
        }

        return value_of(key);
    }

    private static String draft_key_for_friend(final String friend_pubkey)
    {
        if (TextUtils.isEmpty(friend_pubkey))
        {
            return null;
        }

        return DRAFT_KEY_FRIEND_PREFIX + friend_pubkey.toUpperCase();
    }

    private static String draft_key_for_group(final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return null;
        }

        return DRAFT_KEY_GROUP_PREFIX + group_identifier.toLowerCase();
    }

    private static void save_reply(final String key, final String textKey,
                                   @Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        if (TextUtils.isEmpty(key))
        {
            return;
        }

        final String encoded = encode_reply(reply);
        if (encoded == null)
        {
            // KHANDAQ (ANR, 16.12.2026): as the words (save_draft).
            if (still_waited(textKey))
            {
                return;
            }
            write(key, null, unseen_reply(textKey));
        }
        else
        {
            final boolean waited = stop_waiting(textKey);
            write(key, encoded, unseen_reply(textKey) || waited);
        }
    }

    @Nullable
    private static MessageReplyHelper.ReplyMeta load_reply(final String key)
    {
        if (TextUtils.isEmpty(key))
        {
            return null;
        }

        return decode_reply(value_of(key));
    }

    @Nullable
    private static Draft open(final String textKey, final String replyKey, final Consumer<Draft> late)
    {
        if (TextUtils.isEmpty(textKey))
        {
            return Draft.NONE;
        }
        final Draft known = known(textKey, replyKey);
        if (known != null)
        {
            return known;
        }
        final Waiting opened = new Waiting(replyKey, late);
        synchronized (LOCK)
        {
            waiting.put(textKey, opened);
        }
        final FirstRead<Draft> first = FirstRead.start(WRITER, () -> read_on_writer(textKey, replyKey));
        if (first.awaitInTime(FIRST_DRAFT_WAIT_MS, main_thread(), read -> {
            // KHANDAQ (SYS-08): a draft that did not read comes once the drafts read (after_read).
            if ((read != null) && took(textKey, opened))
            {
                late.accept(read);
            }
        }))
        {
            final Draft read = first.value();
            if (read == null)
            {
                // KHANDAQ (SYS-08): the drafts did not read: the chat waits for its draft, which after_read brings.
                return null;
            }
            took(textKey, opened);
            return read;
        }
        return null;
    }

    /** The draft and its reply when memory knows both, else null; none at all while no database is open. */
    @Nullable
    private static Draft known(final String textKey, final String replyKey)
    {
        final OrmaDatabase db = TrifaToxService.orma;
        if (db == null)
        {
            // As get_g_opts: nothing can be read.
            return Draft.NONE;
        }
        final String text;
        final String reply;
        synchronized (LOCK)
        {
            follow(db);
            if (!all_read && !(kept.containsKey(textKey) && kept.containsKey(replyKey)))
            {
                return null;
            }
            text = kept.get(textKey);
            reply = kept.get(replyKey);
        }
        return new Draft(real(text), decode_reply(real(reply)));
    }

    /**
     * On WRITER: the draft and its reply, all of the profile's drafts read first when they were not yet. KHANDAQ
     * (docs/KEEP-HISTORY.md, SYS-08): null while they do not read.
     */
    @Nullable
    private static Draft read_on_writer(final String textKey, final String replyKey)
    {
        if (read_and_write(true))
        {
            final Draft known = known(textKey, replyKey);
            if (known != null)
            {
                return known;
            }
        }
        // read_all could not read them: the two keys alone.
        try
        {
            return new Draft(value_read(textKey, true), decode_reply(value_read(replyKey, true)));
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            return null;
        }
    }

    /**
     * Reads every draft of the open profile into memory, once. On WRITER: the changes made before it have landed, and
     * the ones made since are newer than what it reads. KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): whether they are all
     * in memory; a read that fails keeps nothing, and one not asked for by the person ({@code now} false) waits out the
     * pause after it, with no read then. Drafts read after reads of them failed reach the chats that wait (after_read).
     */
    static boolean read_all(final boolean now)
    {
        final OrmaDatabase db = TrifaToxService.orma;
        if (db == null)
        {
            return false;
        }
        synchronized (LOCK)
        {
            follow(db);
            if (all_read)
            {
                return true;
            }
        }
        final List<TRIFADatabaseGlobalsNew> rows;
        synchronized (READS)
        {
            try
            {
                rows = READ.readRows(db, now, () -> HelperGeneric.read_g_opts_like(DRAFT_KEYS_LIKE));
            }
            catch (HelperGeneric.GOptsUnread e)
            {
                synchronized (LOCK)
                {
                    if (source == db)
                    {
                        unread_now();
                    }
                }
                return false;
            }
        }
        final boolean failed_before;
        synchronized (LOCK)
        {
            if (source != db)
            {
                return false;
            }
            if (all_read)
            {
                return true;
            }
            final HashMap<String, String> stored = new HashMap<>();
            for (final TRIFADatabaseGlobalsNew row : rows)
            {
                if ((row != null) && is_draft_key(row.key))
                {
                    final String value = (row.value == null) ? "" : row.value;
                    stored.put(row.key, value);
                    // A change kept since the read began is newer than the row.
                    kept.putIfAbsent(row.key, value);
                }
            }
            for (final String key : held.keySet())
            {
                over.put(key, stored.containsKey(key) ? stored.get(key) : "");
            }
            for (final String key : clearing)
            {
                over.put(key, stored.containsKey(key) ? stored.get(key) : "");
            }
            all_read = true;
            failed_before = read_failed;
            read_failed = false;
        }
        if (failed_before)
        {
            after_read(db);
        }
        return true;
    }

    /** On WRITER: every draft read (read_all), then what waited for it written (write_held); whether they read. */
    private static boolean read_and_write(final boolean now)
    {
        final OrmaDatabase db = TrifaToxService.orma;
        final boolean read = read_all(now);
        if (read)
        {
            write_held(db);
        }
        return read;
    }

    /**
     * KHANDAQ (SYS-08): the read SettingRead makes again by itself, on WRITER under READS: what waited for it is
     * written by a task of its own right after, with no lock held.
     */
    private static boolean read_again()
    {
        final OrmaDatabase db = TrifaToxService.orma;
        final boolean read = read_all(true);
        if (read)
        {
            WRITER.execute(() -> write_held(db));
        }
        return read;
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08), on WRITER once the drafts of {@code db} read: the changes that waited for
     * it, in the order made, a stored value they go over set aside first (HelperGeneric.set_g_opts_aside), for nobody
     * saw it; and the clears made before it, of the keys that have a value.
     */
    private static void write_held(final OrmaDatabase db)
    {
        final LinkedHashMap<String, String> changes;
        final List<String> clears;
        final HashMap<String, String> found = new HashMap<>();
        synchronized (LOCK)
        {
            if ((source != db) || !all_read || (held.isEmpty() && clearing.isEmpty()))
            {
                return;
            }
            changes = new LinkedHashMap<>(held);
            clears = new ArrayList<>(clearing);
            for (final String key : changes.keySet())
            {
                found.put(key, over.remove(key));
            }
            for (final String key : clears)
            {
                found.put(key, over.remove(key));
            }
            held.clear();
            clearing.clear();
        }
        if (TrifaToxService.orma != db)
        {
            // Another profile opened since: its database is not the one these changes were made in.
            return;
        }
        for (final Map.Entry<String, String> change : changes.entrySet())
        {
            final String key = change.getKey();
            final String value = real(change.getValue());
            final String stored = real(found.get(key));
            if (TextUtils.equals(value, stored))
            {
                continue;
            }
            if (stored != null)
            {
                HelperGeneric.set_g_opts_aside(key, stored);
            }
            if (value == null)
            {
                del_g_opts(key);
            }
            else
            {
                set_g_opts(key, value);
            }
        }
        for (final String key : clears)
        {
            if (real(found.get(key)) != null)
            {
                // Cleared before the drafts read: the draft read late does not come back either.
                del_g_opts(key);
            }
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the drafts of {@code db} read after reads of them failed: each chat that
     * opened meanwhile gets its draft on the main thread, unless it was left with words or a reply of its own, or its
     * draft cleared, before; what shows a draft (the list of chats) draws it again.
     */
    private static void after_read(final OrmaDatabase db)
    {
        final HashMap<String, Waiting> parked;
        synchronized (LOCK)
        {
            if (source != db)
            {
                return;
            }
            parked = new HashMap<>(waiting);
        }
        Log.i(TAG, "the drafts read after reads of them failed; chats that wait for theirs: " + parked.size());
        for (final Map.Entry<String, Waiting> chat : parked.entrySet())
        {
            final String textKey = chat.getKey();
            final Waiting opened = chat.getValue();
            main_thread().execute(() -> {
                final Draft read = known(textKey, opened.replyKey);
                if ((read != null) && took(textKey, opened))
                {
                    opened.late.accept(read);
                }
            });
        }
        AirRepository.requestRefresh();
    }

    /**
     * A draft key's value: from memory once known. Before all drafts are read, a key not known yet is read on the
     * caller's thread, once: a chat list's row may ask before read_all has run. KHANDAQ (SYS-08): null while it does
     * not read, never kept as none: the next ask reads again, past the pause after the read that failed.
     */
    @Nullable
    private static String value_of(final String key)
    {
        try
        {
            return value_read(key, false);
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            return null;
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): as value_of, throwing while the value does not read; a read not asked for
     * by the person ({@code now} false) waits out the pause after a read that failed, with no read then.
     */
    @Nullable
    private static String value_read(final String key, final boolean now) throws HelperGeneric.GOptsUnread
    {
        final OrmaDatabase db = TrifaToxService.orma;
        if (db == null)
        {
            return null;
        }
        synchronized (LOCK)
        {
            follow(db);
            if (all_read || kept.containsKey(key))
            {
                return real(kept.get(key));
            }
        }
        final String read;
        synchronized (READS)
        {
            try
            {
                read = READ.readRows(db, now, () -> HelperGeneric.read_g_opts(key));
            }
            catch (HelperGeneric.GOptsUnread e)
            {
                synchronized (LOCK)
                {
                    if (source == db)
                    {
                        unread_now();
                    }
                }
                throw e;
            }
        }
        final String value;
        final boolean failed_before;
        synchronized (LOCK)
        {
            if ((source != db) || (TrifaToxService.orma != db))
            {
                return real(read);
            }
            if (!all_read)
            {
                // A change kept since the read began is newer than it.
                kept.putIfAbsent(key, (read == null) ? "" : read);
            }
            value = real(kept.get(key));
            failed_before = read_failed;
        }
        if (failed_before)
        {
            // One key read: the chats that wait get theirs once all the drafts read.
            read_all_later();
        }
        return value;
    }

    /**
     * Keeps a draft key's value in memory at once and writes it on WRITER, in the order kept; null removes it. Nothing
     * is written when the value is the one stored: each leave of a chat with an empty field wrote a DELETE. KHANDAQ
     * (docs/KEEP-HISTORY.md, SYS-08): a key whose stored value is not known yet waits for the read of the drafts, which
     * it asks for: a change with a value, or one over a draft the chat never showed ({@code unseen}), is written then
     * (write_held), and a clear made then; while the drafts do not read, a clear leaves the draft as it is. A value the
     * chat never showed, or a reply this version cannot read, is set aside before a change goes over it.
     */
    private static void write(final String key, @Nullable final String value, final boolean unseen)
    {
        final OrmaDatabase db = TrifaToxService.orma;
        if (db == null)
        {
            // No database is open: set_g_opts and del_g_opts wrote nothing either.
            return;
        }
        final String now = (value == null) ? "" : value;
        synchronized (LOCK)
        {
            follow(db);
            if (held.containsKey(key) || ((value != null) && clearing.remove(key)))
            {
                // Its stored value is still not known: the last change waits for it.
                held.put(key, now);
                kept.put(key, now);
                return;
            }
            if (clearing.contains(key))
            {
                // Cleared again: the clear waits for the read as it is.
                return;
            }
            final String before = kept.get(key);
            if (!all_read && (before == null))
            {
                if ((value == null) && !unseen)
                {
                    if (read_failed)
                    {
                        // An empty leave or a clear leaves a draft that does not read as it is.
                        return;
                    }
                    clearing.add(key);
                }
                else
                {
                    held.put(key, now);
                }
                kept.put(key, now);
                WRITER.execute(() -> read_and_write(true));
                return;
            }
            if (now.equals((before == null) ? "" : before))
            {
                return;
            }
            final String aside = ((before != null) && !before.isEmpty()
                                  && (unseen || (is_reply_key(key) && (decode_reply(before) == null)))) ? before : null;
            kept.put(key, now);
            // In the lock: changes made on two threads reach WRITER in the order they were kept.
            WRITER.execute(() -> {
                if (TrifaToxService.orma != db)
                {
                    // Another profile opened since: its database is not the one this change was made in.
                    return;
                }
                if (aside != null)
                {
                    HelperGeneric.set_g_opts_aside(key, aside);
                }
                if (value == null)
                {
                    del_g_opts(key);
                }
                else
                {
                    set_g_opts(key, value);
                }
            });
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): an import over the profile took rows of this store at the start
     * (ImportLeftovers): what was read of them goes, so that nothing writes it back, and they are read again.
     */
    static void forget_all_read()
    {
        synchronized (LOCK)
        {
            kept.clear();
            waiting.clear();
            all_read = false;
            source = null;
        }
    }

    /** Under LOCK: what was kept goes when another database is open. */
    private static void follow(final Object db)
    {
        if (source != db)
        {
            kept.clear();
            waiting.clear();
            held.clear();
            clearing.clear();
            over.clear();
            unseen_words.clear();
            read_failed = false;
            all_read = false;
            source = db;
        }
    }

    /** KHANDAQ (SYS-08), under LOCK: a read of the drafts failed; a clear of a key not known waits no more. */
    private static void unread_now()
    {
        read_failed = true;
        for (final String key : clearing)
        {
            kept.remove(key);
            over.remove(key);
        }
        clearing.clear();
    }

    /**
     * KHANDAQ (SYS-08): whether the reply the chat of {@code textKey} leaves goes over one it never showed: its words
     * went over a draft it never showed, or wait for the drafts to read. The mark of the words goes.
     */
    private static boolean unseen_reply(@Nullable final String textKey)
    {
        synchronized (LOCK)
        {
            return (textKey != null) && (unseen_words.remove(textKey) | held.containsKey(textKey));
        }
    }

    /** The chat still waits for the draft its open did not get in time. */
    private static boolean still_waited(@Nullable final String textKey)
    {
        synchronized (LOCK)
        {
            return (textKey != null) && waiting.containsKey(textKey);
        }
    }

    /**
     * The chat does not wait for its draft any more: what it has of its own, or nothing, is its draft now. Whether it
     * waited: the draft it never showed is set aside before its own goes over it (KHANDAQ SYS-08).
     */
    private static boolean stop_waiting(@Nullable final String textKey)
    {
        synchronized (LOCK)
        {
            return (textKey != null) && (waiting.remove(textKey) != null);
        }
    }

    /** The open {@code opened} of the chat still waited for its draft: it does not any more. */
    private static boolean took(final String textKey, final Waiting opened)
    {
        synchronized (LOCK)
        {
            return waiting.remove(textKey, opened);
        }
    }

    private static Executor main_thread()
    {
        synchronized (LOCK)
        {
            if (main == null)
            {
                main = new Handler(Looper.getMainLooper());
            }
            return main::post;
        }
    }

    @Nullable
    private static String real(@Nullable final String value)
    {
        return TextUtils.isEmpty(value) ? null : value;
    }

    private static boolean is_draft_key(@Nullable final String key)
    {
        // KHANDAQ (SYS-08): never a value set aside (HelperGeneric.set_g_opts_aside), which nothing reads back.
        return (key != null) && !key.contains("~kept-")
               && (key.startsWith(DRAFT_KEY_FRIEND_PREFIX) || key.startsWith(DRAFT_KEY_GROUP_PREFIX)
                   || is_reply_key(key));
    }

    private static boolean is_reply_key(final String key)
    {
        return key.startsWith(DRAFT_REPLY_KEY_FRIEND_PREFIX) || key.startsWith(DRAFT_REPLY_KEY_GROUP_PREFIX);
    }

    private static String reply_key_for_friend(final String friend_pubkey)
    {
        if (TextUtils.isEmpty(friend_pubkey))
        {
            return null;
        }

        return DRAFT_REPLY_KEY_FRIEND_PREFIX + friend_pubkey.toUpperCase();
    }

    private static String reply_key_for_group(final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return null;
        }

        return DRAFT_REPLY_KEY_GROUP_PREFIX + group_identifier.toLowerCase();
    }

    /** A reply quotes words: the bar takes none without them (ChatReplyPreviewController.startReplyTo*). */
    private static boolean has_quote(@Nullable final String preview_text)
    {
        return (preview_text != null) && !preview_text.trim().isEmpty();
    }
}
