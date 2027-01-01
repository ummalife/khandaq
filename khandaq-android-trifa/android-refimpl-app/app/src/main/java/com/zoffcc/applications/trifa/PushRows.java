package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.util.Log;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.khandaq.messenger.KhandaqPush;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_ADD;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;

/**
 * KHANDAQ (task 57, NOT-06; docs/PUSH_PREVIEWS.md, "A text's preview in its chat"; the cases of tools/push-rows): a
 * text a push showed stands in its chat at once, as a row from a push, and the message that comes later over Tox
 * takes that row: one row, never two, one unread.
 *
 * <p>The FCM service keeps a text's preview, still sealed, in {@link #PREFS} ({@link #keep}), whatever becomes of its
 * notification; the main space's database takes it into its chat when it is open, or when it next opens
 * ({@link #importKept}). The text that comes over Tox takes the row that has its hash, else the oldest row of its sender
 * whose words it says ({@link #take}); a row whose text does not come goes two minutes after a later text of its sender
 * came ({@link #sweep}). The keys taken are kept in the profile's database for 49 hours, so that no row comes from a
 * push that arrives after its message, after a delete for everyone of it, or again from the relay.
 *
 * <p>A row that goes into the chat open on the screen, where its push showed nothing, rings there once, as its text
 * would have ({@link #ringOnScreen}); the text that takes a row rings for nothing (docs/SOUNDS.md rules 1 and 3).
 *
 * <p>Nothing of the second space: it runs with its own keys, and its previews are not kept (docs/WAKE.md 2.1 P9).
 */
final class PushRows
{
    private static final String TAG = "trifa.PushRows";

    /** Where a text's preview waits for its chat: pid to its sender, the moment it came and the preview as it came. */
    static final String PREFS = "khandaq_push_rows";
    static final int CHARACTERS = PushPreviewPayload.TEXT_CHARACTERS;
    /** Within 64 bytes of the 900 a preview's plaintext may have, where a cut for the bytes may have happened. */
    static final int CUT_BYTES = 836;
    static final long STALE_MS = 48L * 60L * 60L * 1000L;
    /** The 48 hours of ts and an hour for clocks that differ. */
    static final long MARK_MS = 49L * 60L * 60L * 1000L;
    static final long ORPHAN_MS = 2L * 60L * 1000L;
    static final int MAX_KEPT = 128;

    /** Message.push_row: no row from a push; one whose words are whole; one whose words may have been cut. */
    static final int NONE = 0;
    static final int WHOLE = 1;
    static final int CUT = 2;

    /** The keys taken, in TRIFADatabaseGlobalsNew: this prefix and a digest of the key, the moment it was taken. */
    static final String MARK_PREFIX = "kqpr_";
    private static final String MARKS_LIKE = "kqpr\\_%";
    /** How often a text that comes prunes the keys taken 49 hours ago (pruneMarks). */
    private static final long PRUNE_EVERY_MS = 60L * 60L * 1000L;
    private static volatile long prunedAt = 0L;

    /** One decision for a row going in and a text taking one: the import, a text over Tox and a delete for everyone. */
    static final Object LOCK = new Object();
    /** The previews that wait, read and written whole. */
    private static final Object KEPT_LOCK = new Object();
    /** The rows that went into the chat open on the screen ring here, one after the other, off the main thread. */
    static final ExecutorService RINGS = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "push-row-ring");
        thread.setDaemon(true);
        return thread;
    });

    /** What a preview did in its chat. */
    enum Outcome
    {
        ROW, STALE, EMPTY, HELD, MARKED, CAME, ENDED
    }

    /** A preview that waits for its chat. */
    static final class Kept
    {
        final String pid;
        final String sender;
        final long came;
        final String sealed;

        Kept(final String pid, final String sender, final long came, final String sealed)
        {
            this.pid = pid;
            this.sender = sender;
            this.came = came;
            this.sealed = sealed;
        }
    }

    private PushRows()
    {
    }

    // ---- the rule (pure) ----

    static boolean isPushRow(@Nullable final Message m)
    {
        return (m != null) && (m.push_row != NONE);
    }

    /** What a text says as a sender cuts its preview: its first 140 characters, trimmed first, on one line. */
    static String words(@Nullable final String text)
    {
        if (text == null)
        {
            return "";
        }
        final String trimmed = text.trim();
        return PushPreviewText.oneLine(trimmed.substring(0, MessageSplitter.wholeCharactersEnd(trimmed, CHARACTERS)));
    }

    /** Whether b has 140 characters as the sender counts them, or its plaintext is within 64 bytes of the limit. */
    static boolean isCut(final String b, final int plaintextBytes)
    {
        return hasCharacters(b, CHARACTERS) || (plaintextBytes > CUT_BYTES);
    }

    private static boolean hasCharacters(final String text, final int count)
    {
        return (text != null) && (MessageSplitter.wholeCharactersEnd(text, count - 1) < text.length());
    }

    /** A row from a push is dated never later than it came (MESSAGE-TIME-AND-EDITS.md 2.4). */
    static long rowTime(final long tsSeconds, final long cameMs)
    {
        return Math.min(tsSeconds * 1000L, cameMs);
    }

    static boolean isStale(final long tsSeconds, final long cameMs)
    {
        return tsSeconds * 1000L < cameMs - STALE_MS;
    }

    /**
     * Whether a text that came over Tox takes a row from a push of its sender by its words: what the row says on one
     * line is what the text says (a cut row: its start), the text as it came or as the chat shows it.
     */
    static boolean takes(@Nullable final String b, final boolean cut, @Nullable final String text,
                         @Nullable final String shown)
    {
        final String said = (b == null) ? "" : PushPreviewText.oneLine(b);
        if (said.isEmpty())
        {
            return false;
        }
        for (final String t : new String[]{shown, text})
        {
            if (t == null)
            {
                continue;
            }
            final String w = words(t);
            if (cut ? w.startsWith(said) : w.equals(said))
            {
                return true;
            }
        }
        return false;
    }

    static String hashKey(final String sender, final String hash)
    {
        return "t:" + upper(sender) + ":" + upper(hash);
    }

    static String pidKey(final String sender, final String pid)
    {
        return "p:" + upper(sender) + ":" + pid.toLowerCase(Locale.ROOT);
    }

    static String wordKey(final String sender, final String said)
    {
        return "w:" + upper(sender) + "\n" + said;
    }

    // ---- where a preview waits ----

    /**
     * Keeps a text's preview to a person, opened to {@code p} from {@code plaintextBytes} bytes, for its chat: before the
     * FCM service looks at a call, a mute, the level or the chat on the screen. Nothing of the second space, of a
     * group, of anything but a text, older than 48 hours or without words. Then into its chat at once when the main
     * space's database is open. On the FCM service's thread.
     */
    static void keep(final Context context, final String sender, @Nullable final String pid, final String sealed,
                     final int plaintextBytes, @Nullable final PushPreviewPayload p)
    {
        try
        {
            if ((context == null) || (p == null) || SpaceNotifications.secondSpaceRuns() || !kept(p, plaintextBytes))
            {
                return;
            }
            final long now = System.currentTimeMillis();
            if (isStale(p.ts, now))
            {
                return;
            }
            final String key = KhandaqPush.isPreviewId(pid) ? pid.toLowerCase(Locale.ROOT) : sealedKey(sealed);
            keep(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), key, upper(sender), now, sealed);
            final Handler handler = MainActivity.main_handler_s;
            if ((TrifaToxService.orma != null) && (handler != null))
            {
                final Context app = context.getApplicationContext();
                handler.post(() -> importKept(app));
            }
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "keep:EE:" + e.getClass().getSimpleName());
        }
    }

    /** Whether a preview opened to p is one a chat takes: a text to a person that says something. */
    static boolean kept(final PushPreviewPayload p, final int plaintextBytes)
    {
        return (p != null) && PushPreviewPayload.KIND_TEXT.equals(p.kind) && (p.groupId == null)
               && (p.groupPeerKey == null) && ((p.eventKey == null) || p.eventKey.startsWith("t:"))
               && (p.body != null) && !PushPreviewText.oneLine(p.body).isEmpty() && (plaintextBytes > 0);
    }

    /** The key of a preview that came without a pid: the digest of what came, the same when the relay sends it again. */
    static String sealedKey(final String sealed)
    {
        return "d" + PushPreviewCrypto.hex(PushPreviewCrypto.sha256(sealed.getBytes(StandardCharsets.UTF_8)), 0, 16);
    }

    /** Keeps one preview under {@code key}; at most {@link #MAX_KEPT}, the one that came first goes first. */
    static void keep(final SharedPreferences prefs, final String key, final String sender, final long came,
                     final String sealed)
    {
        synchronized (KEPT_LOCK)
        {
            final SharedPreferences.Editor edit = prefs.edit();
            final List<Kept> all = kept(prefs);
            int over = all.size() + (prefs.contains(key) ? 0 : 1) - MAX_KEPT;
            if (over > 0)
            {
                Collections.sort(all, (one, other) -> Long.compare(one.came, other.came));
                for (final Kept k : all)
                {
                    if (over <= 0)
                    {
                        break;
                    }
                    if (!k.pid.equals(key))
                    {
                        edit.remove(k.pid);
                        over--;
                    }
                }
            }
            edit.putString(key, sender + "|" + came + "|" + sealed);
            edit.commit();
        }
    }

    /** Every preview that waits, as kept; a value that does not read is passed over. */
    static List<Kept> kept(final SharedPreferences prefs)
    {
        final List<Kept> out = new ArrayList<>();
        for (final Map.Entry<String, ?> entry : prefs.getAll().entrySet())
        {
            final Object value = entry.getValue();
            if (!(value instanceof String))
            {
                continue;
            }
            final String[] parts = ((String) value).split("\\|", 3);
            if (parts.length != 3)
            {
                continue;
            }
            try
            {
                out.add(new Kept(entry.getKey(), parts[0], Long.parseLong(parts[1]), parts[2]));
            }
            catch (NumberFormatException ignored)
            {
                // passed over, and dropped at the next import
            }
        }
        return out;
    }

    /** A contact deleted (PushPreviewStore.forgetFriend): their previews that wait go with their key. */
    static void forgetSender(final SharedPreferences prefs, final String sender)
    {
        synchronized (KEPT_LOCK)
        {
            final SharedPreferences.Editor edit = prefs.edit();
            for (final Kept k : kept(prefs))
            {
                if (k.sender.equalsIgnoreCase(sender))
                {
                    edit.remove(k.pid);
                }
            }
            edit.commit();
        }
    }

    // ---- into the chat ----

    /**
     * Takes every preview that waits into its chat, then deletes it from where it waited: at once after it was kept,
     * and as the main space's profile opens (ProfileStore), before Tox starts and before a row is drawn. Each opens
     * with the key this device gave its sender; one that does not is dropped. Never in the second space.
     */
    static void importKept(@Nullable final Context context)
    {
        if ((context == null) || (TrifaToxService.orma == null) || Spaces.secondLive())
        {
            return;
        }
        try
        {
            final SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            final List<Kept> all = kept(prefs);
            if (all.isEmpty())
            {
                return;
            }
            Collections.sort(all, (one, other) -> Long.compare(one.came, other.came));
            final byte[] master = PushPreviewStore.existingMasterKey(context);
            int rows = 0;
            for (final Kept k : all)
            {
                final byte[] key = PushPreviewCrypto.friendKey(master, PushPreviewCrypto.unhex(
                        k.sender, PushPreviewCrypto.PUBLIC_KEY_BYTES));
                final byte[] plain = (key == null) ? null : PushPreviewCrypto.open(key, k.sealed);
                final PushPreviewPayload p = PushPreviewPayload.parse(plain);
                if ((plain != null) && kept(p, plain.length)
                    && (put(k.sender, k.pid, p, plain.length, k.came) == Outcome.ROW))
                {
                    rows++;
                }
                synchronized (KEPT_LOCK)
                {
                    prefs.edit().remove(k.pid).commit();
                }
            }
            sweep(System.currentTimeMillis());
            Log.i(TAG, "import: " + all.size() + " previews, " + rows + " rows");
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "importKept:EE:" + e.getClass().getSimpleName());
        }
    }

    /**
     * What a text's preview from {@code sender}, opened to {@code p}, does in its chat; the row it puts when it puts
     * one. {@code came}: the moment it came to this device.
     */
    static Outcome put(final String sender, final String pid, final PushPreviewPayload p, final int plaintextBytes,
                       final long came)
    {
        if (isStale(p.ts, came))
        {
            return Outcome.STALE;
        }
        if ((p.body == null) || PushPreviewText.oneLine(p.body).isEmpty())
        {
            return Outcome.EMPTY;
        }
        final String from = upper(sender);
        final String hash = ((p.eventKey != null) && p.eventKey.startsWith("t:")) ? upper(p.eventKey.substring(2))
                                                                                  : null;
        final String key = (hash != null) ? hashKey(from, hash) : pidKey(from, pid);
        synchronized (LOCK)
        {
            Outcome outcome = null;
            if (hash != null)
            {
                if (TrifaToxService.orma.selectFromMessage().tox_friendpubkeyEq(from).msg_idv3_hashEq(hash).count() > 0)
                {
                    outcome = Outcome.HELD;
                }
                else if (marked(key, came))
                {
                    outcome = Outcome.MARKED;
                }
            }
            else if (marked(key, came))
            {
                outcome = Outcome.MARKED;
            }
            else
            {
                final String words = wordKey(from, PushPreviewText.oneLine(p.body));
                if (marked(words, came))
                {
                    // A text that came over Tox said it: the mark is used up, so that the next preview saying the same
                    // is a row again.
                    unmark(words);
                    outcome = Outcome.CAME;
                }
            }
            if (outcome == null)
            {
                outcome = insert(from, hash, p.body, isCut(p.body, plaintextBytes), rowTime(p.ts, came), came);
            }
            mark(key, came);
            return outcome;
        }
    }

    /** The row itself, with the chat's timer (AUTO-DELETE.md section 6 rule 6); ENDED when it is past its end. */
    private static Outcome insert(final String sender, @Nullable final String hash, final String b, final boolean cut,
                                  final long time, final long came)
    {
        final boolean open = chatOpen(sender);
        final Message m = new Message();
        m.tox_friendpubkey = sender;
        m.direction = 0;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.read = false;
        m.is_new = !open;
        m.message_id = -1;
        m.sent_timestamp = time;
        m.sent_timestamp_ms = 0;
        m.rcvd_timestamp = came;
        m.rcvd_timestamp_ms = 0;
        m.text = b;
        m.msg_version = 0;
        m.msg_idv3_hash = (hash != null) ? hash : "";
        m.sent_push = 0;
        m.push_row = cut ? CUT : WHOLE;
        if (AutoDeleteFriend.refuses(m))
        {
            return Outcome.ENDED;
        }
        final long id = TrifaToxService.orma.insertIntoMessage(m);
        if (id < 0)
        {
            return Outcome.ENDED;
        }
        m.id = id;
        AutoDeleteFriend.inserted(m, id);
        drawn(sender, id, open);
        if (open)
        {
            ringOnScreen(m);
        }
        return Outcome.ROW;
    }

    /**
     * A text of theirs that came over Tox ({@code m}, not stored yet; {@code shown}, its words as the chat shows them)
     * takes a row from a push of its sender: the one with its hash, else the oldest whose words it says. The row goes,
     * and the caller stores the text in its place with what the person had of it (is_new) and no notification. The
     * keys the text took are kept either way. Null when it takes none. On the thread Tox's texts go in on.
     */
    @Nullable
    static Message take(final Message m, @Nullable final String shown, final long at)
    {
        if ((TrifaToxService.orma == null) || (m == null) || (m.direction != 0) || (m.tox_friendpubkey == null)
            || (m.TRIFA_MESSAGE_TYPE != TRIFA_MSG_TYPE_TEXT.value))
        {
            return null;
        }
        final String sender = upper(m.tox_friendpubkey);
        final String hash = isHash(m.msg_idv3_hash) ? upper(m.msg_idv3_hash) : null;
        try
        {
            synchronized (LOCK)
            {
                final List<Message> waiting = waiting(sender);
                Message row = null;
                if (hash != null)
                {
                    for (final Message r : waiting)
                    {
                        if (hash.equalsIgnoreCase(r.msg_idv3_hash))
                        {
                            row = r;
                            break;
                        }
                    }
                }
                if (row == null)
                {
                    for (final Message r : waiting)
                    {
                        if (takes(r.text, r.push_row == CUT, m.text, shown))
                        {
                            row = r;
                            break;
                        }
                    }
                }
                if (hash != null)
                {
                    mark(hashKey(sender, hash), at);
                }
                final LinkedHashSet<String> said = new LinkedHashSet<>();
                for (final String t : new String[]{shown, m.text})
                {
                    final String w = words(t);
                    if (!w.isEmpty())
                    {
                        said.add(w);
                    }
                }
                for (final String w : said)
                {
                    mark(wordKey(sender, w), at);
                }
                if (row != null)
                {
                    remove(row);
                }
                if (at - prunedAt >= PRUNE_EVERY_MS)
                {
                    pruneMarks(at);
                }
                return row;
            }
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "take:EE:" + e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * A text of {@code sender} was stored: the rows from a push it leaves go two minutes after, when it has a later
     * time (sweep). Only when the sender has a row from a push.
     */
    static void afterText(@Nullable final String sender)
    {
        final Handler handler = MainActivity.main_handler_s;
        if ((sender == null) || (handler == null) || (TrifaToxService.orma == null))
        {
            return;
        }
        try
        {
            if (waiting(upper(sender)).isEmpty())
            {
                return;
            }
            handler.postDelayed(() -> sweep(System.currentTimeMillis()), ORPHAN_MS + 1000L);
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "afterText:EE:" + e.getClass().getSimpleName());
        }
    }

    /**
     * Rows from a push whose text did not come: each goes once a text of its sender with a later time came over Tox at
     * least two minutes ago. And the keys taken 49 hours ago or more.
     */
    static void sweep(final long now)
    {
        if (TrifaToxService.orma == null)
        {
            return;
        }
        try
        {
            synchronized (LOCK)
            {
                for (final Message r : waitingRows())
                {
                    final int later = TrifaToxService.orma.selectFromMessage().tox_friendpubkeyEq(r.tox_friendpubkey)
                                                          .directionEq(0).push_rowEq(NONE)
                                                          .TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value)
                                                          .sent_timestampGt(r.sent_timestamp)
                                                          .rcvd_timestampLe(now - ORPHAN_MS).count();
                    if (later > 0)
                    {
                        remove(r);
                    }
                }
                pruneMarks(now);
            }
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "sweep:EE:" + e.getClass().getSimpleName());
        }
    }

    /**
     * A delete for everyone from {@code sender} (packet 187) of {@code hash}: its key counts as taken, so that a
     * preview that comes after it puts nothing, also when it came before the preview. Under {@link #LOCK}, with the
     * lookup of the row it deletes.
     */
    static void deleted(final String sender, final String hash, final long at)
    {
        if ((TrifaToxService.orma == null) || (sender == null) || !isHash(hash))
        {
            return;
        }
        try
        {
            mark(hashKey(sender, hash), at);
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "deleted:EE:" + e.getClass().getSimpleName());
        }
    }

    /**
     * Every row from a push, by the partial index that holds them alone (Message.push_rowWaiting, step 10267): few,
     * whatever the size of the chats.
     */
    static List<Message> waitingRows()
    {
        final List<Message> rows = TrifaToxService.orma.selectFromMessage().push_rowWaiting().toList();
        final List<Message> out = new ArrayList<>();
        if (rows != null)
        {
            for (final Message r : rows)
            {
                if (r.direction == 0)
                {
                    out.add(r);
                }
            }
        }
        return out;
    }

    /** The rows from a push of {@code sender}, oldest first: by their time, then by when they came. */
    static List<Message> waiting(final String sender)
    {
        final List<Message> out = new ArrayList<>();
        for (final Message r : waitingRows())
        {
            if (sender.equalsIgnoreCase(r.tox_friendpubkey))
            {
                out.add(r);
            }
        }
        Collections.sort(out, (one, other) -> {
            final int byTime = Long.compare(one.sent_timestamp, other.sent_timestamp);
            if (byTime != 0)
            {
                return byTime;
            }
            final int byCame = Long.compare(one.rcvd_timestamp, other.rcvd_timestamp);
            return (byCame != 0) ? byCame : Long.compare(one.id, other.id);
        });
        return out;
    }

    /** A row from a push goes: taken, left by a later text, or deleted for everyone by its sender (that path's own). */
    private static void remove(final Message row)
    {
        TrifaToxService.orma.deleteFromMessage().idEq(row.id).execute();
        try
        {
            ChatBadgeBook.friendMessageGone(row.tox_friendpubkey, row.id);
            AirRepository.onFriendMessageDeleted(row.tox_friendpubkey);
            if (chatOpen(row.tox_friendpubkey) && (MainActivity.message_list_fragment != null))
            {
                MainActivity.message_list_fragment.update_all_messages_async(false);
            }
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "remove:EE:" + e.getClass().getSimpleName());
        }
    }

    /** The chat list and the open chat draw a row that went in. */
    private static void drawn(final String sender, final long id, final boolean open)
    {
        try
        {
            ChatListUiHelper.invalidate_unread_count_friend(sender);
            AirRepository.requestRefresh();
            if (open)
            {
                HelperMessage.add_single_message_from_messge_id(id, true);
            }
            HelperGeneric.schedule_dm_chat_refresh_for_friend(sender, id);
            HelperFriend.add_all_friends_clear_wrapper(0);
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "drawn:EE:" + e.getClass().getSimpleName());
        }
    }

    /**
     * KHANDAQ (docs/SOUNDS.md rules 1 and 3): a row that went into the chat open on the screen, where its push showed
     * nothing (PushPreviewReceiver, CHAT_OPEN), rings as its text would have as it came over Tox: through
     * change_msg_notification, on the rules of that path: a chat muted, the level, the first 3 s after the app came
     * back, a text that comes late, and a push that told of it already (PushPreviewSeen). The text that takes the row
     * later rings for nothing (HelperGeneric.receive_incoming_message). On RINGS, off the main thread, as the text's
     * own path is.
     */
    private static void ringOnScreen(final Message row)
    {
        final String sender = row.tox_friendpubkey;
        final String words = row.text;
        final long sent = row.sent_timestamp;
        final String hash = row.msg_idv3_hash;
        RINGS.execute(() -> {
            try
            {
                final List<FriendList> found = TrifaToxService.orma.selectFromFriendList()
                                                                   .tox_public_key_stringEq(sender).toList();
                final FriendList f = ((found == null) || found.isEmpty()) ? null : found.get(0);
                if ((f != null) && ChatMute.isMutedNow(f.muted_until))
                {
                    return;
                }
                HelperMsgNotification.change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value, sender,
                                                              HelperFriend.friend_shown_name(f), words, sent, null,
                                                              PushPreviewSeen.forText(sender, hash,
                                                                                      PushPreviewSender.previewText(
                                                                                              words), words));
            }
            catch (RuntimeException e)
            {
                Log.i(TAG, "ring:EE:" + e.getClass().getSimpleName());
            }
        });
    }

    private static boolean chatOpen(final String sender)
    {
        try
        {
            final MessageListActivity chat = MainActivity.message_list_activity;
            return (chat != null) && (sender != null) && sender.equalsIgnoreCase(chat.get_friend_pubkey());
        }
        catch (RuntimeException e)
        {
            return false;
        }
    }

    // ---- the keys taken in the last 49 hours ----

    static String markRow(final String key)
    {
        return MARK_PREFIX + PushPreviewCrypto.hex(PushPreviewCrypto.sha256(key.getBytes(StandardCharsets.UTF_8)));
    }

    /** Whether {@code key} was taken less than 49 hours before {@code at}. */
    static boolean marked(final String key, final long at)
    {
        final List<TRIFADatabaseGlobalsNew> rows = TrifaToxService.orma.selectFromTRIFADatabaseGlobalsNew()
                                                                       .keyEq(markRow(key)).toList();
        if ((rows == null) || rows.isEmpty())
        {
            return false;
        }
        final long taken = parseMark(rows.get(0).value);
        return (taken >= 0L) && (at - taken < MARK_MS);
    }

    /**
     * {@code key} taken at {@code at}: one statement for a key not taken before (its digest, and nothing in the log,
     * which HelperGeneric.set_g_opts would write).
     */
    static void mark(final String key, final long at)
    {
        final String row = markRow(key);
        final String value = markValue(at);
        final TRIFADatabaseGlobalsNew g = new TRIFADatabaseGlobalsNew();
        g.key = row;
        g.value = value;
        try
        {
            TrifaToxService.orma.insertIntoTRIFADatabaseGlobalsNew(g);
        }
        catch (RuntimeException takenBefore)
        {
            TrifaToxService.orma.updateTRIFADatabaseGlobalsNew().keyEq(row).value(value).execute();
        }
    }

    static void unmark(final String key)
    {
        TrifaToxService.orma.deleteFromTRIFADatabaseGlobalsNew().keyEq(markRow(key)).execute();
    }

    /** The keys taken 49 hours before {@code now} or more go, in one statement. */
    static void pruneMarks(final long now)
    {
        prunedAt = now;
        TrifaToxService.orma.deleteFromTRIFADatabaseGlobalsNew().keyLike(MARKS_LIKE)
                            .valueLt(markValue(now - MARK_MS + 1L)).execute();
    }

    private static String markValue(final long at)
    {
        return String.format(Locale.ROOT, "%016d", Math.max(0L, at));
    }

    private static long parseMark(@Nullable final String value)
    {
        try
        {
            return (value == null) ? -1L : Long.parseLong(value.trim());
        }
        catch (NumberFormatException e)
        {
            return -1L;
        }
    }

    // ---- helpers ----

    static boolean isHash(@Nullable final String hex)
    {
        return PushPreviewCrypto.unhex(hex, 32) != null;
    }

    private static String upper(final String text)
    {
        return (text == null) ? "" : text.toUpperCase(Locale.ROOT);
    }
}
