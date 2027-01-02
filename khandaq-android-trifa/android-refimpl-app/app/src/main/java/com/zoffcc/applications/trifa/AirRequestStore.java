package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * Incoming contact requests that wait for an answer. Air shows them as cards above the list.
 *
 * <p>toxcore keeps no requests of its own. Before Air the app showed a dialog and forgot the
 * request, and a request that arrived while the main window was closed was dropped outright. The
 * store keeps every pending request in the encrypted globals table (the one drafts use) as a
 * single JSON value until it is accepted or declined.
 *
 * <p>KHANDAQ (QA live, F2): it also remembers the requests we accepted. toxcore does not say which side
 * asked, and Air reads a contact never seen online as our own request that waits for an answer
 * ("waiting for reply", "request sent"); a contact added by accepting their request is never seen
 * either until the first link, so it looked the same, also after a restart. The keys we accepted
 * are kept as a second JSON value of the same table, with the time each request reached us.
 *
 * <p>KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9, rule 3): so are the contacts a restore or the import of a Tox
 * save brought. toxcore adds each of them again as a contact never seen, which read as our own request too. They are
 * kept as a third value, each with when the file last saw them, until their first link here.
 *
 * <p>Reads and writes may come from any thread: the toxcore callback adds, the UI answers, the
 * Air repository reads. Writes reach the database on one background thread, in order. Listeners
 * are told on the main thread.
 */
final class AirRequestStore
{
    private static final String TAG = "trifa.AirRequests";

    static final String OPTS_KEY = "air_incoming_requests";
    static final int MAX_REQUESTS = 50;
    static final String ACCEPTED_OPTS_KEY = "air_accepted_requests";
    /** As many as the block list keeps: one per contact ever accepted on this device, at most. */
    static final int MAX_ACCEPTED = 1000;
    /** {@link #acceptedRequestMs} of a key whose request we did not accept. */
    static final long NOT_ACCEPTED = -1L;
    /** TOX_MAX_FRIEND_REQUEST_LENGTH: toxcore never delivers more, the cap only guards the store. */
    static final int MAX_MESSAGE_LENGTH = 1016;
    /**
     * KHANDAQ (01.12.2026): the offers of members of groups answered on this device, declined or accepted, as
     * {@link #offerKey}, oldest first. toxcore may hand an offer over again later, also after a restart: one answered
     * asks nothing again (GroupContactExchange.onOffer).
     */
    static final String ANSWERED_OPTS_KEY = "air_answered_group_offers";
    /** As many as the desktop keeps (LocalStore::answeredOfferLimit): the oldest answer goes first. */
    static final int MAX_ANSWERED = 256;
    /**
     * KHANDAQ (PRS-02): the contacts the profile file of a restore or an import brought, as Pending without words, each
     * with when the file last saw them, 0 when it kept no time.
     */
    static final String RESTORED_OPTS_KEY = "air_restored_contacts";
    /** As many as the accepted ones: past it those the file saw longest ago go first. */
    static final int MAX_RESTORED = 1000;
    /** {@link #restoredSeenMs} of a key no file brought, or that linked here since. */
    static final long NOT_RESTORED = -1L;
    /** How long the open of such a profile waits, at most, for the mark to be kept. */
    private static final long RESTORED_WAIT_S = 20L;

    private static final String FIELD_PUBLIC_KEY = "public_key";
    private static final String FIELD_MESSAGE = "message";
    private static final String FIELD_RECEIVED_MS = "received_ms";
    // KHANDAQ (26.11.2026): an offer from a member of a group (GroupContactExchange).
    private static final String FIELD_GROUP_ADDRESS = "group_address";
    private static final String FIELD_GROUP_ID = "group_id";
    private static final String FIELD_GROUP_MEMBER = "group_member";
    private static final String FIELD_GROUP_NONCE = "group_nonce";
    private static final String FIELD_GROUP_MEMBER_NAME = "group_member_name";
    private static final String FIELD_GROUP_NAME = "group_name";
    static final Pattern ADDRESS = Pattern.compile("[0-9A-F]{76}");
    static final Pattern NONCE = Pattern.compile("[0-9a-f]{16}");
    static final Pattern PUBLIC_KEY = Pattern.compile("[0-9A-F]{64}");

    interface Listener
    {
        void onAirRequestsChanged();
    }

    /**
     * KHANDAQ (26.11.2026): what an offer from a member of a group adds to a request: their whole ID, the
     * group and their key in it, the offer's nonce, and the names the card shows. Accepting it sends our
     * contact request to that ID instead of adding the key (GroupContactExchange).
     */
    static final class GroupOffer
    {
        final String address;
        final String groupId;
        final String memberKey;
        final String nonce;
        final String memberName;
        final String groupName;

        GroupOffer(String address, String groupId, String memberKey, String nonce, String memberName,
                   String groupName)
        {
            this.address = address == null ? "" : address.trim().toUpperCase(Locale.ROOT);
            this.groupId = groupId == null ? "" : groupId.trim().toLowerCase(Locale.ROOT);
            this.memberKey = memberKey == null ? "" : memberKey.trim().toUpperCase(Locale.ROOT);
            this.nonce = nonce == null ? "" : nonce.trim().toLowerCase(Locale.ROOT);
            this.memberName = memberName == null ? "" : memberName.trim();
            this.groupName = groupName == null ? "" : groupName.trim();
        }

        /** Whole: an ID of 76 hex characters, a group, a member key of 64 and a nonce of 16. */
        boolean valid()
        {
            return ADDRESS.matcher(address).matches() && PUBLIC_KEY.matcher(memberKey).matches()
                   && NONCE.matcher(nonce).matches() && !groupId.isEmpty();
        }

        @Override
        public boolean equals(Object other)
        {
            if (this == other)
            {
                return true;
            }
            if (!(other instanceof GroupOffer))
            {
                return false;
            }
            final GroupOffer that = (GroupOffer) other;
            return address.equals(that.address) && groupId.equals(that.groupId) && memberKey.equals(that.memberKey)
                   && nonce.equals(that.nonce) && memberName.equals(that.memberName)
                   && groupName.equals(that.groupName);
        }

        @Override
        public int hashCode()
        {
            int result = address.hashCode();
            result = 31 * result + groupId.hashCode();
            result = 31 * result + memberKey.hashCode();
            result = 31 * result + nonce.hashCode();
            result = 31 * result + memberName.hashCode();
            result = 31 * result + groupName.hashCode();
            return result;
        }
    }

    /** One pending request. The key is the sender's 64-hex public key, upper case. */
    static final class Pending
    {
        final String publicKey;
        final String message;
        final long receivedMs;
        /** The offer behind it when it came from a member of a group; null for a Tox contact request. */
        final GroupOffer group;

        private Pending(String publicKey, String message, long receivedMs)
        {
            this(publicKey, message, receivedMs, null);
        }

        Pending(String publicKey, String message, long receivedMs, GroupOffer group)
        {
            this.publicKey = publicKey;
            this.message = message;
            this.receivedMs = receivedMs;
            this.group = group;
        }

        /**
         * An offer from a member of a group: its key is the one of the ID inside the offer. Null when the
         * offer is not whole or its ID is not that key's.
         */
        static Pending fromGroup(String publicKey, GroupOffer offer, long receivedMs)
        {
            final Pending plain = of(publicKey, "", receivedMs);
            if (plain == null || offer == null || !offer.valid() || !offer.address.startsWith(plain.publicKey))
            {
                return null;
            }
            return new Pending(plain.publicKey, "", plain.receivedMs, offer);
        }

        /** Returns null when the key is not a 64-hex public key. */
        static Pending of(String publicKey, String message, long receivedMs)
        {
            if (publicKey == null)
            {
                return null;
            }
            final String key = publicKey.trim().toUpperCase(Locale.ROOT);
            if (!PUBLIC_KEY.matcher(key).matches())
            {
                return null;
            }
            String text = message == null ? "" : message.trim();
            if (text.length() > MAX_MESSAGE_LENGTH)
            {
                int end = MAX_MESSAGE_LENGTH;
                if (Character.isHighSurrogate(text.charAt(end - 1)))
                {
                    end--;
                }
                text = text.substring(0, end);
            }
            return new Pending(key, text, Math.max(0L, receivedMs));
        }

        @Override
        public boolean equals(Object other)
        {
            if (this == other)
            {
                return true;
            }
            if (!(other instanceof Pending))
            {
                return false;
            }
            final Pending that = (Pending) other;
            return receivedMs == that.receivedMs && publicKey.equals(that.publicKey) && message.equals(that.message)
                   && (group == null ? that.group == null : group.equals(that.group));
        }

        @Override
        public int hashCode()
        {
            int result = publicKey.hashCode();
            result = 31 * result + message.hashCode();
            result = 31 * result + Long.hashCode(receivedMs);
            result = 31 * result + (group == null ? 0 : group.hashCode());
            return result;
        }

        @Override
        public String toString()
        {
            return "Pending{" + publicKey.substring(0, 8) + ", " + receivedMs + "}";
        }
    }

    private static final Comparator<Pending> NEWEST_FIRST = new Comparator<Pending>()
    {
        @Override
        public int compare(Pending a, Pending b)
        {
            final int byTime = Long.compare(b.receivedMs, a.receivedMs);
            return byTime != 0 ? byTime : a.publicKey.compareTo(b.publicKey);
        }
    };

    private static final Object LOCK = new Object();
    /** Newest first and unmodifiable; null until read from the database. */
    private static List<Pending> cache = null;
    /** The database the cache was read from: a profile switch replaces it, and the cache goes. */
    private static Object cacheSource = null;
    /** The requests we accepted, as Pending without their words; newest first, null until read. */
    private static List<Pending> acceptedCache = null;
    private static Object acceptedSource = null;
    /** The offers answered (ANSWERED_OPTS_KEY), oldest first; null until read. */
    private static List<String> answeredCache = null;
    private static Object answeredSource = null;
    /** The contacts a profile file brought (RESTORED_OPTS_KEY) by key, newest first; null until read. */
    private static Map<String, Pending> restoredCache = null;
    private static Object restoredSource = null;
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static ScheduledExecutorService writer = null;
    private static Handler mainHandler = null;
    /** KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the reads of the four values, each of which may fail. */
    private static final SettingRead REQUESTS_READ = new SettingRead(OPTS_KEY, TAG, LOCK, AirRequestStore::writer,
                                                                     () -> loadedLocked(true) != null);
    private static final SettingRead ACCEPTED_READ = new SettingRead(ACCEPTED_OPTS_KEY, TAG, LOCK,
                                                                     AirRequestStore::writer,
                                                                     () -> acceptedLoadedLocked(true) != null);
    private static final SettingRead ANSWERED_READ = new SettingRead(ANSWERED_OPTS_KEY, TAG, LOCK,
                                                                     AirRequestStore::writer,
                                                                     () -> answeredLoadedLocked(true) != null);
    private static final SettingRead RESTORED_READ = new SettingRead(RESTORED_OPTS_KEY, TAG, LOCK,
                                                                     AirRequestStore::writer,
                                                                     () -> restoredLoadedLocked(true) != null);

    private AirRequestStore()
    {
    }

    // ---- state ----

    /**
     * Pending requests, newest first. Reads the database the first time; call it off the main thread. KHANDAQ
     * (docs/KEEP-HISTORY.md, SYS-08): none while they do not read.
     */
    static List<Pending> snapshot()
    {
        synchronized (LOCK)
        {
            final List<Pending> list = loadedLocked(false);
            return (list == null) ? Collections.<Pending>emptyList() : list;
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the waiting requests as {@link #snapshot} gives them, null while they do
     * not read.
     */
    @Nullable
    static List<Pending> readOrNull()
    {
        synchronized (LOCK)
        {
            return loadedLocked(false);
        }
    }

    /**
     * KHANDAQ (SYS-08): whether a request or an offer that came waits, unseen, for the requests and the offers answered
     * to read, {@code judgeAgain} judging it then. False while nothing waits: the caller judges it now.
     */
    static boolean holdsUntilRead(final Runnable judgeAgain)
    {
        synchronized (LOCK)
        {
            if (TrifaToxService.orma == null)
            {
                return false;
            }
            if (loadedLocked(false) == null)
            {
                REQUESTS_READ.hold(judgeAgain);
                return true;
            }
            if (answeredLoadedLocked(false) == null)
            {
                ANSWERED_READ.hold(judgeAgain);
                return true;
            }
            return false;
        }
    }

    /** For a unit test: returns once what the writer thread was given until now has run. */
    static void awaitWritesForTest() throws Exception
    {
        writer().submit(() -> {
        }).get(20, TimeUnit.SECONDS);
    }

    /** Keeps a request; a second request from the same key replaces the first. */
    static void add(String publicKey, String message, long receivedMs)
    {
        add(Pending.of(publicKey, message, receivedMs));
    }

    /** Keeps a request as it is, also an offer from a member of a group; a second one from the key replaces it. */
    static void add(Pending incoming)
    {
        if (incoming == null)
        {
            Log.i(TAG, "add: ignored a request without a valid public key");
            return;
        }
        final String json;
        final String aside;
        synchronized (LOCK)
        {
            final List<Pending> current = loadedLocked(false);
            if (current == null)
            {
                // KHANDAQ (SYS-08): kept once the requests read.
                REQUESTS_READ.hold(() -> add(incoming));
                return;
            }
            cache = withAdded(current, incoming);
            json = encode(cache);
            aside = REQUESTS_READ.takeAside(cacheSource);
        }
        persist(OPTS_KEY, json, aside);
        notifyListeners();
    }

    /**
     * Removes the request from this key and returns it, for an undo; null when there was none. KHANDAQ (SYS-08): null
     * too while the requests do not read, and it goes once they read.
     */
    static Pending remove(String publicKey)
    {
        final Pending probe = Pending.of(publicKey, "", 0);
        if (probe == null)
        {
            return null;
        }
        final Pending removed;
        final String json;
        final String aside;
        synchronized (LOCK)
        {
            final List<Pending> current = loadedLocked(false);
            if (current == null)
            {
                REQUESTS_READ.hold(() -> remove(publicKey));
                return null;
            }
            removed = find(current, probe.publicKey);
            if (removed == null)
            {
                return null;
            }
            cache = without(current, Collections.singleton(probe.publicKey));
            json = cache.isEmpty() ? null : encode(cache);
            aside = REQUESTS_READ.takeAside(cacheSource);
        }
        persist(OPTS_KEY, json, aside);
        notifyListeners();
        return removed;
    }

    /** Puts back a request taken by {@link #remove}, with its original time. */
    static void restore(Pending pending)
    {
        if (pending != null)
        {
            add(pending);
        }
    }

    /** The waiting request from this key, or null. */
    static Pending find(String publicKey)
    {
        final Pending probe = Pending.of(publicKey, "", 0);
        if (probe == null)
        {
            return null;
        }
        synchronized (LOCK)
        {
            final List<Pending> current = loadedLocked(false);
            return (current == null) ? null : find(current, probe.publicKey);
        }
    }

    /**
     * KHANDAQ (CNT-11, inbox #141): the offer from this key takes {@code name} for its member when it kept none (no name,
     * or the label of the member's key): a name learned after the offer came. Kept and told like any other change;
     * nothing happens when the offer is gone, has a name already, or {@code name} is none.
     */
    static void nameMember(String publicKey, String name)
    {
        final String json;
        final String aside;
        synchronized (LOCK)
        {
            final List<Pending> current = loadedLocked(false);
            if (current == null)
            {
                // KHANDAQ (SYS-08): named once the requests read.
                REQUESTS_READ.hold(() -> nameMember(publicKey, name));
                return;
            }
            final List<Pending> named = withMemberNamed(current, publicKey, name);
            if (named == current)
            {
                return;
            }
            cache = named;
            json = encode(named);
            aside = REQUESTS_READ.takeAside(cacheSource);
        }
        persist(OPTS_KEY, json, aside);
        notifyListeners();
    }

    /** Drops requests from keys that are already contacts, such as one accepted on another path. */
    static void forget(Collection<String> knownPublicKeys)
    {
        if (knownPublicKeys == null || knownPublicKeys.isEmpty())
        {
            return;
        }
        final String json;
        final String aside;
        synchronized (LOCK)
        {
            final List<Pending> current = loadedLocked(false);
            if (current == null)
            {
                // KHANDAQ (SYS-08): the list is built again once the requests read, and asks this again then.
                return;
            }
            final List<Pending> kept = without(current, knownPublicKeys);
            if (kept.size() == current.size())
            {
                return;
            }
            cache = kept;
            json = kept.isEmpty() ? null : encode(kept);
            aside = REQUESTS_READ.takeAside(cacheSource);
        }
        persist(OPTS_KEY, json, aside);
        notifyListeners();
    }

    /**
     * Notes that we accepted the request from this key. Call it before the contact is added, so that no
     * build of the list sees the new contact without the mark, and before {@link #remove}: the mark takes
     * the time the waiting request reached us (the person was online then), 0 when none waits.
     */
    static void markAccepted(String publicKey)
    {
        final String json;
        final String aside;
        synchronized (LOCK)
        {
            // KHANDAQ (SYS-08): marked once both read.
            final List<Pending> waiting = loadedLocked(false);
            if (waiting == null)
            {
                REQUESTS_READ.hold(() -> markAccepted(publicKey));
                return;
            }
            final List<Pending> accepted = acceptedLoadedLocked(false);
            if (accepted == null)
            {
                ACCEPTED_READ.hold(() -> markAccepted(publicKey));
                return;
            }
            final Pending mark = acceptedMark(waiting, publicKey);
            if (mark == null)
            {
                return;
            }
            acceptedCache = withAdded(accepted, mark, MAX_ACCEPTED);
            json = encode(acceptedCache);
            aside = ACCEPTED_READ.takeAside(acceptedSource);
        }
        persist(ACCEPTED_OPTS_KEY, json, aside);
    }

    /**
     * KHANDAQ (SYS-08): Accept pressed by the person, marked as {@link #markAccepted} marks it; false when the requests
     * or the marks do not read, read again now: nothing is marked then, and the caller adds no contact.
     */
    static boolean markAcceptedByThePerson(final String publicKey)
    {
        synchronized (LOCK)
        {
            if (loadedLocked(true) == null || acceptedLoadedLocked(true) == null)
            {
                return false;
            }
            markAccepted(publicKey);
            return true;
        }
    }

    /**
     * When the request we accepted from this key reached us, 0 when that is not known, or
     * {@link #NOT_ACCEPTED}. Reads the database the first time; call it off the main thread.
     */
    static long acceptedRequestMs(String publicKey)
    {
        synchronized (LOCK)
        {
            // KHANDAQ (SYS-08): marks that do not read show none.
            final List<Pending> accepted = acceptedLoadedLocked(false);
            return (accepted == null) ? NOT_ACCEPTED : acceptedMs(accepted, publicKey);
        }
    }

    /**
     * The key is no longer one whose request we accepted: the contact is removed, or we asked them ourselves. KHANDAQ
     * (PRS-02): nor one a profile file brought; a contact added again is a new one.
     */
    static void forgetAccepted(String publicKey)
    {
        final Pending probe = Pending.of(publicKey, "", 0);
        if (probe == null)
        {
            return;
        }
        forgetRestored(probe.publicKey);
        forgetAcceptedMark(probe.publicKey);
    }

    /** The mark of the request we accepted from this key goes; KHANDAQ (SYS-08): once the marks read. */
    private static void forgetAcceptedMark(final String publicKey)
    {
        final String json;
        final String aside;
        synchronized (LOCK)
        {
            final List<Pending> current = acceptedLoadedLocked(false);
            if (current == null)
            {
                ACCEPTED_READ.hold(() -> forgetAcceptedMark(publicKey));
                return;
            }
            if (find(current, publicKey) == null)
            {
                return;
            }
            acceptedCache = without(current, Collections.singleton(publicKey));
            json = acceptedCache.isEmpty() ? null : encode(acceptedCache);
            aside = ACCEPTED_READ.takeAside(acceptedSource);
        }
        persist(ACCEPTED_OPTS_KEY, json, aside);
    }

    /**
     * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9, rule 3): the contacts the profile file of a restore or an
     * import brought, with when it last saw each (ToxSaveSummary.contactsSeen), in place of any kept before. Kept
     * before this returns: toxcore starts right after the open, and a start cut short does not read the file again.
     * Not on the main thread.
     */
    static void markRestored(Map<String, Long> seenMs)
    {
        final List<Pending> marks = restoredOf(seenMs);
        final String json = marks.isEmpty() ? null : encode(marks);
        // The writer runs its writes one by one, in their order: once what follows this one ran, the mark is kept.
        final FutureTask<Void> kept = new FutureTask<>(() -> null);
        final ExecutorService executor;
        synchronized (LOCK)
        {
            // KHANDAQ (SYS-08): read first, so that a value this version cannot read is set aside before these go in
            // its place; one that does not read is replaced all the same, as before.
            restoredLoadedLocked(true);
            final Object source = TrifaToxService.orma;
            final String aside = RESTORED_READ.takeAside(source);
            restoredCache = byKey(marks);
            restoredSource = source;
            // Queued under the lock: the writes land in the order the mark changed.
            persist(RESTORED_OPTS_KEY, json, aside);
            executor = writer;
        }
        executor.execute(kept);
        try
        {
            kept.get(RESTORED_WAIT_S, TimeUnit.SECONDS);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
        catch (ExecutionException | TimeoutException e)
        {
            Log.i(TAG, "markRestored:EE:" + e.getClass().getSimpleName());
        }
    }

    /**
     * When the profile file of a restore or an import last saw this key, 0 when it kept no time, or
     * {@link #NOT_RESTORED}: it did not bring them, or they linked here since. Reads the database the first time; call
     * it off the main thread.
     */
    static long restoredSeenMs(String publicKey)
    {
        synchronized (LOCK)
        {
            // KHANDAQ (SYS-08): marks that do not read show none.
            final Map<String, Pending> restored = restoredLoadedLocked(false);
            return (restored == null) ? NOT_RESTORED : restoredMs(restored, publicKey);
        }
    }

    /**
     * KHANDAQ (PRS-02): this key linked here, or is no contact any more: the time a profile file kept of them goes, and
     * the times this device keeps from then on are its own.
     */
    static void forgetRestored(String publicKey)
    {
        final Pending probe = Pending.of(publicKey, "", 0);
        if (probe == null)
        {
            return;
        }
        synchronized (LOCK)
        {
            final Map<String, Pending> current = restoredLoadedLocked(false);
            if (current == null)
            {
                // KHANDAQ (SYS-08): it goes once the marks read.
                RESTORED_READ.hold(() -> forgetRestored(publicKey));
                return;
            }
            if (!current.containsKey(probe.publicKey))
            {
                return;
            }
            final Map<String, Pending> next = new LinkedHashMap<>(current);
            next.remove(probe.publicKey);
            restoredCache = Collections.unmodifiableMap(next);
            persist(RESTORED_OPTS_KEY, next.isEmpty() ? null : encode(new ArrayList<>(next.values())),
                    RESTORED_READ.takeAside(restoredSource));
        }
    }

    /**
     * KHANDAQ (01.12.2026): Decline on a card. The request goes as with {@link #remove}, and an offer of a member of a
     * group is kept as answered: the same offer handed over again later waits for nothing ({@link #isAnswered}).
     */
    static Pending decline(String publicKey)
    {
        final Pending declined = remove(publicKey);
        if (declined != null && declined.group != null)
        {
            markAnswered(declined.group);
        }
        return declined;
    }

    /** KHANDAQ (SYS-08): what Decline pressed by the person came to. */
    enum Declined
    {
        DECLINED, NOT_WAITING, NOT_READ
    }

    /**
     * KHANDAQ (SYS-08): Decline pressed by the person, as {@link #decline} declines; NOT_READ when the requests, or for
     * an offer the offers answered, do not read, read again now: nothing changes then, and the card stays.
     */
    static Declined declineByThePerson(final String publicKey)
    {
        final Pending probe = Pending.of(publicKey, "", 0);
        if (probe == null)
        {
            return Declined.NOT_WAITING;
        }
        synchronized (LOCK)
        {
            final List<Pending> current = loadedLocked(true);
            if (current == null)
            {
                return Declined.NOT_READ;
            }
            final Pending waiting = find(current, probe.publicKey);
            if (waiting == null)
            {
                return Declined.NOT_WAITING;
            }
            if (waiting.group != null && answeredLoadedLocked(true) == null)
            {
                return Declined.NOT_READ;
            }
            return (decline(publicKey) != null) ? Declined.DECLINED : Declined.NOT_WAITING;
        }
    }

    /** KHANDAQ (01.12.2026): keeps the offer of a member of a group as answered, declined or accepted. */
    static void markAnswered(GroupOffer offer)
    {
        final String key = offer == null ? null : offerKey(offer.groupId, offer.memberKey, offer.nonce);
        if (key == null)
        {
            return;
        }
        final String json;
        final String aside;
        synchronized (LOCK)
        {
            final List<String> answered = answeredLoadedLocked(false);
            if (answered == null)
            {
                // KHANDAQ (SYS-08): kept as answered once the answers read.
                ANSWERED_READ.hold(() -> markAnswered(offer));
                return;
            }
            answeredCache = withAnswered(answered, key, MAX_ANSWERED);
            json = encodeAnswered(answeredCache);
            aside = ANSWERED_READ.takeAside(answeredSource);
        }
        persist(ANSWERED_OPTS_KEY, json, aside);
    }

    /**
     * KHANDAQ (01.12.2026): whether the offer of this member of the group with this nonce was answered on this device.
     * Reads the database the first time; call it off the main thread.
     */
    static boolean isAnswered(String groupId, String memberKey, String nonce)
    {
        final String key = offerKey(groupId, memberKey, nonce);
        if (key == null)
        {
            return false;
        }
        synchronized (LOCK)
        {
            // KHANDAQ (SYS-08): an offer that came waits for the answers first (holdsUntilRead).
            final List<String> answered = answeredLoadedLocked(false);
            return (answered != null) && answered.contains(key);
        }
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
            cacheSource = null;
            acceptedCache = null;
            acceptedSource = null;
            answeredCache = null;
            answeredSource = null;
            restoredCache = null;
            restoredSource = null;
        }
        notifyListeners();
    }

    static void addListener(Listener listener)
    {
        if (listener != null)
        {
            LISTENERS.addIfAbsent(listener);
        }
    }

    static void removeListener(Listener listener)
    {
        LISTENERS.remove(listener);
    }

    /**
     * The requests of the open database, read the first time. KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): null while they
     * do not read, with nothing kept for them (SettingRead); once they read, what waited for them is done, and what
     * showed none hears. So for the three values below.
     */
    @Nullable
    private static List<Pending> loadedLocked(final boolean now)
    {
        final Object source = TrifaToxService.orma;
        if (source == null)
        {
            // The database is not open yet (or any more); nothing can be read or kept.
            return cache == null ? Collections.<Pending>emptyList() : cache;
        }
        if (cache == null || cacheSource != source)
        {
            final boolean wasUnread = REQUESTS_READ.unread(source);
            final String stored;
            try
            {
                stored = REQUESTS_READ.read(source, now);
            }
            catch (HelperGeneric.GOptsUnread e)
            {
                return null;
            }
            cache = decode(stored);
            cacheSource = source;
            settled(REQUESTS_READ, source, wasUnread);
        }
        return cache;
    }

    @Nullable
    private static List<Pending> acceptedLoadedLocked(final boolean now)
    {
        final Object source = TrifaToxService.orma;
        if (source == null)
        {
            return acceptedCache == null ? Collections.<Pending>emptyList() : acceptedCache;
        }
        if (acceptedCache == null || acceptedSource != source)
        {
            final boolean wasUnread = ACCEPTED_READ.unread(source);
            final String stored;
            try
            {
                stored = ACCEPTED_READ.read(source, now);
            }
            catch (HelperGeneric.GOptsUnread e)
            {
                return null;
            }
            acceptedCache = decode(stored, MAX_ACCEPTED);
            acceptedSource = source;
            settled(ACCEPTED_READ, source, wasUnread);
        }
        return acceptedCache;
    }

    @Nullable
    private static List<String> answeredLoadedLocked(final boolean now)
    {
        final Object source = TrifaToxService.orma;
        if (source == null)
        {
            return answeredCache == null ? Collections.<String>emptyList() : answeredCache;
        }
        if (answeredCache == null || answeredSource != source)
        {
            final boolean wasUnread = ANSWERED_READ.unread(source);
            final String stored;
            try
            {
                stored = ANSWERED_READ.read(source, now);
            }
            catch (HelperGeneric.GOptsUnread e)
            {
                return null;
            }
            answeredCache = decodeAnswered(stored, MAX_ANSWERED);
            answeredSource = source;
            settled(ANSWERED_READ, source, wasUnread);
        }
        return answeredCache;
    }

    @Nullable
    private static Map<String, Pending> restoredLoadedLocked(final boolean now)
    {
        final Object source = TrifaToxService.orma;
        if (source == null)
        {
            return restoredCache == null ? Collections.<String, Pending>emptyMap() : restoredCache;
        }
        if (restoredCache == null || restoredSource != source)
        {
            final boolean wasUnread = RESTORED_READ.unread(source);
            final String stored;
            try
            {
                stored = RESTORED_READ.read(source, now);
            }
            catch (HelperGeneric.GOptsUnread e)
            {
                return null;
            }
            restoredCache = byKey(decode(stored, MAX_RESTORED));
            restoredSource = source;
            settled(RESTORED_READ, source, wasUnread);
        }
        return restoredCache;
    }

    /** KHANDAQ (SYS-08): a value of {@code source} read: what waited for it is done, and what showed none hears. */
    private static void settled(final SettingRead read, final Object source, final boolean wasUnread)
    {
        read.settled(source);
        if (wasUnread)
        {
            notifyListeners();
        }
    }

    private static ScheduledExecutorService writer()
    {
        synchronized (LOCK)
        {
            if (writer == null)
            {
                writer = Executors.newSingleThreadScheduledExecutor(runnable -> {
                    final Thread thread = new Thread(runnable, "air-requests-writer");
                    thread.setDaemon(true);
                    return thread;
                });
            }
            return writer;
        }
    }

    private static void persist(final String optsKey, final String jsonOrNull, @Nullable final String aside)
    {
        writer().execute(() -> {
            if (TrifaToxService.orma == null)
            {
                return;
            }
            if (aside != null)
            {
                // KHANDAQ (SYS-08): a value this version could not read goes under a key of its own first.
                HelperGeneric.set_g_opts_aside(optsKey, aside);
            }
            if (jsonOrNull == null)
            {
                HelperGeneric.del_g_opts(optsKey);
            }
            else
            {
                HelperGeneric.set_g_opts(optsKey, jsonOrNull);
            }
        });
    }

    private static void notifyListeners()
    {
        final Handler handler;
        synchronized (LOCK)
        {
            if (mainHandler == null)
            {
                mainHandler = new Handler(Looper.getMainLooper());
            }
            handler = mainHandler;
        }
        handler.post(() -> {
            for (Listener listener : LISTENERS)
            {
                listener.onAirRequestsChanged();
            }
        });
    }

    // ---- pure list rules (unit tested) ----

    /** Whether {@code name} names the member of this key: something is left of it once cleaned, and not their key's label. */
    static boolean isMemberName(String name, String memberKey)
    {
        // The label first: cleaning takes its "#" away, and what is left of it would pass for a name.
        if (name == null || NameRules.isKeyLabel(name, memberKey))
        {
            return false;
        }
        final String cleaned = NameRules.sanitizeIncomingName(name);
        return !cleaned.isEmpty() && !NameRules.isKeyLabel(cleaned, memberKey);
    }

    /** Whether an offer kept no name for its member (none, or the label of their key: the card shows the label then). */
    static boolean memberUnnamed(GroupOffer offer)
    {
        return offer != null && !isMemberName(offer.memberName, offer.memberKey);
    }

    /**
     * The list with the offer from this key naming its member {@code name} (cleaned), when it kept none; the same list
     * when nothing changes: no such offer, a name kept already, or {@code name} is none.
     */
    static List<Pending> withMemberNamed(List<Pending> current, String publicKey, String name)
    {
        final Pending probe = Pending.of(publicKey, "", 0);
        if (current == null || probe == null)
        {
            return current;
        }
        for (int i = 0; i < current.size(); i++)
        {
            final Pending existing = current.get(i);
            if (!existing.publicKey.equals(probe.publicKey))
            {
                continue;
            }
            final GroupOffer offer = existing.group;
            if (offer == null || !memberUnnamed(offer) || !isMemberName(name, offer.memberKey))
            {
                return current;
            }
            final List<Pending> next = new ArrayList<>(current);
            next.set(i, new Pending(existing.publicKey, existing.message, existing.receivedMs,
                                    new GroupOffer(offer.address, offer.groupId, offer.memberKey, offer.nonce,
                                                   NameRules.sanitizeIncomingName(name), offer.groupName)));
            return Collections.unmodifiableList(next);
        }
        return current;
    }

    /** The list with the request added: one entry per key, newest first, at most MAX_REQUESTS. */
    static List<Pending> withAdded(List<Pending> current, Pending incoming)
    {
        return withAdded(current, incoming, MAX_REQUESTS);
    }

    /** As above, at most {@code max} entries. */
    static List<Pending> withAdded(List<Pending> current, Pending incoming, int max)
    {
        final List<Pending> next = new ArrayList<>(current.size() + 1);
        Pending merged = incoming;
        for (Pending existing : current)
        {
            if (existing.publicKey.equals(incoming.publicKey))
            {
                // A repeated request keeps the newer time; an empty repeat keeps the earlier words, and a Tox
                // request after an offer from a group keeps the offer, which Accept answers in full.
                final String message = incoming.message.isEmpty() ? existing.message : incoming.message;
                final GroupOffer group = incoming.group != null ? incoming.group : existing.group;
                merged = new Pending(incoming.publicKey, message, Math.max(existing.receivedMs, incoming.receivedMs),
                                     group);
            }
            else
            {
                next.add(existing);
            }
        }
        next.add(merged);
        Collections.sort(next, NEWEST_FIRST);
        while (next.size() > max)
        {
            next.remove(next.size() - 1);
        }
        return Collections.unmodifiableList(next);
    }

    /**
     * The mark of a request we accept from this key: the time the waiting request reached us, never its
     * words; 0 when none waits. Null when the key is not a 64-hex public key.
     */
    static Pending acceptedMark(List<Pending> waiting, String publicKey)
    {
        final Pending probe = Pending.of(publicKey, "", 0);
        if (probe == null)
        {
            return null;
        }
        final Pending request = find(waiting, probe.publicKey);
        return request == null ? probe : Pending.of(probe.publicKey, "", request.receivedMs);
    }

    /** When the accepted request from this key reached us, 0 when not known, or NOT_ACCEPTED. */
    static long acceptedMs(List<Pending> accepted, String publicKey)
    {
        final Pending probe = Pending.of(publicKey, "", 0);
        final Pending mark = probe == null ? null : find(accepted, probe.publicKey);
        return mark == null ? NOT_ACCEPTED : mark.receivedMs;
    }

    /**
     * KHANDAQ (PRS-02): the marks of the contacts a profile file brought, from their keys and when it last saw each, in
     * milliseconds (none or below 0: no time): one per key, newest first, at most MAX_RESTORED. What is no public key
     * is left out.
     */
    static List<Pending> restoredOf(Map<String, Long> seenMs)
    {
        List<Pending> marks = Collections.emptyList();
        if (seenMs == null)
        {
            return marks;
        }
        for (Map.Entry<String, Long> entry : seenMs.entrySet())
        {
            final Long ms = entry.getValue();
            final Pending mark = Pending.of(entry.getKey(), "", ms == null ? 0L : ms);
            if (mark != null)
            {
                marks = withAdded(marks, mark, MAX_RESTORED);
            }
        }
        return marks;
    }

    /** The marks by their key, in their order. */
    static Map<String, Pending> byKey(List<Pending> marks)
    {
        final Map<String, Pending> byKey = new LinkedHashMap<>();
        for (Pending mark : marks)
        {
            byKey.put(mark.publicKey, mark);
        }
        return Collections.unmodifiableMap(byKey);
    }

    /** When the file last saw this key, 0 when it kept no time, or NOT_RESTORED. */
    static long restoredMs(Map<String, Pending> byKey, String publicKey)
    {
        final Pending probe = Pending.of(publicKey, "", 0);
        final Pending mark = probe == null ? null : byKey.get(probe.publicKey);
        return mark == null ? NOT_RESTORED : mark.receivedMs;
    }

    /**
     * KHANDAQ (01.12.2026): one offer of a member of a group, the same in every copy of it: "group:member:nonce", the
     * group's id in lower case, the member's key in upper case, the nonce in lower case. Null when one is not whole.
     */
    static String offerKey(String groupId, String memberKey, String nonce)
    {
        if (groupId == null || memberKey == null || nonce == null)
        {
            return null;
        }
        final String group = groupId.trim().toLowerCase(Locale.ROOT);
        final String member = memberKey.trim().toUpperCase(Locale.ROOT);
        final String marker = nonce.trim().toLowerCase(Locale.ROOT);
        if (group.isEmpty() || group.indexOf(':') >= 0 || !PUBLIC_KEY.matcher(member).matches()
            || !NONCE.matcher(marker).matches())
        {
            return null;
        }
        return group + ":" + member + ":" + marker;
    }

    /** KHANDAQ (01.12.2026): the answered offers with this one last, at most {@code max}: the oldest go first. */
    static List<String> withAnswered(List<String> current, String key, int max)
    {
        final List<String> next = new ArrayList<>(current.size() + 1);
        for (String kept : current)
        {
            if (!kept.equals(key))
            {
                next.add(kept);
            }
        }
        next.add(key);
        while (next.size() > max)
        {
            next.remove(0);
        }
        return Collections.unmodifiableList(next);
    }

    static String encodeAnswered(List<String> answered)
    {
        final JsonArray array = new JsonArray();
        for (String key : answered)
        {
            array.add(key);
        }
        return array.toString();
    }

    /** Reads what {@link #encodeAnswered} wrote, at most {@code max}. Damaged entries are skipped, never fatal. */
    static List<String> decodeAnswered(String json, int max)
    {
        List<String> result = Collections.emptyList();
        if (json == null || json.trim().isEmpty())
        {
            return result;
        }
        final JsonElement root;
        try
        {
            root = JsonParser.parseString(json);
        }
        catch (RuntimeException e)
        {
            return result;
        }
        if (!root.isJsonArray())
        {
            return result;
        }
        for (JsonElement element : root.getAsJsonArray())
        {
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
            {
                continue;
            }
            final String[] parts = element.getAsString().split(":", -1);
            final String key = parts.length == 3 ? offerKey(parts[0], parts[1], parts[2]) : null;
            if (key != null)
            {
                result = withAnswered(result, key, max);
            }
        }
        return result;
    }

    static List<Pending> without(List<Pending> current, Collection<String> publicKeys)
    {
        final List<Pending> next = new ArrayList<>(current.size());
        for (Pending existing : current)
        {
            if (!containsKey(publicKeys, existing.publicKey))
            {
                next.add(existing);
            }
        }
        return Collections.unmodifiableList(next);
    }

    static String encode(List<Pending> requests)
    {
        final JsonArray array = new JsonArray();
        for (Pending pending : requests)
        {
            final JsonObject object = new JsonObject();
            object.addProperty(FIELD_PUBLIC_KEY, pending.publicKey);
            object.addProperty(FIELD_MESSAGE, pending.message);
            object.addProperty(FIELD_RECEIVED_MS, pending.receivedMs);
            if (pending.group != null)
            {
                object.addProperty(FIELD_GROUP_ADDRESS, pending.group.address);
                object.addProperty(FIELD_GROUP_ID, pending.group.groupId);
                object.addProperty(FIELD_GROUP_MEMBER, pending.group.memberKey);
                object.addProperty(FIELD_GROUP_NONCE, pending.group.nonce);
                object.addProperty(FIELD_GROUP_MEMBER_NAME, pending.group.memberName);
                object.addProperty(FIELD_GROUP_NAME, pending.group.groupName);
            }
            array.add(object);
        }
        return array.toString();
    }

    /** Reads what {@link #encode} wrote. Damaged entries are skipped, never fatal. */
    static List<Pending> decode(String json)
    {
        return decode(json, MAX_REQUESTS);
    }

    /** As above, keeping at most {@code max} entries. */
    static List<Pending> decode(String json, int max)
    {
        List<Pending> result = Collections.emptyList();
        if (json == null || json.trim().isEmpty())
        {
            return result;
        }
        final JsonElement root;
        try
        {
            root = JsonParser.parseString(json);
        }
        catch (RuntimeException e)
        {
            return result;
        }
        if (!root.isJsonArray())
        {
            return result;
        }
        for (JsonElement element : root.getAsJsonArray())
        {
            if (!element.isJsonObject())
            {
                continue;
            }
            final JsonObject object = element.getAsJsonObject();
            Pending pending = Pending.of(stringField(object, FIELD_PUBLIC_KEY), stringField(object, FIELD_MESSAGE),
                                         longField(object, FIELD_RECEIVED_MS));
            final String groupAddress = stringField(object, FIELD_GROUP_ADDRESS);
            if (pending != null && groupAddress != null)
            {
                // A damaged offer is no request at all: its Accept could not answer it.
                pending = Pending.fromGroup(pending.publicKey, new GroupOffer(
                        groupAddress, stringField(object, FIELD_GROUP_ID), stringField(object, FIELD_GROUP_MEMBER),
                        stringField(object, FIELD_GROUP_NONCE), stringField(object, FIELD_GROUP_MEMBER_NAME),
                        stringField(object, FIELD_GROUP_NAME)), pending.receivedMs);
            }
            if (pending != null)
            {
                result = withAdded(result, pending, max);
            }
        }
        return result;
    }

    private static Pending find(List<Pending> requests, String publicKey)
    {
        for (Pending pending : requests)
        {
            if (pending.publicKey.equals(publicKey))
            {
                return pending;
            }
        }
        return null;
    }

    private static boolean containsKey(Collection<String> publicKeys, String publicKey)
    {
        for (String key : publicKeys)
        {
            if (key != null && key.equalsIgnoreCase(publicKey))
            {
                return true;
            }
        }
        return false;
    }

    private static String stringField(JsonObject object, String name)
    {
        final JsonElement value = object.get(name);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
        {
            return null;
        }
        return value.getAsString();
    }

    private static long longField(JsonObject object, String name)
    {
        final JsonElement value = object.get(name);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
        {
            return 0L;
        }
        try
        {
            return value.getAsLong();
        }
        catch (NumberFormatException e)
        {
            return 0L;
        }
    }
}
