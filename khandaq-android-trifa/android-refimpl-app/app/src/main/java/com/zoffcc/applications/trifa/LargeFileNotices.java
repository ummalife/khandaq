package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 3): the group text that tells an old member to update Khandaq for a
 * file over 200 MiB. Its sender names it in the v2 BEGIN by the first 8 bytes of its SHA-256; a new member, who gets
 * the file, hides that text: when its BEGIN came before it or within 10 s after it. A text is held back for those 10 s
 * only when it reads like such a notice (an isolated name and "Khandaq"), so no other text waits. Every method may run
 * on any thread.
 */
final class LargeFileNotices
{
    /** The BEGINs kept in memory; older ones are still found in the database (STORE_PREFIX). */
    private static final int REMEMBERED = 512;
    /** g_opts key prefix of a notice whose BEGIN came: "kqnotice_" + group|sender|hash. */
    static final String STORE_PREFIX = "kqnotice_";

    /** Reads and writes the marks that outlive a restart (g_opts); null in the JVM tests. */
    interface Store
    {
        boolean has(String key);

        void put(String key);
    }

    private final Map<String, Long> begins = new LinkedHashMap<String, Long>(64, 0.75f, true)
    {
        @Override
        protected boolean removeEldestEntry(final Map.Entry<String, Long> eldest)
        {
            return size() > REMEMBERED;
        }
    };
    /** Held texts given back to the receive path ({@link #markReleased}): group number|peer|message id|hash. */
    private final Set<String> released = new HashSet<>();
    @Nullable
    private final Store store;

    LargeFileNotices(@Nullable final Store store)
    {
        this.store = store;
    }

    /** The one of the app, its marks in g_opts. */
    static final LargeFileNotices SHARED = new LargeFileNotices(new Store()
    {
        @Override
        public boolean has(final String key)
        {
            return HelperGeneric.get_g_opts(key) != null;
        }

        @Override
        public void put(final String key)
        {
            HelperGeneric.set_g_opts(key, "1");
        }
    });

    /** What becomes of a group text. */
    enum Fate
    {
        /** Shown as any text. */
        SHOW,
        /** The notice of a file this member gets: not shown. */
        HIDE,
        /** Reads like a notice whose BEGIN has not come: asked again 10 s after it came ({@link #release}). */
        HOLD
    }

    /** Whether a text reads like a notice in any language: an isolated name, and "Khandaq". */
    static boolean looksLikeNotice(@Nullable final String text)
    {
        return text != null && text.indexOf('⁨') >= 0 && text.indexOf('⁩') > text.indexOf('⁨')
               && text.contains("Khandaq");
    }

    /** A v2 BEGIN of {@code senderPubkey} in {@code groupId} that names {@code noticeHash} came at {@code atMs}. */
    void beginCame(final String groupId, final String senderPubkey, final byte[] noticeHash, final long atMs)
    {
        final String key = key(groupId, senderPubkey, GroupFileHashes.hex(noticeHash));
        final boolean known;
        synchronized (begins)
        {
            known = begins.containsKey(key);
            if (!known)
            {
                begins.put(key, atMs);
            }
        }
        if (!known && store != null)
        {
            store.put(STORE_PREFIX + key);
        }
    }

    /** A live group text of {@code senderPubkey} came at {@code atMs}: shown, hidden, or held for 10 s. */
    Fate textCame(final String groupId, final String senderPubkey, final String text, final long atMs)
    {
        if (!looksLikeNotice(text))
        {
            return Fate.SHOW;
        }
        final long begin = beginAt(groupId, senderPubkey, text);
        return (LargeFileRules.noticeShownAtMs(atMs, begin) < 0L) ? Fate.HIDE : Fate.HOLD;
    }

    /** A held text, 10 s after {@code textAtMs}: hidden when its BEGIN came meanwhile, otherwise shown now. */
    Fate release(final String groupId, final String senderPubkey, final String text, final long textAtMs)
    {
        final long begin = beginAt(groupId, senderPubkey, text);
        return (LargeFileRules.noticeShownAtMs(textAtMs, begin) < 0L) ? Fate.HIDE : Fate.SHOW;
    }

    /**
     * The peer number a held text goes back under, 10 s after it came: a member who left in that time may have had
     * their number given to someone who came, so the number is taken again from the sender's key. The number it came
     * with while that number still has the key; the number the key has now ({@code numberOfKey}, -2 when nobody has
     * it); -1 when the sender left, and the text is not given to anyone else. A text whose sender had no key goes back
     * under its number, as it came.
     */
    static long peerAtRelease(@Nullable final String senderPubkey, final long peerId,
                              @Nullable final String keyOfPeerNow, final LongSupplier numberOfKey)
    {
        if (senderPubkey == null)
        {
            return peerId;
        }
        if (senderPubkey.equalsIgnoreCase(keyOfPeerNow))
        {
            return peerId;
        }
        final long now = numberOfKey.getAsLong();
        return (now >= 0L) ? now : -1L;
    }

    /**
     * A text that history sync brought: hidden when the BEGIN of its notice came at any time, in this run or before;
     * otherwise shown at once, as no BEGIN comes for it later.
     */
    Fate syncedTextCame(final String groupId, final String senderPubkey, final String text)
    {
        if (!looksLikeNotice(text))
        {
            return Fate.SHOW;
        }
        return (beginAt(groupId, senderPubkey, text) >= 0L) ? Fate.HIDE : Fate.SHOW;
    }

    /** A held text whose 10 s passed with no BEGIN goes back to the receive path, which takes it as any text. */
    void markReleased(final long groupNumber, final long peerId, final long messageId, final String text)
    {
        synchronized (released)
        {
            released.add(releaseKey(groupNumber, peerId, messageId, text));
        }
    }

    /** Whether this text is one given back ({@link #markReleased}); the mark goes with the answer. */
    boolean takeReleased(final long groupNumber, final long peerId, final long messageId, final String text)
    {
        synchronized (released)
        {
            return released.remove(releaseKey(groupNumber, peerId, messageId, text));
        }
    }

    private static String releaseKey(final long groupNumber, final long peerId, final long messageId,
                                     final String text)
    {
        return groupNumber + "|" + peerId + "|" + messageId + "|"
               + GroupFileHashes.hex(LargeFileRules.noticeHash(text));
    }

    /** When the BEGIN of this text came: its time in this run, 0 for one of an earlier run, -1 for none. */
    private long beginAt(final String groupId, final String senderPubkey, final String text)
    {
        final String key = key(groupId, senderPubkey, GroupFileHashes.hex(LargeFileRules.noticeHash(text)));
        synchronized (begins)
        {
            final Long at = begins.get(key);
            if (at != null)
            {
                return at;
            }
        }
        return (store != null && store.has(STORE_PREFIX + key)) ? 0L : -1L;
    }

    private static String key(final String groupId, final String senderPubkey, final String hashHex)
    {
        return (groupId == null ? "" : groupId.toLowerCase(Locale.ROOT)) + "|"
               + (senderPubkey == null ? "" : senderPubkey.toUpperCase(Locale.ROOT)) + "|" + hashHex;
    }
}
