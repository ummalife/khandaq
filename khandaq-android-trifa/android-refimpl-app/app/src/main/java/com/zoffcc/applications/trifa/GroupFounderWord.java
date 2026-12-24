package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 10.2): the founder's word on an admin's phone. A contact F says
 * "you are my admin in G" (packet 162, why 06); the word is asked about by member proof, of the key that toxcore gives
 * as the founder of G, and stands on F's yes within 10 s; a no, no answer, the word taken back and F going offline take
 * it away (rules 50 and 51). A word that comes while toxcore gives no founder of G waits for one, one for G and for 10
 * minutes at most, and is checked again from the start once toxcore gives it. While the word stands, a change of role
 * goes to F as a why 07 with a nonce, and F's why 08 says what came of it, or 10 s say that the founder did not answer
 * (rule 52). A group left or deleted and a new session take the words away.
 *
 * <p>Everything changes on one thread of its own; what the screens read, whether a word stands, is a map that any
 * thread reads. Logs say what happened, never a key, a group's id or a name.
 */
final class GroupFounderWord
{
    private static final String TAG = "trifa.FounderWord";

    /** A word is asked about by member proof, and stands on its contact's yes within this long (rule 51). */
    static final long CHECK_MS = GroupModerationRules.WORD_CHECK_SECONDS * 1000L;
    /** A change of role asked of the founder waits this long for its answer (rule 52). */
    static final long ANSWER_MS = GroupModerationRules.ROLE_ANSWER_SECONDS * 1000L;
    /** A word waits for its group's founder this long at most (rule 51). */
    static final long WAIT_MS = 10L * 60L * 1000L;
    /** A nonce in use is drawn again, this many times at most. */
    private static final int NONCE_DRAWS = 16;

    /** What a change of role asked of the founder came to (rule 52). */
    enum Outcome
    {
        DONE,
        NOT_HERE,
        FAILED,
        NO_ANSWER
    }

    /** Told once, on the main thread. */
    interface Answer
    {
        void answered(Outcome outcome);
    }

    /** What the word needs of the app: toxcore, its thread, its clock and the main thread. */
    interface Platform
    {
        @Nullable
        String friendKey(long friendNumber);

        /** The friend number of a contact, below 0 for a key that is no contact. */
        long friendNumber(String contactKey);

        boolean send(long friendNumber, byte[] packet);

        /** The group number of a group that toxcore holds, below 0 for one it does not. */
        long groupNumber(String groupId);

        /** The key of the peer that toxcore gives as the group's founder; null while it gives none. */
        @Nullable
        String founderKey(long groupNumber);

        /** A nonce for a change of role, of 32 bits. */
        long nonce();

        /** Runs on the word's thread. */
        void run(Runnable task);

        /** Runs on the word's thread after the delay; what it returns cancels it. */
        Runnable schedule(Runnable task, long delayMs);

        void main(Runnable task);
    }

    /** A word that waits for toxcore to give the founder of its group. */
    private static final class Wait
    {
        final String contact;
        Runnable expiry;

        Wait(final String contact)
        {
            this.contact = contact;
        }
    }

    /** The question of member proof about the founder of a group, out for the word of one contact. */
    private static final class Check
    {
        final String contact;
        final String groupId;
        final byte[] subject;
        Runnable timeout;

        Check(final String contact, final String groupId, final byte[] subject)
        {
            this.contact = contact;
            this.groupId = groupId;
            this.subject = subject;
        }
    }

    /** A change of role asked of the founder's contact, until its answer or the end of its wait. */
    private static final class Asked
    {
        final String contact;
        final Answer answer;
        Runnable timeout;

        Asked(final String contact, final Answer answer)
        {
            this.contact = contact;
            this.answer = answer;
        }
    }

    private static volatile GroupFounderWord instance;

    private final Platform platform;
    /** By group: the contact whose word stands. Any thread reads it; only the word's thread changes it. */
    private final Map<String, String> standing = new ConcurrentHashMap<>();
    // Everything below is the word's thread's alone.
    /** By group: the one word that waits for its founder. */
    private final Map<String, Wait> waiting = new HashMap<>();
    /** By contact and group: the question out. */
    private final Map<String, Check> checks = new HashMap<>();
    /** By nonce: the changes of role asked. */
    private final Map<Long, Asked> asks = new HashMap<>();

    GroupFounderWord(final Platform platform)
    {
        this.platform = platform;
    }

    private static GroupFounderWord get()
    {
        GroupFounderWord w = instance;
        if (w == null)
        {
            synchronized (GroupFounderWord.class)
            {
                w = instance;
                if (w == null)
                {
                    w = new GroupFounderWord(new AppPlatform());
                    instance = w;
                }
            }
        }
        return w;
    }

    /** Tests: the GroupFounderWord the static calls use. */
    static void use(@Nullable final GroupFounderWord word)
    {
        instance = word;
    }

    // ---- what the rest of the app calls ----

    /**
     * A friend's packet 162: true when it is the founder's (why 06, 07 or 08), whatever comes of it; what rule 58
     * drops changes nothing. The length is toxcore's: the bytes past it are not read.
     */
    static boolean onPacket(final long friendNumber, @Nullable final byte[] data, final long length)
    {
        if (data == null || length <= 0)
        {
            return false;
        }
        final byte[] packet = Arrays.copyOf(data, (int) Math.min(length, data.length));
        if (!GroupModerationRules.isFounderPacket(packet))
        {
            return false;
        }
        if (packet.length != length)
        {
            Log.i(TAG, "a founder's packet shorter than its length, dropped");
            return true;
        }
        final GroupFounderWord word = get();
        word.platform.run(() -> word.packet(friendNumber, packet));
        return true;
    }

    /** Member proof's answer of a contact: a yes makes the word it was asked for stand, a no drops it (rule 51). */
    static void answered(@Nullable final String contact, @Nullable final byte[] subject, final boolean yes)
    {
        // With no word held, nothing waits for an answer.
        final GroupFounderWord word = instance;
        final String c = ContactIds.cleanKey(contact);
        if (word != null && c != null && subject != null)
        {
            final byte[] s = subject.clone();
            word.platform.run(() -> word.answer(c, s, yes));
        }
    }

    /** The contact went offline: its words go, waiting, asked about or standing (rule 51). */
    static void contactWent(@Nullable final String contact)
    {
        final GroupFounderWord word = instance;
        final String c = ContactIds.cleanKey(contact);
        if (word != null && c != null)
        {
            word.platform.run(() -> word.went(c));
        }
    }

    /** toxcore's join of a peer of the group, or our own: a word that waits for its founder is checked again. */
    static void peerCame(final long groupNumber)
    {
        final GroupFounderWord word = instance;
        if (word != null && groupNumber >= 0)
        {
            word.platform.run(() -> word.came(groupNumber));
        }
    }

    /** The group is left or deleted here: its words go (rule 51). */
    static void groupGone(@Nullable final String groupId)
    {
        final GroupFounderWord word = instance;
        final String g = GroupPhotoBook.id(groupId);
        if (word != null && g != null)
        {
            word.platform.run(() -> word.gone(g));
        }
    }

    /** A new session: nothing of the last one stands or waits (rule 51). */
    static void forgetAll()
    {
        final GroupFounderWord word = instance;
        if (word != null)
        {
            word.platform.run(word::forget);
        }
    }

    /** Whether the founder's word stands for the group: its items are offered (rule 52). */
    static boolean stands(@Nullable final String groupId)
    {
        final GroupFounderWord word = instance;
        final String g = GroupPhotoBook.id(groupId);
        return word != null && g != null && word.standing.containsKey(g);
    }

    /**
     * Rule 52: asks the founder's contact to give the member the role; the answer is told once, on the main thread:
     * what the founder's why 08 says, or that it did not answer within 10 s. Without a word that stands, or when
     * toxcore does not take the packet, it fails at once.
     */
    static void ask(final String groupId, final String memberKey, final int role, final Answer answer)
    {
        final GroupFounderWord word = get();
        word.platform.run(() -> word.askNow(groupId, memberKey, role, answer));
    }

    // ---- on the word's thread ----

    private void packet(final long friendNumber, final byte[] packet)
    {
        final GroupModerationRules.ProofRead read = GroupModerationRules.readProof(packet);
        if (read.dropped())
        {
            Log.i(TAG, "a founder's packet dropped: " + read.reason);
            return;
        }
        final String contact = ContactIds.cleanKey(platform.friendKey(friendNumber));
        if (contact == null)
        {
            Log.i(TAG, "a founder's packet from no contact, dropped");
            return;
        }
        if (read.why == GroupModerationRules.WHY_WORD)
        {
            final String g = read.chatId == null ? null : GroupPhotoBook.id(
                    GroupContactPackets.toHex(read.chatId, 0, read.chatId.length));
            if (g == null)
            {
                return;
            }
            if (read.admin == 1)
            {
                given(contact, g);
            }
            else
            {
                drop(contact, g);
                Log.i(TAG, "a founder's word taken back");
            }
        }
        else if (read.why == GroupModerationRules.WHY_RESULT)
        {
            result(contact, read.nonce, read.value);
        }
        // A why 07 asks nothing of an app (rule 52): it is the founder's to read.
    }

    /** "You are my admin": asked about at once, or waits for toxcore to give the founder. */
    private void given(final String contact, final String g)
    {
        final long groupNumber = platform.groupNumber(g);
        if (groupNumber < 0)
        {
            Log.i(TAG, "a founder's word about a group not held, dropped");
            return;
        }
        // One word for a group waits: a newer one takes its place.
        dropWaiting(g);
        final String founder = ContactIds.cleanKey(platform.founderKey(groupNumber));
        if (founder == null)
        {
            final Wait w = new Wait(contact);
            w.expiry = platform.schedule(() -> {
                if (waiting.get(g) == w)
                {
                    waiting.remove(g);
                    Log.i(TAG, "a founder's word waited 10 minutes, dropped");
                }
            }, WAIT_MS);
            waiting.put(g, w);
            return;
        }
        check(contact, g, founder);
    }

    /** The question of member proof about the founder, to the contact of the word. */
    private void check(final String contact, final String g, final String founder)
    {
        final String key = checkKey(contact, g);
        final Check old = checks.remove(key);
        if (old != null)
        {
            old.timeout.run();
        }
        final byte[] subject = GroupMemberProof.subject(g, founder);
        final byte[] question = subject == null ? null : GroupMemberProof.build(GroupMemberProof.WHY_QUESTION,
                                                                                subject);
        final long friendNumber = platform.friendNumber(contact);
        if (question == null || friendNumber < 0 || !platform.send(friendNumber, question))
        {
            // No question, no answer: as a no.
            standing.remove(g, contact);
            Log.i(TAG, "the question about a founder did not go");
            return;
        }
        final Check c = new Check(contact, g, subject);
        c.timeout = platform.schedule(() -> {
            if (checks.get(key) == c)
            {
                checks.remove(key);
                standing.remove(g, contact);
                Log.i(TAG, "no answer about a founder in 10 s: the word goes");
            }
        }, CHECK_MS);
        checks.put(key, c);
    }

    private void answer(final String contact, final byte[] subject, final boolean yes)
    {
        final Iterator<Check> it = checks.values().iterator();
        while (it.hasNext())
        {
            final Check c = it.next();
            if (!c.contact.equals(contact) || !MessageDigest.isEqual(c.subject, subject))
            {
                continue;
            }
            it.remove();
            c.timeout.run();
            if (yes)
            {
                standing.put(c.groupId, contact);
                Log.i(TAG, "a founder's word stands");
            }
            else
            {
                standing.remove(c.groupId, contact);
                Log.i(TAG, "a founder's word was not confirmed: it goes");
            }
            return;
        }
    }

    private void went(final String contact)
    {
        final Iterator<Wait> waits = waiting.values().iterator();
        while (waits.hasNext())
        {
            final Wait w = waits.next();
            if (w.contact.equals(contact))
            {
                waits.remove();
                w.expiry.run();
            }
        }
        final Iterator<Check> it = checks.values().iterator();
        while (it.hasNext())
        {
            final Check c = it.next();
            if (c.contact.equals(contact))
            {
                it.remove();
                c.timeout.run();
            }
        }
        standing.values().removeIf(contact::equals);
    }

    /** A word that waits is checked again from the start: its contact, its group, then member proof. */
    private void came(final long groupNumber)
    {
        for (final String g : new ArrayList<>(waiting.keySet()))
        {
            final Wait w = waiting.get(g);
            if (w == null)
            {
                continue;
            }
            final long held = platform.groupNumber(g);
            if (held < 0 || platform.friendNumber(w.contact) < 0)
            {
                dropWaiting(g);
                Log.i(TAG, "a founder's word that waited: its group or its contact went, dropped");
                continue;
            }
            if (held != groupNumber)
            {
                continue;
            }
            final String founder = ContactIds.cleanKey(platform.founderKey(groupNumber));
            if (founder == null)
            {
                continue;
            }
            dropWaiting(g);
            check(w.contact, g, founder);
        }
    }

    private void gone(final String g)
    {
        dropWaiting(g);
        final Iterator<Check> it = checks.values().iterator();
        while (it.hasNext())
        {
            final Check c = it.next();
            if (c.groupId.equals(g))
            {
                it.remove();
                c.timeout.run();
            }
        }
        standing.remove(g);
    }

    private void forget()
    {
        for (final Wait w : waiting.values())
        {
            w.expiry.run();
        }
        waiting.clear();
        for (final Check c : checks.values())
        {
            c.timeout.run();
        }
        checks.clear();
        // A change of role asked in the last session is told nothing more: its screens went with it.
        for (final Asked a : asks.values())
        {
            a.timeout.run();
        }
        asks.clear();
        standing.clear();
    }

    /** The contact's word for the group goes: the one that waits, the question out and the one that stands. */
    private void drop(final String contact, final String g)
    {
        final Wait w = waiting.get(g);
        if (w != null && w.contact.equals(contact))
        {
            dropWaiting(g);
        }
        final Check c = checks.remove(checkKey(contact, g));
        if (c != null)
        {
            c.timeout.run();
        }
        standing.remove(g, contact);
    }

    private void dropWaiting(final String g)
    {
        final Wait w = waiting.remove(g);
        if (w != null)
        {
            w.expiry.run();
        }
    }

    private void askNow(final String groupId, final String memberKey, final int role, final Answer answer)
    {
        final String g = GroupPhotoBook.id(groupId);
        final String contact = g == null ? null : standing.get(g);
        final byte[] chatId = g == null ? null : GroupContactPackets.fromHex(GroupPhotoRules.key(g),
                                                                             GroupModerationRules.KEY_SIZE);
        final byte[] member = memberKey == null ? null : GroupContactPackets.fromHex(GroupPhotoRules.key(memberKey),
                                                                                     GroupModerationRules.KEY_SIZE);
        final long friendNumber = contact == null ? -1L : platform.friendNumber(contact);
        final long nonce = (chatId == null || member == null || friendNumber < 0) ? -1L : freeNonce();
        if (nonce < 0 || !platform.send(friendNumber, GroupModerationRules.roleAskPacket(chatId, member, role,
                                                                                          nonce)))
        {
            Log.i(TAG, "a change of role asked of the founder did not go");
            tell(answer, Outcome.FAILED);
            return;
        }
        final Asked a = new Asked(contact, answer);
        a.timeout = platform.schedule(() -> {
            if (asks.get(nonce) == a)
            {
                asks.remove(nonce);
                Log.i(TAG, "the founder did not answer a change of role");
                tell(a.answer, Outcome.NO_ANSWER);
            }
        }, ANSWER_MS);
        asks.put(nonce, a);
    }

    /** A nonce of 32 bits that no change of role asked waits with; below 0 when none was found. */
    private long freeNonce()
    {
        for (int i = 0; i < NONCE_DRAWS; i++)
        {
            final long nonce = platform.nonce() & 0xFFFFFFFFL;
            if (!asks.containsKey(nonce))
            {
                return nonce;
            }
        }
        return -1L;
    }

    private void result(final String contact, final long nonce, final int value)
    {
        final Asked a = asks.get(nonce);
        if (a == null || !a.contact.equals(contact))
        {
            Log.i(TAG, "an answer of the founder that nothing waits for, dropped");
            return;
        }
        asks.remove(nonce);
        a.timeout.run();
        tell(a.answer, value == GroupModerationRules.RESULT_DONE ? Outcome.DONE
                       : value == GroupModerationRules.RESULT_NOT_IN_GROUP ? Outcome.NOT_HERE : Outcome.FAILED);
    }

    private void tell(final Answer answer, final Outcome outcome)
    {
        platform.main(() -> answer.answered(outcome));
    }

    private static String checkKey(final String contact, final String g)
    {
        return contact + ":" + g;
    }

    /** The app's toxcore, a thread of the word's own and the main thread. */
    static final class AppPlatform implements Platform
    {
        private static final ScheduledExecutorService THREAD = Executors.newSingleThreadScheduledExecutor(r -> {
            final Thread t = new Thread(r, "GroupFounderWord");
            t.setDaemon(true);
            return t;
        });
        private static final SecureRandom RANDOM = new SecureRandom();

        private static Runnable guarded(final Runnable task)
        {
            return () -> {
                try
                {
                    task.run();
                }
                catch (Throwable e)
                {
                    Log.i(TAG, "EE:" + e.getMessage());
                }
            };
        }

        @Override
        @Nullable
        public String friendKey(final long friendNumber)
        {
            try
            {
                return HelperFriend.tox_friend_get_public_key__wrapper(friendNumber);
            }
            catch (Throwable e)
            {
                return null;
            }
        }

        @Override
        public long friendNumber(final String contactKey)
        {
            try
            {
                return HelperFriend.tox_friend_by_public_key__wrapper(contactKey);
            }
            catch (Throwable e)
            {
                return -1L;
            }
        }

        @Override
        public boolean send(final long friendNumber, final byte[] packet)
        {
            try
            {
                return HelperFriend.is_friend_lossless_packet_send_ok(
                        MainActivity.tox_friend_send_lossless_packet(friendNumber, packet, packet.length));
            }
            catch (Throwable e)
            {
                return false;
            }
        }

        @Override
        public long groupNumber(final String groupId)
        {
            return HelperGroup.tox_group_by_groupid__wrapper(groupId);
        }

        @Override
        @Nullable
        public String founderKey(final long groupNumber)
        {
            try
            {
                final long[] peers = MainActivity.tox_group_get_peerlist(groupNumber);
                if (peers == null)
                {
                    return null;
                }
                final List<String> founders = new ArrayList<>();
                for (final long peer : peers)
                {
                    if (MainActivity.tox_group_peer_get_role(groupNumber, peer) == GroupPhotoRules.ROLE_FOUNDER)
                    {
                        founders.add(HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peer));
                    }
                }
                // A group has one founder: two that toxcore gives as such are none to be sure of.
                return founders.size() == 1 ? founders.get(0) : null;
            }
            catch (Throwable e)
            {
                return null;
            }
        }

        @Override
        public long nonce()
        {
            return RANDOM.nextInt() & 0xFFFFFFFFL;
        }

        @Override
        public void run(final Runnable task)
        {
            THREAD.execute(guarded(task));
        }

        @Override
        public Runnable schedule(final Runnable task, final long delayMs)
        {
            final ScheduledFuture<?> f = THREAD.schedule(guarded(task), delayMs, TimeUnit.MILLISECONDS);
            return () -> f.cancel(false);
        }

        @Override
        public void main(final Runnable task)
        {
            new Handler(Looper.getMainLooper()).post(guarded(task));
        }
    }
}
