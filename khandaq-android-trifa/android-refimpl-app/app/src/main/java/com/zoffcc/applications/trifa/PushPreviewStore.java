package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * KHANDAQ (0.2.64): where push previews keep what they know (docs/PUSH_PREVIEWS.md): this installation's master key
 * M, the K each contact handed us, the group presence and group wake set each contact announced, and the chats muted
 * on this device.
 * All of it is in app-private SharedPreferences, which the push handler can read in a process that has not opened
 * the database. The logic takes the SharedPreferences, so that the unit tests run it on memory.
 */
final class PushPreviewStore
{
    static final String PREFS_MASTER = "khandaq_push_preview";
    static final String KEY_MASTER = "master";
    static final String PREFS_PEERS = "khandaq_push_preview_peers";
    static final String PREFS_PRESENCE = "khandaq_group_presence";
    /**
     * KHANDAQ (0.2.69, group message wakes): the 190/03 set each contact sent, the groups whose messages may wake it,
     * kept as its 190/02 set is (key = its public key, value = comma-joined 32-hex).
     */
    static final String PREFS_WAKE = "khandaq_group_wake";
    /**
     * The chats whose notifications are off on this device (FriendList and GroupDB notification_silent), copied
     * out of the database for the push handler, which must not open it.
     */
    static final String PREFS_MUTED = "khandaq_push_preview_muted";
    /** The chats muted for good, as version 1 kept them: written still, for a downgrade. */
    static final String KEY_MUTED = "chats";
    /**
     * KHANDAQ (sounds v2, 30.11): every muted chat with its muted_until, "KEY:until" (docs/SOUNDS.md, rule 13), so that
     * a push for a chat muted for a time is held back until the time passes. Until it is first written, the set of
     * version 1 says which chats are muted for good.
     */
    static final String KEY_MUTED_UNTIL = "chats_until";
    /** KHANDAQ (sounds v2, 30.11): each chat's own sound (rule 10). */
    static final String KEY_CHAT_SOUND = "chats_sound";
    /**
     * The contacts this device handed its K to and still has: the only senders whose previews it shows. Someone
     * deleted or blocked keeps the K they were given (and the wake URL), and without this list their wakes would
     * still put their name and words on the lock screen.
     */
    static final String PREFS_ALLOWED = "khandaq_push_preview_allowed";
    static final String KEY_ALLOWED = "senders";
    /**
     * Every file this store, PushPreviewSeen and PushRows write, for a profile that is wiped. KHANDAQ (task 57): the
     * texts' previews that wait for their chats go with it.
     */
    private static final String[] ALL_PREFS = {PREFS_MASTER, PREFS_PEERS, PREFS_PRESENCE, PREFS_WAKE, PREFS_MUTED,
                                               PREFS_ALLOWED, PushPreviewSeen.PREFS_SEEN, PushRows.PREFS};
    private static final Object ALLOWED_LOCK = new Object();

    private static final Object MASTER_LOCK = new Object();

    private PushPreviewStore()
    {
    }

    /** Previews need ChaCha20-Poly1305, which Android has from 9 (API 28) on. */
    static boolean supported()
    {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P;
    }

    private static SharedPreferences prefs(final Context context, final String name)
    {
        return context.getSharedPreferences(name, Context.MODE_PRIVATE);
    }

    // ---- this installation's master key ----

    /** M, made and stored on first use; null when it cannot be stored. Never on the main thread: it commits. */
    static byte[] masterKey(final Context context)
    {
        return context == null ? null : masterKey(prefs(context, PREFS_MASTER), true);
    }

    /** M when there is one; the push handler never makes one, since a new M opens nothing that came before. */
    static byte[] existingMasterKey(final Context context)
    {
        return context == null ? null : masterKey(prefs(context, PREFS_MASTER), false);
    }

    static byte[] masterKey(final SharedPreferences prefs, final boolean create)
    {
        synchronized (MASTER_LOCK)
        {
            final byte[] stored = PushPreviewCrypto.unhex(prefs.getString(KEY_MASTER, null), PushPreviewCrypto.KEY_BYTES);
            if (stored != null || !create)
            {
                return stored;
            }
            final byte[] fresh = PushPreviewCrypto.randomBytes(PushPreviewCrypto.KEY_BYTES);
            // commit, not apply: a K handed to a contact must never outlive the M it came from.
            if (!prefs.edit().putString(KEY_MASTER, PushPreviewCrypto.hex(fresh)).commit())
            {
                return null;
            }
            return fresh;
        }
    }

    // ---- what contacts handed us ----

    /** The key under which a contact is kept: its public key, 64 uppercase hex, or null for anything else. */
    static String friendKey(final String friendPublicKey)
    {
        if (friendPublicKey == null || friendPublicKey.length() < PushPreviewCrypto.PUBLIC_KEY_BYTES * 2)
        {
            return null;
        }
        final String key = friendPublicKey.substring(0, PushPreviewCrypto.PUBLIC_KEY_BYTES * 2);
        return PushPreviewCrypto.unhex(key, PushPreviewCrypto.PUBLIC_KEY_BYTES) == null
               ? null : key.toUpperCase(Locale.ROOT);
    }

    static void storePeerKey(final Context context, final String friendPublicKey, final byte[] key)
    {
        if (context != null)
        {
            storePeerKey(prefs(context, PREFS_PEERS), friendPublicKey, key);
        }
    }

    static void storePeerKey(final SharedPreferences prefs, final String friendPublicKey, final byte[] key)
    {
        final String friend = friendKey(friendPublicKey);
        if (friend == null || key == null || key.length != PushPreviewCrypto.KEY_BYTES)
        {
            return;
        }
        final String value = PushPreviewCrypto.hex(key);
        // The same key comes again each time the contact connects: nothing to write then.
        if (!value.equals(prefs.getString(friend, null)))
        {
            prefs.edit().putString(friend, value).apply();
        }
    }

    /** The K a contact handed us, or null: then its wakes stay the generic ones. */
    static byte[] peerKey(final Context context, final String friendPublicKey)
    {
        return context == null ? null : peerKey(prefs(context, PREFS_PEERS), friendPublicKey);
    }

    static byte[] peerKey(final SharedPreferences prefs, final String friendPublicKey)
    {
        final String friend = friendKey(friendPublicKey);
        return friend == null ? null
                              : PushPreviewCrypto.unhex(prefs.getString(friend, null), PushPreviewCrypto.KEY_BYTES);
    }

    // ---- group presence ----

    static void storePresence(final Context context, final String friendPublicKey, final List<String> hashes)
    {
        if (context != null)
        {
            storePresence(prefs(context, PREFS_PRESENCE), friendPublicKey, hashes);
        }
    }

    /** Each packet replaces the set kept for that contact; an empty one removes it. */
    static void storePresence(final SharedPreferences prefs, final String friendPublicKey, final List<String> hashes)
    {
        storeHashes(prefs, friendPublicKey, hashes);
    }

    /** The set a contact announced in its 190/02 (32 lowercase hex each); empty when none. */
    static Set<String> presenceOf(final Context context, final String friendPublicKey)
    {
        return context == null ? Collections.<String>emptySet()
                               : presenceOf(prefs(context, PREFS_PRESENCE), friendPublicKey);
    }

    static Set<String> presenceOf(final SharedPreferences prefs, final String friendPublicKey)
    {
        final String friend = friendKey(friendPublicKey);
        return friend == null ? Collections.<String>emptySet() : hashesOf(prefs.getString(friend, null));
    }

    /** A 190/02 or 190/03 set, kept under the contact's key: each packet replaces it, an empty one removes it. */
    private static void storeHashes(final SharedPreferences prefs, final String friendPublicKey,
                                    final List<String> hashes)
    {
        final String friend = friendKey(friendPublicKey);
        if (friend == null || hashes == null)
        {
            return;
        }
        final StringBuilder joined = new StringBuilder(hashes.size() * 33);
        for (final String hash : hashes)
        {
            if (isPresenceHash(hash))
            {
                if (joined.length() > 0)
                {
                    joined.append(',');
                }
                joined.append(hash.toLowerCase(Locale.ROOT));
            }
        }
        final String value = joined.toString();
        if (value.isEmpty())
        {
            if (prefs.contains(friend))
            {
                prefs.edit().remove(friend).apply();
            }
        }
        else if (!value.equals(prefs.getString(friend, null)))
        {
            prefs.edit().putString(friend, value).apply();
        }
    }

    /** The contacts whose announced set holds this presence hash (32 hex). */
    static List<String> friendsWithPresence(final Context context, final String hash)
    {
        return context == null ? Collections.<String>emptyList()
                               : friendsWithPresence(prefs(context, PREFS_PRESENCE), hash);
    }

    static List<String> friendsWithPresence(final SharedPreferences prefs, final String hash)
    {
        final List<String> friends = new ArrayList<>();
        if (!isPresenceHash(hash))
        {
            return friends;
        }
        final String wanted = hash.toLowerCase(Locale.ROOT);
        for (final Map.Entry<String, ?> entry : prefs.getAll().entrySet())
        {
            if (!(entry.getValue() instanceof String) || friendKey(entry.getKey()) == null)
            {
                continue;
            }
            for (final String held : ((String) entry.getValue()).split(","))
            {
                if (held.equals(wanted))
                {
                    friends.add(entry.getKey());
                    break;
                }
            }
        }
        return friends;
    }

    static boolean isPresenceHash(final String hash)
    {
        return PushPreviewCrypto.unhex(hash, PushPreviewCrypto.PRESENCE_HASH_BYTES) != null;
    }

    /** The well-formed hashes of a kept set, 32 lowercase hex each. */
    private static Set<String> hashesOf(final String stored)
    {
        final Set<String> hashes = new HashSet<>();
        if (stored != null)
        {
            for (final String hash : stored.split(","))
            {
                if (isPresenceHash(hash))
                {
                    hashes.add(hash.toLowerCase(Locale.ROOT));
                }
            }
        }
        return hashes;
    }

    // ---- group message wakes ----

    static void storeWakeSet(final Context context, final String friendPublicKey, final List<String> hashes)
    {
        if (context != null)
        {
            storeWakeSet(prefs(context, PREFS_WAKE), friendPublicKey, hashes);
        }
    }

    /** KHANDAQ (0.2.69, group message wakes): as 190/02, each 190/03 replaces the set kept for that contact. */
    static void storeWakeSet(final SharedPreferences prefs, final String friendPublicKey, final List<String> hashes)
    {
        storeHashes(prefs, friendPublicKey, hashes);
    }

    /**
     * Every contact's 190/03 set: its public key (64 uppercase hex) -> its hashes (32 lowercase hex). Read once per
     * message to a group, which compares each member against all of them.
     */
    static Map<String, Set<String>> wakeSets(final Context context)
    {
        return context == null ? Collections.<String, Set<String>>emptyMap() : wakeSets(prefs(context, PREFS_WAKE));
    }

    static Map<String, Set<String>> wakeSets(final SharedPreferences prefs)
    {
        final Map<String, Set<String>> sets = new HashMap<>();
        for (final Map.Entry<String, ?> entry : prefs.getAll().entrySet())
        {
            final String friend = friendKey(entry.getKey());
            if ((friend == null) || !(entry.getValue() instanceof String))
            {
                continue;
            }
            final Set<String> hashes = hashesOf((String) entry.getValue());
            if (!hashes.isEmpty())
            {
                sets.put(friend, hashes);
            }
        }
        return sets;
    }

    // ---- the senders whose previews are shown ----

    /**
     * Before our K goes to a contact: from then on their previews may be shown. False when it could not be written;
     * the K must not go then, since every preview it seals would come out as the generic wake.
     */
    static boolean allowSender(final Context context, final String friendPublicKey)
    {
        return context != null && allowSender(prefs(context, PREFS_ALLOWED), friendPublicKey);
    }

    static boolean allowSender(final SharedPreferences prefs, final String friendPublicKey)
    {
        final String friend = friendKey(friendPublicKey);
        if (friend == null)
        {
            return false;
        }
        synchronized (ALLOWED_LOCK)
        {
            final Set<String> held = prefs.getStringSet(KEY_ALLOWED, Collections.<String>emptySet());
            if (held.contains(friend))
            {
                return true;
            }
            // A copy: the set getStringSet returns must not be changed. commit, not apply: the K goes right after.
            final Set<String> updated = new HashSet<>(held);
            updated.add(friend);
            return prefs.edit().putStringSet(KEY_ALLOWED, updated).commit();
        }
    }

    /** True when this device handed its K to that contact and has not deleted or blocked them since. */
    static boolean isAllowedSender(final Context context, final String friendPublicKey)
    {
        return context != null && isAllowedSender(prefs(context, PREFS_ALLOWED), friendPublicKey);
    }

    static boolean isAllowedSender(final SharedPreferences prefs, final String friendPublicKey)
    {
        final String friend = friendKey(friendPublicKey);
        return friend != null && prefs.getStringSet(KEY_ALLOWED, Collections.<String>emptySet()).contains(friend);
    }

    // ---- a contact removed ----

    /**
     * Deleting a friend (blocking one deletes them too) deletes their K, their group presence and their group wake set,
     * and their previews are not shown any more.
     */
    static void forgetFriend(final Context context, final String friendPublicKey)
    {
        if (context != null)
        {
            forgetFriend(prefs(context, PREFS_PEERS), prefs(context, PREFS_PRESENCE), prefs(context, PREFS_WAKE),
                         prefs(context, PREFS_ALLOWED), friendPublicKey);
            // KHANDAQ (task 57): and the previews of theirs that wait for their chat (PushRows).
            final String friend = friendKey(friendPublicKey);
            if (friend != null)
            {
                PushRows.forgetSender(prefs(context, PushRows.PREFS), friend);
            }
        }
    }

    static void forgetFriend(final SharedPreferences peers, final SharedPreferences presence,
                             final SharedPreferences wake, final SharedPreferences allowed,
                             final String friendPublicKey)
    {
        final String friend = friendKey(friendPublicKey);
        if (friend == null)
        {
            return;
        }
        if (peers.contains(friend))
        {
            peers.edit().remove(friend).apply();
        }
        if (presence.contains(friend))
        {
            presence.edit().remove(friend).apply();
        }
        // KHANDAQ (0.2.69, group message wakes): its 190/03 set goes with its presence: no group message wakes it.
        if (wake.contains(friend))
        {
            wake.edit().remove(friend).apply();
        }
        synchronized (ALLOWED_LOCK)
        {
            final Set<String> held = allowed.getStringSet(KEY_ALLOWED, Collections.<String>emptySet());
            if (held.contains(friend))
            {
                final Set<String> updated = new HashSet<>(held);
                updated.remove(friend);
                // commit: a preview from them that comes in right after must already be refused.
                allowed.edit().putStringSet(KEY_ALLOWED, updated).commit();
            }
        }
    }

    /**
     * The profile is wiped (DbSecretKeyStorage.wipeUserProfile): M goes, and with it every K handed out under it, so
     * that no contact of the old profile can put a preview on the screen, together with everything else kept here.
     */
    static void wipeAll(final Context context)
    {
        if (context == null)
        {
            return;
        }
        synchronized (MASTER_LOCK)
        {
            synchronized (ALLOWED_LOCK)
            {
                for (final String name : ALL_PREFS)
                {
                    prefs(context, name).edit().clear().commit();
                }
            }
        }
        PushPreviewSeen.SHARED.forgetAll();
    }

    // ---- chats muted on this device ----

    static void storeMutedChats(final Context context, final Collection<String> chatKeys)
    {
        if (context != null)
        {
            storeMutedChats(prefs(context, PREFS_MUTED), chatKeys);
        }
    }

    /** Chats muted for good, as version 1 named them. */
    static void storeMutedChats(final SharedPreferences prefs, final Collection<String> chatKeys)
    {
        final Map<String, Long> forever = new HashMap<>();
        for (final String key : chatKeys)
        {
            forever.put(key, ChatMute.FOREVER);
        }
        storeMutedUntil(prefs, forever);
    }

    /** KHANDAQ (sounds v2, 30.11): every muted chat (friend key or group id) with its muted_until. */
    static void storeMutedUntil(final Context context, final Map<String, Long> mutedUntil)
    {
        if (context != null)
        {
            storeMutedUntil(prefs(context, PREFS_MUTED), mutedUntil);
        }
    }

    static void storeMutedUntil(final SharedPreferences prefs, final Map<String, Long> mutedUntil)
    {
        final Set<String> forever = new HashSet<>();
        final Set<String> entries = new HashSet<>();
        for (final Map.Entry<String, Long> chat : mutedUntil.entrySet())
        {
            final String key = chat.getKey();
            final long until = (chat.getValue() == null) ? 0L : chat.getValue();
            if ((key == null) || key.isEmpty() || (until <= 0L))
            {
                continue;
            }
            final String upper = key.toUpperCase(Locale.ROOT);
            entries.add(upper + ":" + until);
            if (ChatMute.isForever(until))
            {
                forever.add(upper);
            }
        }
        if (!forever.equals(prefs.getStringSet(KEY_MUTED, Collections.<String>emptySet()))
            || !entries.equals(prefs.getStringSet(KEY_MUTED_UNTIL, null)))
        {
            prefs.edit().putStringSet(KEY_MUTED, forever).putStringSet(KEY_MUTED_UNTIL, entries).apply();
        }
    }

    /** KHANDAQ (sounds v2, 30.11): every chat with a sound of its own (rule 10), as "KEY:value". */
    static void storeChatSounds(final Context context, final Map<String, String> chatSounds)
    {
        if (context != null)
        {
            storeChatSounds(prefs(context, PREFS_MUTED), chatSounds);
        }
    }

    static void storeChatSounds(final SharedPreferences prefs, final Map<String, String> chatSounds)
    {
        final Set<String> entries = new HashSet<>();
        for (final Map.Entry<String, String> chat : chatSounds.entrySet())
        {
            final String value = ChatSound.of(chat.getValue());
            if ((chat.getKey() != null) && !chat.getKey().isEmpty() && !value.isEmpty())
            {
                entries.add(chat.getKey().toUpperCase(Locale.ROOT) + ":" + value);
            }
        }
        if (!entries.equals(prefs.getStringSet(KEY_CHAT_SOUND, Collections.<String>emptySet())))
        {
            prefs.edit().putStringSet(KEY_CHAT_SOUND, entries).apply();
        }
    }

    /** KHANDAQ (sounds v2, 30.11): a chat's own sound as last copied, "" for Default. */
    static String chatSound(final Context context, final String chatKey)
    {
        return (context == null) ? ChatSound.DEFAULT : chatSound(prefs(context, PREFS_MUTED), chatKey);
    }

    static String chatSound(final SharedPreferences prefs, final String chatKey)
    {
        if (chatKey == null)
        {
            return ChatSound.DEFAULT;
        }
        final String prefix = chatKey.toUpperCase(Locale.ROOT) + ":";
        for (final String entry : prefs.getStringSet(KEY_CHAT_SOUND, Collections.<String>emptySet()))
        {
            if (entry.startsWith(prefix))
            {
                return ChatSound.of(entry.substring(prefix.length()));
            }
        }
        return ChatSound.DEFAULT;
    }

    /** KHANDAQ (sounds v2, 30.11): the muted_until of a chat as last copied, 0 when it is not muted. */
    static long mutedUntil(final SharedPreferences prefs, final String chatKey)
    {
        if (chatKey == null)
        {
            return 0L;
        }
        final String upper = chatKey.toUpperCase(Locale.ROOT);
        final Set<String> entries = prefs.getStringSet(KEY_MUTED_UNTIL, null);
        if (entries == null)
        {
            return prefs.getStringSet(KEY_MUTED, Collections.<String>emptySet()).contains(upper) ? ChatMute.FOREVER
                                                                                                    : 0L;
        }
        final String prefix = upper + ":";
        for (final String entry : entries)
        {
            if (entry.startsWith(prefix))
            {
                try
                {
                    return Long.parseLong(entry.substring(prefix.length()));
                }
                catch (NumberFormatException e)
                {
                    return 0L;
                }
            }
        }
        return 0L;
    }

    /** True when the chat of this friend key or group id is muted on this device now, as last copied. */
    static boolean isMuted(final Context context, final String chatKey)
    {
        return context != null && isMuted(prefs(context, PREFS_MUTED), chatKey);
    }

    static boolean isMuted(final SharedPreferences prefs, final String chatKey)
    {
        return isMuted(prefs, chatKey, ChatMute.nowSec());
    }

    /** KHANDAQ (sounds v2, 30.11): muted at {@code nowSec}: for good, or for a time not over yet. */
    static boolean isMuted(final SharedPreferences prefs, final String chatKey, final long nowSec)
    {
        return ChatMute.isMuted(mutedUntil(prefs, chatKey), nowSec);
    }
}
