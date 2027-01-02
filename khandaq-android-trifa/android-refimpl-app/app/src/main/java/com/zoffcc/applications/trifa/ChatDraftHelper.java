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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Consumer;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.HelperGeneric.del_g_opts;
import static com.zoffcc.applications.trifa.HelperGeneric.get_g_opts;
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
    private static final HashMap<String, Object> waiting = new HashMap<>();
    /** One writer: the changes land in the order they were made, and a read on it comes after those made before. */
    static final ScheduledExecutorService WRITER = Executors.newSingleThreadScheduledExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "kq-drafts");
        thread.setDaemon(true);
        return thread;
    });
    /** Made at the first open that waits: a unit test without Android loads this class too. */
    private static Handler main = null;

    private ChatDraftHelper()
    {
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
        WRITER.execute(ChatDraftHelper::read_all);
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

    /** KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): a chat's draft for a backup; as load_friend_draft, for now. */
    static String load_friend_draft_or_fail(final String friend_pubkey) throws HelperGeneric.GOptsUnread
    {
        return load_friend_draft(friend_pubkey);
    }

    /** KHANDAQ (SYS-08): a group's draft for a backup; as load_group_draft, for now. */
    static String load_group_draft_or_fail(final String group_identifier) throws HelperGeneric.GOptsUnread
    {
        return load_group_draft(group_identifier);
    }

    /**
     * KHANDAQ (GRP-16, docs/PROFILE-BACKUP.md 4.7): the drafts of the topics of a group for a backup, each by its
     * topic's id (16 small hex digits), the smallest id first: their words alone, the reply begun with them is not one
     * of them. Every draft is read into memory first (read_all, which keeps a change made meanwhile over the row it
     * reads), so one typed a moment ago and not written yet is among them. None when the drafts cannot be read.
     */
    static TreeMap<String, String> topic_drafts_of(final String group_identifier)
    {
        final TreeMap<String, String> drafts = new TreeMap<>();
        final String general = draft_key_for_group(group_identifier);
        if (general == null)
        {
            return drafts;
        }
        read_all();
        final String prefix = general + ForumTopicPlace.SEPARATOR;
        synchronized (LOCK)
        {
            if (!all_read || (source != TrifaToxService.orma))
            {
                return drafts;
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
        }
        return drafts;
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the drafts of the topics of a group for a backup; as topic_drafts_of. */
    static TreeMap<String, String> topic_drafts_of_or_fail(final String group_identifier)
            throws HelperGeneric.GOptsUnread
    {
        return topic_drafts_of(group_identifier);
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
            write(key, null);
        }
        else
        {
            // Words of the chat's own: the draft read late does not come in over them.
            stop_waiting(key);
            write(key, normalized);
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
        write(key, null);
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
            write(key, null);
        }
        else
        {
            stop_waiting(textKey);
            write(key, encoded);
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
        final Object opened = new Object();
        synchronized (LOCK)
        {
            waiting.put(textKey, opened);
        }
        final FirstRead<Draft> first = FirstRead.start(WRITER, () -> read_on_writer(textKey, replyKey));
        if (first.awaitInTime(FIRST_DRAFT_WAIT_MS, main_thread(), read -> {
            if (took(textKey, opened))
            {
                late.accept((read == null) ? Draft.NONE : read);
            }
        }))
        {
            took(textKey, opened);
            final Draft read = first.value();
            return (read == null) ? Draft.NONE : read;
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

    /** On WRITER: the draft and its reply, all of the profile's drafts read first when they were not yet. */
    private static Draft read_on_writer(final String textKey, final String replyKey)
    {
        read_all();
        final Draft known = known(textKey, replyKey);
        if (known != null)
        {
            return known;
        }
        // read_all could not read them: the two keys alone.
        return new Draft(value_of(textKey), decode_reply(value_of(replyKey)));
    }

    /**
     * Reads every draft of the open profile into memory, once. On WRITER: the changes made before it have landed, and
     * the ones made since are newer than what it reads.
     */
    static void read_all()
    {
        final OrmaDatabase db = TrifaToxService.orma;
        if (db == null)
        {
            return;
        }
        synchronized (LOCK)
        {
            follow(db);
            if (all_read)
            {
                return;
            }
        }
        final List<TRIFADatabaseGlobalsNew> rows;
        try
        {
            rows = db.selectFromTRIFADatabaseGlobalsNew().keyLike(DRAFT_KEYS_LIKE).toList();
        }
        catch (Exception e)
        {
            Log.i(TAG, "read_all:EE:" + e.getMessage());
            return;
        }
        synchronized (LOCK)
        {
            if ((rows == null) || (source != db))
            {
                return;
            }
            for (final TRIFADatabaseGlobalsNew row : rows)
            {
                if ((row != null) && is_draft_key(row.key))
                {
                    // A change kept since the read began is newer than the row.
                    kept.putIfAbsent(row.key, (row.value == null) ? "" : row.value);
                }
            }
            all_read = true;
        }
    }

    /**
     * A draft key's value: from memory once known. Before all drafts are read, a key not known yet is read on the
     * caller's thread, once: a chat list's row may ask before read_all has run.
     */
    @Nullable
    private static String value_of(final String key)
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
        final String read = get_g_opts(key);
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
            return real(kept.get(key));
        }
    }

    /**
     * Keeps a draft key's value in memory at once and writes it on WRITER, in the order kept; null removes it. Nothing
     * is written when the value is the one stored: each leave of a chat with an empty field wrote a DELETE.
     */
    private static void write(final String key, @Nullable final String value)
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
            final String before = kept.get(key);
            if (((before != null) || all_read) && now.equals((before == null) ? "" : before))
            {
                return;
            }
            kept.put(key, now);
            // In the lock: changes made on two threads reach WRITER in the order they were kept.
            WRITER.execute(() -> {
                if (TrifaToxService.orma != db)
                {
                    // Another profile opened since: its database is not the one this change was made in.
                    return;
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
            all_read = false;
            source = db;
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

    /** The chat does not wait for its draft any more: what it has of its own, or nothing, is its draft now. */
    private static void stop_waiting(@Nullable final String textKey)
    {
        synchronized (LOCK)
        {
            if (textKey != null)
            {
                waiting.remove(textKey);
            }
        }
    }

    /** The open {@code opened} of the chat still waited for its draft: it does not any more. */
    private static boolean took(final String textKey, final Object opened)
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
        return (key != null) && (key.startsWith(DRAFT_KEY_FRIEND_PREFIX) || key.startsWith(DRAFT_KEY_GROUP_PREFIX)
                                 || key.startsWith(DRAFT_REPLY_KEY_FRIEND_PREFIX)
                                 || key.startsWith(DRAFT_REPLY_KEY_GROUP_PREFIX));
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
