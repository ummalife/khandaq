package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.json.JSONArray;
import org.json.JSONObject;
import org.khandaq.messenger.R;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_ADD;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (#192): Telegram-style message reactions on top of Tox. Same KQ custom-packet family as
 * edits (186) and deletes (187) — OLD clients silently drop unknown packet ids, so reactions
 * degrade to local-only against them.
 *
 *   1:1 friend lossless packet (pkt id 188, "KQ" magic):
 *     [0]=0xBC  [1..2]='K','Q'  [3]=version(1)  [4]=anchor_type(1=msgv3 hash)
 *     [5..36]=anchor (32 bytes)  [37..40]=ts u32 BE  [41]=action(1=add,0=remove own)
 *     [42]=emoji byte length (1..16)  [43..]=emoji UTF-8    — 44..59 bytes
 *
 *   NGC custom broadcast packet (standard NGC header, pkt id 0x43):
 *     [0..5]=0x667788113435  [6]=version(1)  [7]=0x43
 *     [8]=anchor_type(1=message_id_tox in first 4 bytes, 2=msg_id_hash)  [9..40]=anchor (32 bytes,
 *     zero-padded for type 1)  [41..72]=target author pubkey (32 bytes)  [73..76]=ts u32 BE
 *     [77]=action  [78]=emoji byte length  [79..]=emoji UTF-8            — 80..95 bytes
 *
 * Rules: ONE reaction per user per message (an add replaces the actor's previous reaction, remove
 * clears it — the emoji on remove is informational only, "*" placeholder). The actor is always the
 * packet source (authenticated by the transport), the payload never carries the actor. Storage is
 * a JSON array [{"e":"<emoji>","p":["-OWN-","<PUBKEY>",...]},...] on the message row; own
 * reactions are stored as the "-OWN-" marker. Offline 1:1 delivery: reactions_pending flag + flush
 * on reconnect rebuilt from the CURRENT own state (toggles collapse, last-write-wins). NGC is
 * best-effort broadcast like edits/deletes — offline group members miss it.
 */
public class HelperMessageReaction
{
    private static final String TAG = "trifa.HelperMsgReact";

    // 1:1 friend lossless packet id (160..191 range; 182-187 taken, 188 was free)
    static final int PKT_MSG_REACTION = 188;
    private static final byte MAGIC_1 = 'K';
    private static final byte MAGIC_2 = 'Q';
    private static final byte VERSION = 1;
    private static final int FRIEND_HEADER_LEN = 1 + 2 + 1 + 1 + 32 + 4 + 1 + 1; // 43

    // NGC custom packet id inside the standard NGC header (0x41 = edits, 0x42 = deletes)
    static final byte NGC_PKT_MSG_REACTION = 0x43;
    private static final int NGC_HEADER_LEN = 6 + 1 + 1 + 1 + 32 + 32 + 4 + 1 + 1; // 79
    /** Where the 32-byte author of the reacted message sits in the NGC packet. */
    private static final int NGC_AUTHOR_OFFSET = 6 + 1 + 1 + 1 + 32; // 41
    /** KHANDAQ (0.2.64): where the 32-byte anchor sits in the NGC packet, the event key of a group reaction. */
    private static final int NGC_ANCHOR_OFFSET = 6 + 1 + 1 + 1; // 9
    /** KHANDAQ (01.12.2026): where the time the reaction was sent sits, 4 bytes big-endian, in seconds. */
    private static final int NGC_TIME_OFFSET = NGC_AUTHOR_OFFSET + 32; // 73

    static final byte ANCHOR_MSGV3_HASH = 1;
    static final byte ANCHOR_MSG_ID_HASH = 2;

    static final int MAX_EMOJI_BYTES = 16;
    private static final String REMOVE_PLACEHOLDER = "*";

    /** Marker for the local user inside the stored JSON (kept DB-stable across identities). */
    static final String OWN_MARKER = "-OWN-";

    // sane caps so a malicious peer cannot balloon the row
    private static final int MAX_DISTINCT_EMOJI = 12;
    private static final int MAX_ACTORS_PER_EMOJI = 128;

    /**
     * KHANDAQ (01.12.2026): the time of each member's newest group reaction (0x43 carries it), in seconds, by the key
     * of the member, kept with the reactions in an entry of no emoji and no actors, last: {"e":"","p":[],"t":{..}}.
     * The reactions row skips an entry without actors, and actorEmoji finds nobody in it. One that took their
     * reaction back keeps the time, so that a copy of an older one, which toxcore may hand over again, adds nothing.
     */
    private static final String TIMES_KEY = "t";
    static final int MAX_REACTION_TIMES = MAX_DISTINCT_EMOJI * MAX_ACTORS_PER_EMOJI;

    /**
     * KHANDAQ (MSG-46, 26.12.2026): when each member's reaction as it stands now was given, as this device dates it, in
     * seconds, by the key of the member (ours under OWN_MARKER), in the same entry as the times: the time its packet
     * carried, never later than it came here (docs/MESSAGE-TIME-AND-EDITS.md section 2.4), and the time it came for a
     * packet without one; ours when it was picked. A member's is taken when their reaction shows anew, so that a copy
     * of it, which toxcore may hand over again, a newer packet of the same reaction and an emoji the message has no
     * room for leave it. The list of who reacted shows it (AirReactionWho).
     */
    private static final String SHOWN_KEY = "s";

    /** KHANDAQ (MSG-46): the clock of {@link #nowSeconds}, a test's own where one is set. */
    @androidx.annotation.Nullable
    static java.util.function.LongSupplier clockForTests = null;

    /**
     * KHANDAQ (01.12.2026): the time our newest reaction on each message of a group went with, in seconds, by group and
     * anchor, the message reacted on last at the end. Only a time not older than now still counts, so a few are enough.
     */
    private static final java.util.LinkedHashMap<String, Long> GROUP_REACTIONS_SENT_AT =
            new java.util.LinkedHashMap<>();
    private static final int GROUP_REACTIONS_SENT_LIMIT = 64;

    /** Telegram-style quick reaction bar: the rules' quick reactions (tools/emoji), all of them. */
    static final String[] QUICK_REACTIONS = KhandaqEmojiRules.quickReactions(false).toArray(new String[0]);

    /**
     * KHANDAQ (task 19C, SET-03; task 27, docs/DESIGN-emoji.md): the quick reactions the rules offer: with Hide emoji
     * of living beings on, the faces go; the heart, the hands and the fire stay (the lead, 04.12.2026).
     */
    static String[] quickReactions(final boolean hideLivingBeings)
    {
        return KhandaqEmojiRules.quickReactions(hideLivingBeings).toArray(new String[0]);
    }

    /** The quick reactions of this device: Settings, Hide emoji of living beings decides (KhandaqEmojiFilter). */
    static String[] quickReactions()
    {
        return quickReactions(KhandaqEmojiFilter.hideLivingBeings());
    }

    // toggles come from UI taps — keep DB + wire off the main thread, in tap order
    /** Package-private for GroupLeftChatTest, which waits for what it ran. */
    static final ExecutorService reaction_executor = Executors.newSingleThreadExecutor();

    // =============================================================================================
    // reactions JSON model
    // =============================================================================================

    /** @return emoji the actor currently has on this message, or null. */
    static String actorEmoji(final String reactionsJson, final String actor)
    {
        try
        {
            if (reactionsJson == null || reactionsJson.isEmpty())
            {
                return null;
            }
            final JSONArray arr = new JSONArray(reactionsJson);
            for (int i = 0; i < arr.length(); i++)
            {
                final JSONObject entry = arr.getJSONObject(i);
                final JSONArray actors = entry.getJSONArray("p");
                for (int j = 0; j < actors.length(); j++)
                {
                    if (actor.equals(actors.getString(j)))
                    {
                        return entry.getString("e");
                    }
                }
            }
        }
        catch (Exception ignored)
        {
        }
        return null;
    }

    /**
     * Apply one reaction event: remove the actor everywhere, then (add) append to the emoji entry.
     * Returns the new JSON string, or null when the result has no reactions left.
     * KHANDAQ (01.12.2026): the times of the group reactions (TIMES_KEY) stay as they are, last.
     */
    static String applyActor(final String reactionsJson, final String actor, final String emoji,
                             final boolean add)
    {
        try
        {
            JSONArray arr;
            try
            {
                arr = (reactionsJson == null || reactionsJson.isEmpty())
                      ? new JSONArray() : new JSONArray(reactionsJson);
            }
            catch (Exception e)
            {
                arr = new JSONArray();
            }
            final JSONArray out = new JSONArray();
            JSONObject target = null;
            JSONObject times = null;
            for (int i = 0; i < arr.length(); i++)
            {
                final JSONObject entry = arr.getJSONObject(i);
                if (entry.optJSONObject(TIMES_KEY) != null)
                {
                    times = entry;
                    continue;
                }
                final JSONArray actors = entry.getJSONArray("p");
                final JSONArray kept = new JSONArray();
                for (int j = 0; j < actors.length(); j++)
                {
                    final String a = actors.getString(j);
                    if (!actor.equals(a))
                    {
                        kept.put(a);
                    }
                }
                if (kept.length() > 0)
                {
                    final JSONObject ne = new JSONObject();
                    ne.put("e", entry.getString("e"));
                    ne.put("p", kept);
                    out.put(ne);
                    if (add && emoji.equals(entry.getString("e")))
                    {
                        target = ne;
                    }
                }
            }
            if (add && (target != null || out.length() < MAX_DISTINCT_EMOJI))
            {
                if (target == null)
                {
                    target = new JSONObject();
                    target.put("e", emoji);
                    target.put("p", new JSONArray());
                    out.put(target);
                }
                final JSONArray actors = target.getJSONArray("p");
                if (actors.length() < MAX_ACTORS_PER_EMOJI)
                {
                    actors.put(actor);
                }
            }
            if (times != null)
            {
                out.put(times);
            }
            return out.length() == 0 ? null : out.toString();
        }
        catch (Exception e)
        {
            Log.i(TAG, "applyActor:EE:" + e.getMessage());
            return reactionsJson;
        }
    }

    /**
     * KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 2.1): the reactions after a pick of {@code emoji} as ours, the one
     * rule of the bar of the menu, a tap on a chip and a double tap: ours goes wherever it was, then the pick goes on
     * unless it was ours already.
     */
    static String toggledOwn(final String reactionsJson, final String emoji)
    {
        return applyActor(reactionsJson, OWN_MARKER, emoji, !emoji.equals(actorEmoji(reactionsJson, OWN_MARKER)));
    }

    /** KHANDAQ (MSG-45): how many hold {@code emoji} on a message, ours counted; 0 when nobody does. */
    static int countOf(final String reactionsJson, final String emoji)
    {
        try
        {
            if (reactionsJson == null || reactionsJson.isEmpty())
            {
                return 0;
            }
            final JSONArray arr = new JSONArray(reactionsJson);
            for (int i = 0; i < arr.length(); i++)
            {
                final JSONObject entry = arr.getJSONObject(i);
                if (emoji.equals(entry.optString("e", null)))
                {
                    final JSONArray actors = entry.optJSONArray("p");
                    return (actors == null) ? 0 : actors.length();
                }
            }
        }
        catch (Exception ignored)
        {
        }
        return 0;
    }

    /**
     * KHANDAQ (01.12.2026): the time our next reaction on a message of a group goes with, in seconds: now, or a second
     * after the one our reaction before it on that message went with (sentBefore) when that is not older than now. The
     * members keep the newest reaction of each member by it (handleIncomingGroupReaction), and two of ours in one
     * second would be one to them. A time past the last second a packet carries is none: now goes then.
     */
    static long nextReactionTime(final long sentBefore, final long now)
    {
        return (sentBefore >= now && sentBefore < 0xFFFFFFFFL) ? sentBefore + 1 : now;
    }

    /** KHANDAQ (01.12.2026): {@link #nextReactionTime} for the message {@code messageKey} ("group:anchor"), kept. */
    static long nextGroupReactionTime(final String messageKey, final long now)
    {
        synchronized (GROUP_REACTIONS_SENT_AT)
        {
            final Long before = GROUP_REACTIONS_SENT_AT.remove(messageKey);
            final long time = nextReactionTime(before == null ? 0L : before, now);
            GROUP_REACTIONS_SENT_AT.put(messageKey, time);
            if (GROUP_REACTIONS_SENT_AT.size() > GROUP_REACTIONS_SENT_LIMIT)
            {
                final java.util.Iterator<String> oldest = GROUP_REACTIONS_SENT_AT.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
            return time;
        }
    }

    /** KHANDAQ (01.12.2026): the time of the actor's newest group reaction kept with the reactions; 0 for none. */
    static long groupReactionTime(final String reactionsJson, final String actor)
    {
        return keptTime(reactionsJson, TIMES_KEY, actor);
    }

    /**
     * KHANDAQ (MSG-46): when the actor's reaction as it stands now was given, as the reactions keep it (SHOWN_KEY), in
     * seconds; 0 for none.
     */
    static long groupReactionShownTime(final String reactionsJson, final String actor)
    {
        return keptTime(reactionsJson, SHOWN_KEY, actor);
    }

    /**
     * KHANDAQ (MSG-46, docs/MESSAGE-MENU.md section 3.6): the time the list of who reacted gives the actor's reaction,
     * in seconds: the one kept for it (SHOWN_KEY); for a reaction kept before this device kept that, the time of the
     * member's newest packet, never later than {@code nowSec}; 0 for none, a reaction of a client that sends no time
     * and came before, or one of a profile brought back from a copy, which keeps no times: never a guess.
     */
    static long groupReactionShownAt(final String reactionsJson, final String actor, final long nowSec)
    {
        try
        {
            if (reactionsJson == null || reactionsJson.isEmpty())
            {
                return 0;
            }
            return shownAt(timesEntry(new JSONArray(reactionsJson)), actor, nowSec);
        }
        catch (Exception ignored)
        {
        }
        return 0;
    }

    /** KHANDAQ (MSG-46): the entry of the times among {@code reactions}, the reactions read; null when none is kept. */
    @androidx.annotation.Nullable
    static JSONObject timesEntry(final JSONArray reactions)
    {
        for (int i = 0; i < reactions.length(); i++)
        {
            final JSONObject entry = reactions.optJSONObject(i);
            if (entry != null && entry.optJSONObject(TIMES_KEY) != null)
            {
                return entry;
            }
        }
        return null;
    }

    /**
     * KHANDAQ (MSG-46): {@link #groupReactionShownAt} by the entry of the times ({@link #timesEntry}, null for none),
     * read once for a whole list.
     */
    static long shownAt(@androidx.annotation.Nullable final JSONObject timesEntry, final String actor,
                        final long nowSec)
    {
        if (timesEntry == null)
        {
            return 0;
        }
        final JSONObject given = timesEntry.optJSONObject(SHOWN_KEY);
        final long shown = (given == null) ? 0 : given.optLong(actor, 0);
        if (shown > 0)
        {
            return shown;
        }
        final JSONObject sent = timesEntry.optJSONObject(TIMES_KEY);
        final long time = (sent == null) ? 0 : sent.optLong(actor, 0);
        return (time > 0) ? Math.min(time, nowSec) : 0;
    }

    /** KHANDAQ (MSG-46): the time under {@code key} (TIMES_KEY or SHOWN_KEY) kept for the actor; 0 for none. */
    private static long keptTime(final String reactionsJson, final String key, final String actor)
    {
        try
        {
            if (reactionsJson == null || reactionsJson.isEmpty())
            {
                return 0;
            }
            final JSONArray arr = new JSONArray(reactionsJson);
            for (int i = 0; i < arr.length(); i++)
            {
                final JSONObject entry = arr.getJSONObject(i);
                if (entry.optJSONObject(TIMES_KEY) != null)
                {
                    final JSONObject times = entry.optJSONObject(key);
                    return (times == null) ? 0 : times.optLong(actor, 0);
                }
            }
        }
        catch (Exception ignored)
        {
        }
        return 0;
    }

    /** KHANDAQ (MSG-46): now, in seconds, by this device's clock (a test's own where {@link #clockForTests} is set). */
    static long nowSeconds()
    {
        final java.util.function.LongSupplier clock = clockForTests;
        return (clock != null) ? clock.getAsLong() : System.currentTimeMillis() / 1000;
    }

    /**
     * KHANDAQ (MSG-46): the time the list of who reacted keeps for a reaction that came with the packet time
     * {@code sentAt} (0 for none) at {@code nowSec}: the packet's time, never later than now; now without one.
     */
    static long shownTimeOf(final long sentAt, final long nowSec)
    {
        return (sentAt > 0) ? Math.min(sentAt, nowSec) : nowSec;
    }

    /**
     * KHANDAQ (01.12.2026): the reactions with the time of the actor's newest group reaction, in seconds. Past
     * MAX_REACTION_TIMES the oldest time of another actor without a reaction now goes, else the oldest of another.
     */
    static String withGroupReactionTime(final String reactionsJson, final String actor, final long time)
    {
        return withGroupReactionTimes(reactionsJson, actor, time, 0);
    }

    /**
     * KHANDAQ (MSG-46): the reactions with the actor's times: {@code sentAt}, the time of their newest packet
     * (TIMES_KEY), and {@code shownAt}, when their reaction as it stands now was given (SHOWN_KEY); a time of 0 leaves
     * the one kept. The entry of the times always holds TIMES_KEY, empty too, by which applyActor and the others know
     * it. Past MAX_REACTION_TIMES actors timed, the times of the oldest other actor without a reaction now go, else
     * those of the oldest other, by the newer of the two times.
     */
    static String withGroupReactionTimes(final String reactionsJson, final String actor, final long sentAt,
                                         final long shownAt)
    {
        try
        {
            final JSONArray arr = (reactionsJson == null || reactionsJson.isEmpty())
                                  ? new JSONArray() : new JSONArray(reactionsJson);
            final JSONArray out = new JSONArray();
            final java.util.Set<String> shown = new java.util.HashSet<>();
            JSONObject times = null;
            JSONObject given = null;
            for (int i = 0; i < arr.length(); i++)
            {
                final JSONObject entry = arr.getJSONObject(i);
                final JSONObject kept = entry.optJSONObject(TIMES_KEY);
                if (kept != null)
                {
                    times = kept;
                    given = entry.optJSONObject(SHOWN_KEY);
                    continue;
                }
                final JSONArray actors = entry.getJSONArray("p");
                for (int j = 0; j < actors.length(); j++)
                {
                    shown.add(actors.getString(j));
                }
                out.put(entry);
            }
            if (times == null)
            {
                times = new JSONObject();
            }
            if (given == null)
            {
                given = new JSONObject();
            }
            if (sentAt != 0)
            {
                times.put(actor, sentAt);
            }
            if (shownAt != 0)
            {
                given.put(actor, shownAt);
            }
            final java.util.Set<String> timed = new java.util.HashSet<>();
            for (final java.util.Iterator<String> keys = times.keys(); keys.hasNext(); )
            {
                timed.add(keys.next());
            }
            for (final java.util.Iterator<String> keys = given.keys(); keys.hasNext(); )
            {
                timed.add(keys.next());
            }
            while (timed.size() > MAX_REACTION_TIMES)
            {
                String oldest = null;
                String oldestShown = null;
                for (final String key : timed)
                {
                    if (key.equals(actor))
                    {
                        continue;
                    }
                    final long age = Math.max(times.optLong(key), given.optLong(key));
                    if (shown.contains(key))
                    {
                        if (oldestShown == null
                            || age < Math.max(times.optLong(oldestShown), given.optLong(oldestShown)))
                        {
                            oldestShown = key;
                        }
                    }
                    else if (oldest == null || age < Math.max(times.optLong(oldest), given.optLong(oldest)))
                    {
                        oldest = key;
                    }
                }
                final String gone = (oldest != null) ? oldest : oldestShown;
                if (gone == null)
                {
                    break;
                }
                times.remove(gone);
                given.remove(gone);
                timed.remove(gone);
            }
            final JSONObject entry = new JSONObject();
            entry.put("e", "");
            entry.put("p", new JSONArray());
            entry.put(TIMES_KEY, times);
            if (given.length() > 0)
            {
                entry.put(SHOWN_KEY, given);
            }
            out.put(entry);
            return out.toString();
        }
        catch (Exception e)
        {
            Log.i(TAG, "withGroupReactionTimes:EE:" + e.getMessage());
            return reactionsJson;
        }
    }

    private static boolean validEmoji(final String emoji)
    {
        if (emoji == null || emoji.isEmpty())
        {
            return false;
        }
        return emoji.getBytes(StandardCharsets.UTF_8).length <= MAX_EMOJI_BYTES;
    }

    // =============================================================================================
    // 1:1
    // =============================================================================================

    static byte[] buildFriendReactionPacket(final String anchorHex, final byte anchorType, final long tsSec,
                                            final String emoji, final boolean add)
    {
        try
        {
            final byte[] hash = hexToBytes(anchorHex);
            final byte[] em = emoji.getBytes(StandardCharsets.UTF_8);
            if (hash == null || hash.length != 32 || em.length < 1 || em.length > MAX_EMOJI_BYTES)
            {
                return null;
            }
            final ByteArrayOutputStream out = new ByteArrayOutputStream(FRIEND_HEADER_LEN + em.length);
            out.write(PKT_MSG_REACTION);
            out.write(MAGIC_1);
            out.write(MAGIC_2);
            out.write(VERSION);
            out.write(anchorType);
            out.write(hash, 0, 32);
            writeU32BE(out, tsSec);
            out.write(add ? 1 : 0);
            out.write(em.length);
            out.write(em, 0, em.length);
            return out.toByteArray();
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * Can this row carry a NETWORK reaction (shared anchor exists)? Favorites are local-only. KHANDAQ (task 57, NOT-06):
     * a row from a push carries none: its sender still holds its message (PushRows).
     */
    static boolean friendRowAddressable(final Message m)
    {
        if (m == null || PushRows.isPushRow(m))
        {
            return false;
        }
        // text: anchored on the msgV3 hash; file/media/voice: on the symmetric tox file_id.
        if (m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value)
        {
            return m.msg_idv3_hash != null && m.msg_idv3_hash.length() == 64;
        }
        return friendFileRow(m);
    }

    /** A 1:1 file/media/voice row with a usable symmetric anchor. */
    private static boolean friendFileRow(final Message m)
    {
        return m != null
               && m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value
               && m.ft_id_anchor_hex != null && m.ft_id_anchor_hex.length() == 64;
    }

    /**
     * Toggle the OWN reaction on a 1:1 message (tap on a chip or the quick bar): same emoji
     * removes, a different one replaces. DB first, then wire (or reactions_pending for the flush).
     */
    static void toggleOwnFriendReaction(final Message m, final String emoji)
    {
        // KHANDAQ (task 27, docs/DESIGN-emoji.md): our own reaction is always one the rules offer.
        if (m == null || !validEmoji(emoji) || !KhandaqEmojiShown.offered(emoji))
        {
            return;
        }
        reaction_executor.execute(() -> {
            try
            {
                final boolean local_only = FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey)
                                           || !friendRowAddressable(m);
                final boolean add = !emoji.equals(actorEmoji(m.reactions, OWN_MARKER));
                final String newJson = toggledOwn(m.reactions, emoji);
                final boolean pending = !local_only;
                orma.updateMessage().idEq(m.id).
                        reactions(newJson).
                        reactions_pending(pending).
                        execute();
                m.reactions = newJson;
                m.reactions_pending = pending;
                HelperMessage.update_single_message(m, true);

                if (!local_only)
                {
                    final long friend_number =
                            HelperFriend.tox_friend_by_public_key__wrapper(m.tox_friendpubkey);
                    if (friend_number >= 0)
                    {
                        deliverFriendReaction(friend_number, m);
                        // KHANDAQ (0.2.64): a reaction added to the friend's message that could not go now wakes
                        // the friend once, with a preview of it, when they handed us their key (PushPreviewSender).
                        // A removed one never wakes, and the message's own wakes (sent_push) are not touched.
                        if (add && m.reactions_pending)
                        {
                            PushPreviewSender.wakeForFriendReaction(m, emoji, friendFileRow(m) ? m.ft_id_anchor_hex
                                                                                               : m.msg_idv3_hash);
                        }
                    }
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "toggleOwnFriendReaction:EE:" + e.getMessage());
            }
        });
    }

    /** Send the CURRENT own-reaction state of this row (add of the current emoji, or a remove). */
    private static void deliverFriendReaction(final long friend_number, final Message m)
    {
        try
        {
            final boolean isFile = friendFileRow(m);
            final String anchorHex = isFile ? m.ft_id_anchor_hex : m.msg_idv3_hash;
            final byte anchorType = isFile ? ANCHOR_MSG_ID_HASH : ANCHOR_MSGV3_HASH;
            final String own = actorEmoji(m.reactions, OWN_MARKER);
            final byte[] pkt = buildFriendReactionPacket(anchorHex,
                                                         anchorType,
                                                         System.currentTimeMillis() / 1000,
                                                         own != null ? own : REMOVE_PLACEHOLDER,
                                                         own != null);
            if (pkt == null)
            {
                orma.updateMessage().idEq(m.id).reactions_pending(false).execute();
                m.reactions_pending = false;
                return;
            }
            final int res = MainActivity.tox_friend_send_lossless_packet(friend_number, pkt, pkt.length);
            if (HelperFriend.is_friend_lossless_packet_send_ok(res))
            {
                orma.updateMessage().idEq(m.id).reactions_pending(false).execute();
                m.reactions_pending = false;
            }
            // not sent (offline / temporary): reactions_pending stays set → reconnect flush
        }
        catch (Exception e)
        {
            Log.i(TAG, "deliverFriendReaction:EE:" + e.getMessage());
        }
    }

    /** Deliver every pending reaction state for this friend — call when the friend comes online. */
    static void flushPendingReactionsForFriend(final long friend_number)
    {
        try
        {
            final String pubkey = HelperFriend.tox_friend_get_public_key__wrapper(friend_number);
            if (pubkey == null)
            {
                return;
            }
            final List<Message> pending = orma.selectFromMessage().
                    tox_friendpubkeyEq(pubkey).
                    reactions_pendingEq(true).
                    toList();
            if (pending == null)
            {
                return;
            }
            for (final Message m : pending)
            {
                deliverFriendReaction(friend_number, m);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "flushPendingReactionsForFriend:EE:" + e.getMessage());
        }
    }

    /** Incoming 1:1 reaction — called from the friend lossless packet dispatcher. */
    static void handleIncomingFriendReaction(final long friend_number, final byte[] data, final int length)
    {
        try
        {
            // KHANDAQ (2026-08-23): check the length BEFORE reading data[4], the way the group twin
            // below already does. Reading first meant a packet shorter than five bytes threw
            // ArrayIndexOutOfBoundsException, which the surrounding catch swallowed — the packet was
            // dropped, so nothing broke, but the bound was being enforced by an exception handler
            // rather than by the check written for it. That works until somebody narrows the catch.
            if (length < (FRIEND_HEADER_LEN + 1))
            {
                return;
            }

            final byte anchorType = data[4];
            if (data[1] != MAGIC_1 || data[2] != MAGIC_2
                || data[3] != VERSION
                || (anchorType != ANCHOR_MSGV3_HASH && anchorType != ANCHOR_MSG_ID_HASH))
            {
                return;
            }
            final boolean add = (data[41] == 1);
            final int emLen = data[42] & 0xFF;
            if (emLen < 1 || emLen > MAX_EMOJI_BYTES || length < (FRIEND_HEADER_LEN + emLen))
            {
                return;
            }
            final String emoji = new String(data, FRIEND_HEADER_LEN, emLen, StandardCharsets.UTF_8);
            final String hashHex = HelperGeneric.bytesToHex(data, 5, 32).toUpperCase(Locale.ENGLISH);
            final String senderPubkey = HelperFriend.tox_friend_get_public_key__wrapper(friend_number);
            if (senderPubkey == null || (add && !validEmoji(emoji)))
            {
                return;
            }

            Message m = null;
            try
            {
                // the friend may react to messages of EITHER direction in our shared chat.
                // text anchors on msg_idv3_hash; file/media/voice on the symmetric tox file_id.
                final List<Message> list = (anchorType == ANCHOR_MSG_ID_HASH)
                        ? orma.selectFromMessage().
                                ft_id_anchor_hexEq(hashHex).
                                tox_friendpubkeyEq(senderPubkey).
                                orderByIdDesc().
                                toList()
                        : orma.selectFromMessage().
                                msg_idv3_hashEq(hashHex).
                                tox_friendpubkeyEq(senderPubkey).
                                orderByIdDesc().
                                toList();
                if (list != null && !list.isEmpty())
                {
                    m = list.get(0);
                }
            }
            catch (Exception ignored)
            {
            }
            if (m == null)
            {
                // reactions never create state for unknown originals — silent drop
                return;
            }

            final String actor = senderPubkey.toUpperCase(Locale.ENGLISH);
            final String oldJson = m.reactions;
            final String before = actorEmoji(oldJson, actor);
            // KHANDAQ (#F6): a reaction packet can be re-delivered (offline re-flush on reconnect,
            // sender's reactions_pending re-send). A duplicate keeps the SAME json: do NOT re-write the DB or
            // re-fire the notification, otherwise the "liked your voice message" notice keeps re-arriving.
            // KHANDAQ (MSG-46, docs/DESIGN-chatlist-badges.md 2.1): a copy of the reaction the person shows is no new
            // one, also once ours came after it: their chip stays where it is (applyActor would put it after ours).
            final String newJson = (add && emoji.equals(before)) ? oldJson : applyActor(oldJson, actor, emoji, add);
            final boolean changed = (newJson == null) ? (oldJson != null) : !newJson.equals(oldJson);
            // KHANDAQ (MSG-46): only a reaction that shows anew marks the chat and notifies, as on iOS.
            final boolean given = add && !emoji.equals(before) && emoji.equals(actorEmoji(newJson, actor));
            if (changed)
            {
                orma.updateMessage().idEq(m.id).reactions(newJson).execute();
                m.reactions = newJson;
                HelperMessage.update_single_message(m, true);
                // KHANDAQ (task 19 B): the mark of the chat list, for a new reaction to a message of ours.
                // KHANDAQ (task 27, docs/DESIGN-emoji.md): a reaction the rules hide is kept, but neither marks the
                // chat nor notifies.
                ChatBadgeBook.friendReactionChanged(m, actor, given && KhandaqEmojiShown.offered(emoji) ? emoji : null);
            }

            if (given && KhandaqEmojiShown.offered(emoji))
            {
                notifyFriendReaction(m, senderPubkey, emoji, hashHex);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "handleIncomingFriendReaction:EE:" + e.getMessage());
        }
    }

    /** {@code anchorHex}: the anchor of the packet, upper-case hex, the event key of the reaction. */
    private static void notifyFriendReaction(final Message m, final String senderPubkey, final String emoji,
                                             final String anchorHex)
    {
        try
        {
            // KHANDAQ (0.2.64): only a reaction to a message of ours notifies (docs/PUSH_PREVIEWS.md): the friend
            // reacting to their own message is shown on it, no more.
            if (m.direction != 1)
            {
                return;
            }
            String friendname = null;
            try
            {
                final FriendList f = (FriendList) orma.selectFromFriendList().
                        tox_public_key_stringEq(senderPubkey).toList().get(0);
                if (ChatMute.isMutedNow(f.muted_until))
                {
                    return;
                }
                friendname = HelperFriend.friend_shown_name(f); // KHANDAQ (docs/NAMES.md §5): cleaned
            }
            catch (Exception ignored)
            {
            }
            // KHANDAQ (0.2.64): the words of a push preview of the same reaction (PushPreviewText), and its event
            // key, so that a reaction a push already told of does not sound again.
            final String body = reactionNotificationBody(emoji, PushPreviewSender.messageKind(m), m.text);
            HelperMsgNotification.change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value,
                                                          m.tox_friendpubkey, friendname, body, 0L, null,
                                                          PushPreviewSeen.forReaction(anchorHex, emoji));
        }
        catch (Exception e)
        {
            Log.i(TAG, "notifyFriendReaction:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (0.2.64): the body of the notification of a reaction to our message of this kind (text, voice, video,
     * photo or file, null when unknown), as the table of docs/PUSH_PREVIEWS.md has it.
     */
    private static String reactionNotificationBody(final String emoji, final String reactedKind,
                                                   final String reactedText)
    {
        final PushPreviewPayload p = PushPreviewPayload.reaction(emoji, reactedKind,
                                                                 PushPreviewSender.previewText(reactedText), null,
                                                                 null, 0L);
        return PushPreviewText.reactionBody(p, PushPreviewReceiver.labels(MainActivity.context_s));
    }

    // =============================================================================================
    // NGC groups
    // =============================================================================================

    static byte[] buildGroupReactionPacket(final byte anchorType, final String anchorHex,
                                           final String authorPubkeyHex, final long tsSec,
                                           final String emoji, final boolean add)
    {
        try
        {
            final byte[] anchor = hexToBytes(anchorHex);
            final byte[] author = hexToBytes(authorPubkeyHex);
            final byte[] em = emoji.getBytes(StandardCharsets.UTF_8);
            if (anchor == null || anchor.length < 4 || anchor.length > 32
                || author == null || author.length != 32
                || em.length < 1 || em.length > MAX_EMOJI_BYTES)
            {
                return null;
            }
            final ByteArrayOutputStream out = new ByteArrayOutputStream(NGC_HEADER_LEN + em.length);
            out.write(0x66);
            out.write(0x77);
            out.write(0x88);
            out.write(0x11);
            out.write(0x34);
            out.write(0x35);
            out.write(VERSION);
            out.write(NGC_PKT_MSG_REACTION);
            out.write(anchorType);
            out.write(anchor, 0, anchor.length);
            for (int i = anchor.length; i < 32; i++)
            {
                out.write(0); // zero-pad the 4-byte message_id anchor to the fixed 32-byte field
            }
            out.write(author, 0, 32);
            writeU32BE(out, tsSec);
            out.write(add ? 1 : 0);
            out.write(em.length);
            out.write(em, 0, em.length);
            return out.toByteArray();
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * KHANDAQ (0.2.63): the author a group reaction packet names for its anchor, upper-case hex, or null when the
     * anchor stands on its own and the packet names nobody.
     *
     * A file anchor (type 2) is the 32-byte hash of the transfer, unique on its own. iOS up to 0.2.62 leaves the
     * author of such an anchor zero, so a reaction from an iPhone on a group file matched no row here and was
     * dropped: the hash alone has to find it. A text anchor (type 1) is a 4-byte toxcore message id, unique only
     * together with its author, so its author is returned as it is, zero or not, and a zero one matches nothing.
     */
    static String groupReactionAuthor(final byte anchorType, final byte[] data)
    {
        if (data == null || data.length < NGC_AUTHOR_OFFSET + 32)
        {
            return null;
        }
        boolean zero = true;
        for (int i = NGC_AUTHOR_OFFSET; i < NGC_AUTHOR_OFFSET + 32; i++)
        {
            if (data[i] != 0)
            {
                zero = false;
                break;
            }
        }
        if (zero && anchorType == ANCHOR_MSG_ID_HASH)
        {
            return null;
        }
        return bytesToHexUpper(data, NGC_AUTHOR_OFFSET, 32);
    }

    /** Shared anchor for a group row: text → message_id_tox (type 1), file → msg_id_hash (type 2). */
    private static byte groupAnchorType(final GroupMessage gm)
    {
        if (gm.message_id_tox != null && gm.message_id_tox.length() == 8
            && !HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(gm.message_id_tox))
        {
            return ANCHOR_MSGV3_HASH; // = 1: 4-byte message_id in the first anchor bytes
        }
        if (gm.msg_id_hash != null && gm.msg_id_hash.length() == 64)
        {
            return ANCHOR_MSG_ID_HASH;
        }
        return 0;
    }

    static boolean groupRowAddressable(final GroupMessage gm)
    {
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): a row of a caption that came in the fields of its file's
        // BEGIN or record has no id, and a reaction to it goes to its file (toggleOwnGroupReaction).
        return gm != null && gm.private_message == 0
               && ((groupAnchorType(gm) != 0) || GroupBeginCaption.namesItsFile(gm))
               && gm.tox_group_peer_pubkey != null && gm.tox_group_peer_pubkey.length() == 64;
    }

    /** Toggle the OWN reaction on a group message and broadcast it (best effort, like edits). */
    static void toggleOwnGroupReaction(final GroupMessage gm, final String emoji)
    {
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): a reaction to a row of such a caption is one to its file.
        if (GroupBeginCaption.isCaptionRow(gm))
        {
            toggleOwnGroupReaction(GroupBeginCaption.fileOf(gm), emoji);
            return;
        }
        // KHANDAQ (task 27): our own reaction is always one the rules offer.
        if (gm == null || !validEmoji(emoji) || !KhandaqEmojiShown.offered(emoji))
        {
            return;
        }
        // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): a chip under a message of a group we left changes
        // nothing: the reaction was kept here as one waiting to go (reactions_pending), and went nowhere; nor of an
        // observer, whose reaction toxcore refuses (HelperGroup.group_may_react).
        if (!HelperGroup.group_may_react(gm.group_identifier))
        {
            return;
        }
        reaction_executor.execute(() -> {
            try
            {
                final boolean add = !emoji.equals(actorEmoji(gm.reactions, OWN_MARKER));
                final String newJson = toggledOwn(gm.reactions, emoji);
                // KHANDAQ (MSG-46): ours given now, for the list of who reacted.
                final String kept = add ? withGroupReactionTimes(newJson, OWN_MARKER, 0, nowSeconds()) : newJson;
                final boolean addressable = groupRowAddressable(gm);
                orma.updateGroupMessage().idEq(gm.id).
                        reactions(kept).
                        reactions_pending(addressable).
                        execute();
                gm.reactions = kept;
                gm.reactions_pending = addressable;
                updateGroupMessageInUi(gm);

                if (!addressable)
                {
                    return;
                }
                final long group_number = HelperGroup.tox_group_by_groupid__wrapper(gm.group_identifier);
                if (group_number < 0)
                {
                    return;
                }
                final byte anchorType = groupAnchorType(gm);
                final String anchorHex = (anchorType == ANCHOR_MSG_ID_HASH)
                                         ? gm.msg_id_hash : gm.message_id_tox;
                final String own = actorEmoji(gm.reactions, OWN_MARKER);
                // KHANDAQ (01.12.2026): each of ours on a message goes after the one before it, two quick taps in one
                // second too: the members keep the newest of each member by its time.
                final long time = nextGroupReactionTime(gm.group_identifier + ":" + anchorHex,
                                                        System.currentTimeMillis() / 1000);
                final byte[] pkt = buildGroupReactionPacket(anchorType, anchorHex,
                                                            gm.tox_group_peer_pubkey,
                                                            time,
                                                            own != null ? own : REMOVE_PLACEHOLDER,
                                                            own != null);
                if (pkt == null)
                {
                    return;
                }
                final int res = MainActivity.tox_group_send_custom_packet(group_number, 1, pkt, pkt.length);
                if (HelperGroup.is_ngc_custom_packet_send_ok(res))
                {
                    orma.updateGroupMessage().idEq(gm.id).reactions_pending(false).execute();
                    gm.reactions_pending = false;
                }
                // KHANDAQ (0.2.64): the broadcast misses an author who is offline. When the author is a friend who
                // told us their presence in this group and handed us their key, an added reaction wakes them once,
                // with a preview (PushPreviewSender). The event key is the anchor as it went out.
                if (add && (gm.direction == 0))
                {
                    PushPreviewSender.wakeForGroupReaction(gm, emoji, bytesToHexUpper(pkt, NGC_ANCHOR_OFFSET, 32));
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "toggleOwnGroupReaction:EE:" + e.getMessage());
            }
        });
    }

    /** Incoming NGC reaction — called from the group custom packet dispatcher AFTER the magic check. */
    static void handleIncomingGroupReaction(final long group_number, final long peer_id, final byte[] data,
                                            final int length)
    {
        try
        {
            if (length < (NGC_HEADER_LEN + 1))
            {
                return;
            }
            final byte anchorType = data[8];
            final boolean add = (data[77] == 1);
            final int emLen = data[78] & 0xFF;
            if (emLen < 1 || emLen > MAX_EMOJI_BYTES || length < (NGC_HEADER_LEN + emLen))
            {
                return;
            }
            final String emoji = new String(data, NGC_HEADER_LEN, emLen, StandardCharsets.UTF_8);
            final String senderPubkey =
                    HelperGroup.tox_group_peer_get_public_key__wrapper(group_number, peer_id);
            final String groupIdentifier = HelperGroup.tox_group_by_groupnum__wrapper(group_number);
            if (senderPubkey == null || groupIdentifier == null || (add && !validEmoji(emoji)))
            {
                return;
            }
            // drop own echoes (history relays may bounce our own packet back)
            String self = null;
            try
            {
                self = MainActivity.tox_group_self_get_public_key(group_number);
                if (self != null && self.equalsIgnoreCase(senderPubkey))
                {
                    return;
                }
            }
            catch (Exception ignored)
            {
            }
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 32): nor a reaction while its sender is banned here.
            if (!GroupModeration.admitsLive(groupIdentifier, senderPubkey, GroupModerationRules.WHAT_REACTION, null))
            {
                return;
            }
            // null only for a file anchor with a zero author (iOS up to 0.2.62): the hash finds it alone
            final String authorPubkey = groupReactionAuthor(anchorType, data);

            GroupMessage gm = null;
            try
            {
                if (anchorType == ANCHOR_MSGV3_HASH)
                {
                    final String messageIdHex =
                            HelperGeneric.bytesToHex(data, 9, 4).toLowerCase(Locale.ENGLISH);
                    if (HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(messageIdHex))
                    {
                        return;
                    }
                    final List<GroupMessage> list = orma.selectFromGroupMessage().
                            group_identifierWithIdEq(groupIdentifier).
                            tox_group_peer_pubkeyWithIdEq(authorPubkey).
                            message_id_toxEq(messageIdHex).
                            orderByIdDesc().
                            toList();
                    if (list != null && !list.isEmpty())
                    {
                        gm = list.get(0);
                    }
                }
                else if (anchorType == ANCHOR_MSG_ID_HASH)
                {
                    final String msgIdHashHex =
                            HelperGeneric.bytesToHex(data, 9, 32).toUpperCase(Locale.ENGLISH);
                    GroupMessage query = orma.selectFromGroupMessage().
                            group_identifierEq(groupIdentifier).
                            msg_id_hashEq(msgIdHashHex);
                    if (authorPubkey != null)
                    {
                        query = query.tox_group_peer_pubkeyEq(authorPubkey);
                    }
                    final List<GroupMessage> list = query.orderByIdDesc().toList();
                    if (list != null && !list.isEmpty())
                    {
                        gm = list.get(0);
                    }
                }
            }
            catch (Exception ignored)
            {
            }
            if (gm == null)
            {
                // reactions never create state for unknown originals — silent drop
                return;
            }
            // KHANDAQ (23.12.2026): a private message of the group takes no reaction from the group, as none goes for
            // one from here (groupRowAddressable): a reaction that names one (from another client, or a build before
            // the rule) changes nothing and tells nobody, as an edit or a delete for everyone that names one.
            if (gm.private_message != 0)
            {
                return;
            }
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 4): one that names a later part of a whole, as a client
            // before this version may send one, stands on the whole, at its first part.
            gm = GroupWholeBook.standsOn(gm);

            final String actor = senderPubkey.toUpperCase(Locale.ENGLISH);
            final String oldJson = gm.reactions;
            // KHANDAQ (01.12.2026): the packet carries the state and the time it was sent, and toxcore may hand it
            // over again later, after newer ones of the member and after a restart. The newest of each member wins:
            // one sent before the newest kept changes nothing, nor does a copy of the newest, its second and its
            // state. Another state in that second goes as it came: a build before 01.12.2026 sends two quick taps in
            // one second, which a build since never does (nextGroupReactionTime). A time of 0 is none.
            final long time = readU32BE(data, NGC_TIME_OFFSET);
            final long keptTime = (time != 0) ? groupReactionTime(oldJson, actor) : 0;
            if (time != 0 && time < keptTime)
            {
                return;
            }
            final boolean sameSecond = (time != 0) && (time == keptTime);
            final String before = actorEmoji(oldJson, actor);
            if (sameSecond && java.util.Objects.equals(add ? emoji : null, before))
            {
                return;
            }
            // KHANDAQ (MSG-46, design/DESIGN.md "Who reacted"): a newer packet of the reaction the member shows is no
            // new reaction: the member stays where they are under its emoji, and its chip where it is; only the time
            // of the packet is kept (sentAt).
            final String applied = (add && emoji.equals(before)) ? oldJson : applyActor(oldJson, actor, emoji, add);
            // KHANDAQ (audit #17): NGC reaction packets are best-effort broadcast AND re-broadcast/history-
            // relayed, so the same packet arrives more than once. applyActor is idempotent, so a duplicate
            // yields the SAME json — mirror the 1:1 path (#F6) and skip the redundant DB/UI write and,
            // crucially, the repeated group notification.
            // KHANDAQ (01.12.2026): changed is what shows; stored also takes a newer time of the same reaction,
            // which notifies nobody.
            final boolean changed = (applied == null) ? (oldJson != null) : !applied.equals(oldJson);
            // KHANDAQ (MSG-46): a reaction given, one that shows anew, takes the time the list of who reacted shows
            // (SHOWN_KEY). A copy of it, a newer packet of the same reaction and an emoji the message has no room for
            // leave the one kept.
            final boolean given = add && !emoji.equals(before) && emoji.equals(actorEmoji(applied, actor));
            final long sentAt = (time != 0 && !sameSecond) ? time : 0;
            final long shownAt = given ? shownTimeOf(time, nowSeconds()) : 0;
            final String newJson = (sentAt != 0 || shownAt != 0)
                                   ? withGroupReactionTimes(applied, actor, sentAt, shownAt) : applied;
            final boolean stored = (newJson == null) ? (oldJson != null) : !newJson.equals(oldJson);
            if (stored)
            {
                orma.updateGroupMessage().idEq(gm.id).reactions(newJson).execute();
                gm.reactions = newJson;
                updateGroupMessageInUi(gm);
            }

            // KHANDAQ (0.2.64): only a reaction to a message of ours notifies (docs/PUSH_PREVIEWS.md): one we
            // sent, or one under our own key in this group (a row that came back from the group's history).
            final boolean ours = (gm.direction == 1)
                                 || (self != null && self.equalsIgnoreCase(gm.tox_group_peer_pubkey));
            if (changed)
            {
                // KHANDAQ (task 19 B): the mark of the chat list, for a new reaction to a message of ours.
                // KHANDAQ (task 27): a reaction the rules hide neither marks the chat nor notifies.
                // KHANDAQ (MSG-46): only a reaction that shows anew marks it, as only it notifies (below); one that
                // goes takes its mark, a member's taken away by an emoji the message has no room for too.
                ChatBadgeBook.groupReactionChanged(gm, ours, actor,
                                                   given && KhandaqEmojiShown.offered(emoji) ? emoji : null);
            }
            if (given && ours)
            {
                // KHANDAQ (task 27): a reaction the rules hide does not notify.
                if (KhandaqEmojiShown.offered(emoji))
                {
                    notifyGroupReaction(groupIdentifier, senderPubkey, emoji, gm,
                                        bytesToHexUpper(data, NGC_ANCHOR_OFFSET, 32));
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "handleIncomingGroupReaction:EE:" + e.getMessage());
        }
    }

    /** {@code anchorHex}: the anchor of the packet, upper-case hex, the event key of the reaction. */
    private static void notifyGroupReaction(final String groupIdentifier, final String senderPubkey,
                                            final String emoji, final GroupMessage gm, final String anchorHex)
    {
        try
        {
            // an open chat of the same group suppresses the banner (mirror of the text callsites)
            try
            {
                if (MainActivity.group_message_list_activity != null
                    && MainActivity.group_message_list_activity.get_current_group_id() != null
                    && MainActivity.group_message_list_activity.get_current_group_id().
                        equalsIgnoreCase(groupIdentifier))
                {
                    return;
                }
            }
            catch (Exception ignored)
            {
            }
            String groupname = null;
            try
            {
                final GroupDB group_temp = (GroupDB) orma.selectFromGroupDB().
                        group_identifierEq(groupIdentifier.toLowerCase(Locale.ENGLISH)).toList().get(0);
                if (ChatMute.isMutedNow(group_temp.muted_until))
                {
                    return;
                }
                groupname = group_temp.name;
            }
            catch (Exception ignored)
            {
            }
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 67): nor one on a message of a topic muted here.
            if (ForumTopicNotify.holdsBack(groupIdentifier, gm.forum_topic, false))
            {
                return;
            }
            if (HelperGroup.group_notification_silent_peer_get(groupIdentifier, senderPubkey))
            {
                return;
            }
            // KHANDAQ (parity GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 4): a reaction of a member hidden
            // here is kept and not told; Only when someone mentions you lets a reaction to ours through (GRP-08).
            if (GroupHiddenMembers.isHidden(groupIdentifier, senderPubkey))
            {
                return;
            }
            // KHANDAQ (0.2.64): the words of a push preview of the same reaction, and its event key, so that a
            // reaction a push already told of does not sound again. KHANDAQ (SEC-05, A1; DESIGN-spaces.md 9.2): who
            // reacted goes as the member, whose name the notification and the band put first at Normal only, "name:
            // body" as the table of docs/PUSH_PREVIEWS.md has it for a group; No sender name says nothing of them.
            final String body = reactionNotificationBody(emoji, PushPreviewSender.messageKind(gm), gm.text);
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 61): in the notification of the place where the
            // message it reacts to stands.
            HelperMsgNotification.change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value,
                                                          ForumTopicPlace.chatIdOfRow(gm), groupname, body, 0L,
                                                          senderPubkey,
                                                          PushPreviewSeen.forReaction(anchorHex, emoji));
        }
        catch (Exception e)
        {
            Log.i(TAG, "notifyGroupReaction:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (MSG-07): our reactions in the group that never went (reactions_pending) taken off: an observer's,
     * which toxcore refuses, stood under the messages as ours though nobody got them, and nothing sends them again.
     * Called when we are an observer in the group (made one, or found one as the group connects); the members'
     * reactions stay. Returns how many messages changed.
     */
    static int dropOwnUnsentGroupReactions(final String groupIdentifier)
    {
        int changed = 0;
        try
        {
            final List<GroupMessage> rows = orma.selectFromGroupMessage()
                    .group_identifierEq(groupIdentifier.toLowerCase(Locale.ROOT))
                    .reactions_pendingEq(true)
                    .toList();
            for (final GroupMessage gm : rows)
            {
                final String own = actorEmoji(gm.reactions, OWN_MARKER);
                final String json = (own == null) ? gm.reactions : applyActor(gm.reactions, OWN_MARKER, own, false);
                orma.updateGroupMessage().idEq(gm.id).reactions(json).reactions_pending(false).execute();
                gm.reactions = json;
                gm.reactions_pending = false;
                updateGroupMessageInUi(gm);
                changed++;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "dropOwnUnsentGroupReactions:EE:" + e.getMessage());
        }
        return changed;
    }

    /** {@link #dropOwnUnsentGroupReactions} on the thread of the reactions, after what waits there. */
    static void dropOwnUnsentGroupReactionsLater(final String groupIdentifier)
    {
        if (groupIdentifier == null)
        {
            return;
        }
        reaction_executor.execute(() -> {
            final int changed = dropOwnUnsentGroupReactions(groupIdentifier);
            if (changed > 0)
            {
                Log.i(TAG, "an observer's reactions that never went: " + changed + " taken off");
            }
        });
    }

    private static void updateGroupMessageInUi(final GroupMessage gm)
    {
        try
        {
            if ((MainActivity.group_message_list_fragment == null)
                || (!gm.group_identifier.equals(MainActivity.group_message_list_fragment.current_group_id)))
            {
                return;
            }
            final GroupMessage gm2 = gm;
            final Runnable myRunnable = () -> {
                try
                {
                    MainActivity.group_message_list_fragment.modify_message(gm2);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            };
            if (MainActivity.main_handler_s != null)
            {
                MainActivity.main_handler_s.post(myRunnable);
            }
        }
        catch (Exception ignored)
        {
        }
    }

    // =============================================================================================
    // selection-toolbar entry points (mirror HelperMessageEdit)
    // =============================================================================================

    /** Gate for the "React" menu item: exactly one message that can hold a reaction. */
    static boolean canReactToCurrentSelection()
    {
        try
        {
            if (MainActivity.selected_messages.size() == 1)
            {
                final long id = MainActivity.selected_messages.iterator().next();
                final List<Message> rows = orma.selectFromMessage().idEq(id).toList();
                if (rows == null || rows.isEmpty())
                {
                    return false;
                }
                // KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 2.2): the lines a double tap reacts on, the one rule
                // (QuickReaction.takes): Saved Messages, here only, and a text or a file with its id, which a packet
                // can name. A file of a person without its id took a reaction here only before, which no one else
                // ever saw (D10). The bar of Select stays with its message, so nothing counts as being chosen here.
                return QuickReaction.takes(rows.get(0), false);
            }
            if (MainActivity.selected_group_messages.size() == 1)
            {
                final long id = MainActivity.selected_group_messages.iterator().next();
                final List<GroupMessage> rows = orma.selectFromGroupMessage().idEq(id).toList();
                if (rows == null || rows.isEmpty())
                {
                    return false;
                }
                // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): none in a group we left; and none of an
                // observer, whose reaction toxcore never sends (HelperGroup.group_may_react). KHANDAQ (MSG-45): the
                // rule of the double tap too (QuickReaction.takes).
                return QuickReaction.takes(rows.get(0), false);
            }
        }
        catch (Exception ignored)
        {
        }
        return false;
    }

    static void reactSelectedDirectMessage(final android.content.Context context)
    {
        try
        {
            if (MainActivity.selected_messages.size() != 1)
            {
                return;
            }
            final long id = MainActivity.selected_messages.iterator().next();
            final List<Message> rows = orma.selectFromMessage().idEq(id).toList();
            if (rows != null && !rows.isEmpty())
            {
                final Message m = rows.get(0);
                showQuickReactionDialog(context, actorEmoji(m.reactions, OWN_MARKER),
                                        emoji -> toggleOwnFriendReaction(m, emoji));
            }
        }
        catch (Exception ignored)
        {
        }
    }

    static void reactSelectedGroupMessage(final android.content.Context context)
    {
        try
        {
            if (MainActivity.selected_group_messages.size() != 1)
            {
                return;
            }
            final long id = MainActivity.selected_group_messages.iterator().next();
            final List<GroupMessage> rows = orma.selectFromGroupMessage().idEq(id).toList();
            if (rows != null && !rows.isEmpty())
            {
                final GroupMessage gm = rows.get(0);
                showQuickReactionDialog(context, actorEmoji(gm.reactions, OWN_MARKER),
                                        emoji -> toggleOwnGroupReaction(gm, emoji));
            }
        }
        catch (Exception ignored)
        {
        }
    }

    // KHANDAQ (testers' ideas, 0.2.67): the reaction bar over a message held down (AirReactionBar) reads and
    // toggles the reaction of one message by its id, a 1:1 row or a group row.

    /** Our emoji on that message, null when we have none on it (or the row is gone). */
    static String ownEmojiOf(final boolean group, final long id)
    {
        try
        {
            if (group)
            {
                final List<GroupMessage> rows = orma.selectFromGroupMessage().idEq(id).toList();
                return (rows == null || rows.isEmpty()) ? null : actorEmoji(rows.get(0).reactions, OWN_MARKER);
            }
            final List<Message> rows = orma.selectFromMessage().idEq(id).toList();
            return (rows == null || rows.isEmpty()) ? null : actorEmoji(rows.get(0).reactions, OWN_MARKER);
        }
        catch (Exception e)
        {
            Log.i(TAG, "ownEmojiOf:EE:" + e.getMessage());
        }
        return null;
    }

    /**
     * A pick on the bar: that reaction goes on the message, or comes off when it is already ours, as a pick in
     * the dialog does. The row is read at the tap, so reactions that came in while the bar was up are kept.
     */
    static void toggleOwnReaction(final boolean group, final long id, final String emoji)
    {
        try
        {
            if (group)
            {
                final List<GroupMessage> rows = orma.selectFromGroupMessage().idEq(id).toList();
                if (rows != null && !rows.isEmpty())
                {
                    toggleOwnGroupReaction(rows.get(0), emoji);
                }
                return;
            }
            final List<Message> rows = orma.selectFromMessage().idEq(id).toList();
            if (rows != null && !rows.isEmpty())
            {
                toggleOwnFriendReaction(rows.get(0), emoji);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "toggleOwnReaction:EE:" + e.getMessage());
        }
    }

    interface OnReactionPicked
    {
        void onPicked(String emoji);
    }

    /** Horizontal quick-bar dialog; the actor's current emoji is highlighted (tap = remove). */
    static void showQuickReactionDialog(final android.content.Context context, final String currentEmoji,
                                        final OnReactionPicked cb)
    {
        try
        {
            final float d = context.getResources().getDisplayMetrics().density;
            final android.widget.LinearLayout row = new android.widget.LinearLayout(context);
            row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            final int pad = (int) (10 * d);
            row.setPadding(pad, pad, pad, pad);

            final android.widget.HorizontalScrollView scroll =
                    new android.widget.HorizontalScrollView(context);
            // KHANDAQ (release 0.2.40, found by QA on real phones): the row must be allowed to be
            // WIDER than the viewport, or there is nothing to scroll and the last emoji is simply
            // clipped off.
            //
            // HorizontalScrollView extends FrameLayout, whose generateDefaultLayoutParams() returns
            // MATCH_PARENT. addView(row) therefore pinned the row to the dialog's width: the first
            // six emoji took their natural size and the seventh got whatever was left — 30px of 96
            // on a 720px screen, 27px of 147 on a 1080px one. One of the seven offered reactions was
            // unpickable on every device, and the bar could not be scrolled to reach it because the
            // content never exceeded the viewport.
            scroll.addView(row, new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
            // Nothing to fill: the row sizes itself to its content and scrolls when it overflows.
            scroll.setFillViewport(false);
            // The scrollbar stays ON. Hiding it removed the only hint that there is more to the
            // right, and QA measured the result: the bar opens showing six of seven emoji and the
            // seventh is reachable only by a swipe nobody is told about. Scrolling is the fallback;
            // the sizing below is what should normally make it unnecessary.
            scroll.setHorizontalScrollBarEnabled(true);

            final androidx.appcompat.app.AlertDialog dialog = new ScreenshotGuard.DialogBuilder(context).
                    setView(scroll).create();

            for (final String emoji : quickReactions())
            {
                final android.widget.TextView tv = new android.widget.TextView(context);
                tv.setText(emoji);
                // KHANDAQ (release 0.2.40): sized so all seven fit without scrolling on an ordinary
                // phone. Measured on a 1080px device: at 30sp with 8dp side padding the row came to
                // 1083px against a 936px viewport, so the seventh emoji sat outside it and the bar
                // had to be swiped to reach it. 26sp with 4dp side padding brings the row inside the
                // viewport on both the 720px and 1080px devices QA used, while staying comfortably
                // above the ~48dp minimum touch target.
                tv.setTextSize(26);
                final int p = (int) (4 * d);
                final int pv = (int) (6 * d);
                tv.setPadding(p, pv, p, pv);
                tv.setMinWidth((int) (44 * d));
                tv.setGravity(android.view.Gravity.CENTER);
                if (emoji.equals(currentEmoji))
                {
                    // KHANDAQ (task 56, APP-15): the reaction given is marked in the selected role of the palette in
                    // force, and a screen reader says it is the chosen one, which the colour alone did not tell.
                    tv.setBackgroundColor(AirUi.color(context, R.color.kq_selected));
                    tv.setSelected(true);
                }
                tv.setOnClickListener(v -> {
                    try
                    {
                        dialog.dismiss();
                    }
                    catch (Exception ignored)
                    {
                    }
                    cb.onPicked(emoji);
                });
                row.addView(tv);
            }
            AirUi.showDialog(context, dialog, false);
        }
        catch (Exception e)
        {
            Log.i(TAG, "showQuickReactionDialog:EE:" + e.getMessage());
        }
    }

    // =============================================================================================
    // helpers
    // =============================================================================================

    private static void writeU32BE(final ByteArrayOutputStream out, final long v)
    {
        out.write((int) ((v >> 24) & 0xff));
        out.write((int) ((v >> 16) & 0xff));
        out.write((int) ((v >> 8) & 0xff));
        out.write((int) (v & 0xff));
    }

    private static long readU32BE(final byte[] data, final int off)
    {
        return ((long) (data[off] & 0xff) << 24)
               | ((long) (data[off + 1] & 0xff) << 16)
               | ((long) (data[off + 2] & 0xff) << 8)
               | ((long) (data[off + 3] & 0xff));
    }

    private static final char[] HEX_UPPER = "0123456789ABCDEF".toCharArray();

    /**
     * Upper-case hex of len bytes from start. HelperGeneric.bytesToHex does the same through MainActivity, whose
     * static setup needs a device, so the JVM tests could not call a parser built on it.
     */
    private static String bytesToHexUpper(final byte[] data, final int start, final int len)
    {
        final char[] out = new char[len * 2];
        for (int i = 0; i < len; i++)
        {
            final int v = data[start + i] & 0xFF;
            out[i * 2] = HEX_UPPER[v >>> 4];
            out[i * 2 + 1] = HEX_UPPER[v & 0x0F];
        }
        return new String(out);
    }

    private static byte[] hexToBytes(final String hex)
    {
        if (hex == null || (hex.length() % 2) != 0)
        {
            return null;
        }
        try
        {
            final int len = hex.length() / 2;
            final byte[] out = new byte[len];
            for (int i = 0; i < len; i++)
            {
                out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
            }
            return out;
        }
        catch (Exception e)
        {
            return null;
        }
    }
}
