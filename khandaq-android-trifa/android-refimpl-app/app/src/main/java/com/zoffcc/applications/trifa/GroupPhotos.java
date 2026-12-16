package com.zoffcc.applications.trifa;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * KHANDAQ (docs/GROUP-PHOTO.md): a group's photo on this device: the three packets as they come (both packet paths of
 * MainActivity, before the mute check), the state and the JPEG held (GroupPhotoBook), the asks for a JPEG missing and
 * their waits, the answers, what goes to a peer that joins, a change made here, and what the screens use.
 *
 * <p>For the screens (the redesign draws them):
 * <ul>
 *   <li>{@link #canEdit}: whether Set, Change and Remove are offered now (rules 1 to 3);</li>
 *   <li>{@link #photo}: the photo to draw on a group's tile, for ChatBubbleUiHelper.load_peer_photo, or null for the
 *       initials (rules 11 and 34); {@link #photoKey}: a key that changes with the picture;</li>
 *   <li>{@link #set} and {@link #remove}: a change by our founder or moderator (rules 6, 7, 13, 19 and 26);</li>
 *   <li>{@link #addListener}: told on the main thread when a group's photo, or its having none, changed here.</li>
 * </ul>
 *
 * <p>Every state change runs on one thread of its own, so the waits, the counts and the store never race. The counts
 * are kept in memory (rule 27). Logs name a group by its number and say what happened, never a JPEG, a hash or a
 * state (rule 33).
 */
final class GroupPhotos
{
    private static final String TAG = "trifa.GroupPhoto";

    /** What a change made here came to. */
    enum Result
    {
        DONE,
        /** Not a founder or moderator of the group now, or Khandaq Community (rules 1 and 3). */
        NOT_ALLOWED,
        /** The group is not connected on this device (rule 2). */
        NOT_CONNECTED,
        /** "This picture is too small." (rule 6) */
        TOO_SMALL,
        /** "This picture could not be used." (rule 7) */
        UNUSABLE,
        /** The store refused it. */
        FAILED
    }

    /** Told on the main thread when a group's photo, or its having none, changed on this device. */
    interface Listener
    {
        void onGroupPhotoChanged(String groupId);
    }

    /** What GroupPhotos needs of the app: its thread, its clock, toxcore, the decoder and the group's log. */
    interface Platform
    {
        long nowMs();

        int random(int bound);

        /** Runs on the photo thread. */
        void run(Runnable task);

        /** Runs on the photo thread after the delay; what it returns cancels it. */
        Runnable schedule(Runnable task, long delayMs);

        /** Runs on the photo thread and waits for its result. */
        <T> T call(Callable<T> task) throws Exception;

        long groupNumber(String groupId);

        @Nullable
        String groupId(long groupNumber);

        boolean connected(long groupNumber);

        int selfRole(long groupNumber);

        @Nullable
        String selfKey(long groupNumber);

        int peerRole(long groupNumber, long peerId);

        @Nullable
        String peerKey(long groupNumber, long peerId);

        /** The peer number of a member online by its key, below 0 when it is not online. */
        long peerId(String groupId, String peerKey);

        /** The peers online now, ourselves left out. */
        long[] peers(long groupNumber);

        boolean sendGroup(long groupNumber, byte[] packet);

        boolean sendPrivate(long groupNumber, long peerId, byte[] packet);

        /** Whether the decoder of the device decodes the JPEG (rules 9 and 24). */
        boolean decodes(byte[] jpeg);

        /** The service line of rule 37, naming the peer (ourselves for our own change). */
        void line(String groupId, long groupNumber, long peerId, boolean removed);

        /** The listeners, on the main thread. */
        void changed(String groupId);
    }

    private static volatile GroupPhotos instance;
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private final Platform platform;
    private final GroupPhotoBook book;

    // Everything below is the photo thread's alone.
    private final Map<String, Asks> asks = new HashMap<>();
    /** The times (s) a group's JPEGs were taken, for the 20 a day of rule 23. */
    private final Map<String, List<Long>> taken = new HashMap<>();
    private final Map<String, Runnable> budgetWaits = new HashMap<>();
    /** A group's state whose JPEG this device could not decode (rule 24): not asked for again. */
    private final Map<String, GroupPhotoRules.State> undecodable = new HashMap<>();
    /** The time (s) we last answered an ask of a member of a group, by group and key (rule 25). */
    private final Map<String, Long> lastAnswer = new HashMap<>();
    /** The times (s) we answered an ask, over all groups (rule 25). */
    private final List<Long> answered = new ArrayList<>();
    /** When a change of ours last went to the group (ms), and the one held back for the 30 s (rule 26). */
    private final Map<String, Long> changeSentMs = new HashMap<>();
    private final Map<String, Runnable> changeWaits = new HashMap<>();

    /** The asks for the JPEG of the state held (rule 21). */
    private static final class Asks
    {
        final GroupPhotoRules.State state;
        /** The peers that sent that state, by key, in the order they sent it. */
        final LinkedHashSet<String> senders = new LinkedHashSet<>();
        final Set<String> asked = new HashSet<>();
        /** The peer asked now, whose answer is waited for 10 s. */
        @Nullable
        String out;
        @Nullable
        Runnable waitCancel;
        /** The JPEG of a change is on its way to the group: the first ask waits for it (rule 19). */
        @Nullable
        Runnable graceCancel;

        Asks(final GroupPhotoRules.State state)
        {
            this.state = state;
        }

        void stop()
        {
            cancel(waitCancel);
            waitCancel = null;
            cancel(graceCancel);
            graceCancel = null;
            out = null;
        }
    }

    GroupPhotos(final Platform platform, final GroupPhotoBook book)
    {
        this.platform = platform;
        this.book = book;
    }

    static GroupPhotos get()
    {
        GroupPhotos g = instance;
        if (g == null)
        {
            synchronized (GroupPhotos.class)
            {
                g = instance;
                if (g == null)
                {
                    g = new GroupPhotos(new AppPlatform(), GroupPhotoBook.app());
                    instance = g;
                }
            }
        }
        return g;
    }

    /** Tests: the GroupPhotos the static calls use. */
    static void use(@Nullable final GroupPhotos photos)
    {
        instance = photos;
    }

    // ---- what the rest of the app calls ----

    /** Whether a group's custom packet is one of this contract ({@code 02 6A}, {@code 02 6B}, {@code 02 6C}). */
    static boolean isOurs(final byte[] data, final long length)
    {
        return GroupPhotoRules.idOf(data, length) != 0;
    }

    /** A packet of this contract from a peer, by either path (rule 18): its role and key as toxcore gives them now. */
    static void onPacket(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        get().packet(groupNumber, peerId, data, length);
    }

    /** toxcore's peer join (rule 20). */
    static void onPeerJoined(final long groupNumber, final long peerId)
    {
        get().peerJoined(groupNumber, peerId);
    }

    /** A group went from this device, deleted or left with its history deleted (rule 30). */
    static void groupGone(@Nullable final String groupId)
    {
        if (GroupPhotoBook.id(groupId) != null)
        {
            get().gone(groupId);
        }
    }

    /** Every group went: a profile was imported over this one. */
    static void everythingGone()
    {
        get().allGone();
    }

    static void addListener(final Listener listener)
    {
        LISTENERS.addIfAbsent(listener);
    }

    static void removeListener(final Listener listener)
    {
        LISTENERS.remove(listener);
    }

    /** Whether this device may set, change or remove the group's photo now (rules 1 to 3). Fast: toxcore only. */
    static boolean canEdit(@Nullable final String groupId)
    {
        return get().allowed(groupId) == Result.DONE;
    }

    /**
     * The photo to draw on a group's tile, or null for its initials (rules 11 and 34). It reads the database and the
     * encrypted store: call it off the main thread, as ChatBubbleUiHelper.peer_avatar_meta.
     */
    @Nullable
    static ChatBubbleUiHelper.AvatarMeta photo(@Nullable final String groupId)
    {
        return GroupPhotoBook.id(groupId) == null ? null : get().meta(groupId);
    }

    /** A key for a tile's photo that changes with the picture: the group's id and the picture's file. */
    @Nullable
    static String photoKey(@Nullable final String groupId, @Nullable final ChatBubbleUiHelper.AvatarMeta photo)
    {
        final String id = GroupPhotoBook.id(groupId);
        return id == null || photo == null || !photo.loadable ? null : id + "@" + photo.filename;
    }

    /**
     * Sets or changes the group's photo from the square the person chose, upright (rules 6, 7 and 19). Encodes it on
     * the caller's thread: call it off the main thread.
     */
    static Result set(final String groupId, final Bitmap square)
    {
        return get().setPhoto(groupId, square);
    }

    /** Removes the group's photo (rule 19). Call it off the main thread. */
    static Result remove(final String groupId)
    {
        return get().removePhoto(groupId);
    }

    /** The large icon of a group's notification: its photo (rule 36), or null when the key is no group with one. */
    @Nullable
    static Bitmap largeIcon(@Nullable final String key, final int sizePx)
    {
        if (key == null || sizePx <= 0)
        {
            return null;
        }
        try
        {
            final GroupPhotos photos = get();
            final GroupPhotoRules.State state = photos.book.state(key);
            final byte[] jpeg = state == null ? null : photos.book.jpeg(key, state);
            if (jpeg == null)
            {
                return null;
            }
            final Bitmap decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            return decoded == null ? null : square(decoded, sizePx, false);
        }
        catch (Throwable e)
        {
            return null;
        }
    }

    // ---- the packets ----

    void packet(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        final int id = GroupPhotoRules.idOf(data, length);
        final String groupId = platform.groupId(groupNumber);
        if (id == 0 || GroupPhotoBook.id(groupId) == null)
        {
            return;
        }
        final byte[] bytes = java.util.Arrays.copyOf(data, (int) length);
        final String peerKey = GroupPhotoRules.key(platform.peerKey(groupNumber, peerId));
        final int role = platform.peerRole(groupNumber, peerId);
        platform.run(() -> {
            if (id == GroupPhotoRules.PKT_STATE)
            {
                takeState(groupId, groupNumber, peerId, peerKey, role, bytes);
            }
            else if (id == GroupPhotoRules.PKT_ASK)
            {
                answer(groupId, groupNumber, peerKey, bytes);
            }
            else
            {
                takePhoto(groupId, groupNumber, peerKey, bytes);
            }
        });
    }

    private long nowS()
    {
        return platform.nowMs() / 1000L;
    }

    private static boolean community(final String groupId)
    {
        return NewMemberHistory.isCommunity(groupId);
    }

    private void takeState(final String groupId, final long groupNumber, final long peerId, final String peerKey,
                           final int role, final byte[] bytes)
    {
        final GroupPhotoRules.State held = book.state(groupId);
        final GroupPhotoRules.StateOutcome out = GroupPhotoRules.takeState(
                held, book.hasJpeg(groupId, held), bytes, role, community(groupId), nowS());
        if (GroupPhotoRules.NEWER.equals(out.outcome))
        {
            if (!book.put(groupId, out.held))
            {
                Log.i(TAG, "state:gn=" + groupNumber + ":not written");
                return;
            }
            Log.i(TAG, "state:gn=" + groupNumber + ":newer:" + (out.held.hasPhoto() ? "photo" : "removed")
                       + (out.change ? ":change" : ""));
            stopAsks(groupId);
            if (out.wantPhoto && peerKey.length() > 0)
            {
                final Asks a = new Asks(out.held);
                asks.put(GroupPhotoBook.id(groupId), a);
                a.senders.add(peerKey);
                if (out.change)
                {
                    // Rule 19: its JPEG follows it to the group; an ask goes only if it does not come.
                    a.graceCancel = platform.schedule(() -> {
                        a.graceCancel = null;
                        askNext(groupId);
                    }, GroupPhotoRules.ASK_WAIT_SECONDS * 1000L);
                }
                else
                {
                    askNext(groupId);
                }
            }
            if (out.change)
            {
                platform.line(groupId, groupNumber, peerId, !out.held.hasPhoto());
            }
            platform.changed(groupId);
        }
        else if (GroupPhotoRules.SAME.equals(out.outcome))
        {
            if (out.wantPhoto && peerKey.length() > 0)
            {
                Asks a = asks.get(GroupPhotoBook.id(groupId));
                if (a == null || !a.state.equals(out.held))
                {
                    stopAsks(groupId);
                    a = new Asks(out.held);
                    asks.put(GroupPhotoBook.id(groupId), a);
                }
                a.senders.add(peerKey);
                askNext(groupId);
            }
        }
        else if (GroupPhotoRules.DROPPED.equals(out.outcome))
        {
            Log.i(TAG, "state:gn=" + groupNumber + ":dropped:" + out.reason);
        }
    }

    /** The asks of the group's state end: a new state, its JPEG here, a change of ours or the group gone. */
    private void stopAsks(final String groupId)
    {
        final Asks old = asks.remove(GroupPhotoBook.id(groupId));
        if (old != null)
        {
            old.stop();
        }
    }

    /** Asks the next sender of the state held for its JPEG, when one is missing and none is asked now (rule 21). */
    private void askNext(final String groupId)
    {
        final String g = GroupPhotoBook.id(groupId);
        final Asks a = asks.get(g);
        if (a == null)
        {
            return;
        }
        final GroupPhotoRules.State held = book.state(groupId);
        if (held == null || !a.state.equals(held) || book.hasJpeg(groupId, held) || held.equals(undecodable.get(g)))
        {
            stopAsks(groupId);
            return;
        }
        if (a.out != null || a.graceCancel != null)
        {
            return;
        }
        final long groupNumber = platform.groupNumber(groupId);
        if (groupNumber < 0 || platform.selfRole(groupNumber) == GroupPhotoRules.ROLE_OBSERVER)
        {
            return;
        }
        final long now = nowS();
        final List<Long> times = takenTimes(g, now);
        if (times.size() >= GroupPhotoRules.TAKES_PER_DAY)
        {
            waitForBudget(groupId, times, now);
            return;
        }
        final Set<String> online = new HashSet<>();
        for (final String key : a.senders)
        {
            if (platform.peerId(groupId, key) >= 0)
            {
                online.add(key);
            }
        }
        final String next = GroupPhotoRules.nextAsk(new ArrayList<>(a.senders), a.asked, online);
        if (next == null)
        {
            return;
        }
        a.asked.add(next);
        a.out = next;
        final long peerId = platform.peerId(groupId, next);
        final boolean sent = peerId >= 0 && platform.sendPrivate(groupNumber, peerId,
                                                                 GroupPhotoRules.askPacket(held.hash()));
        Log.i(TAG, "ask:gn=" + groupNumber + ":" + a.asked.size() + (sent ? "" : ":not sent"));
        a.waitCancel = platform.schedule(() -> {
            a.waitCancel = null;
            if (next.equals(a.out))
            {
                a.out = null;
                askNext(groupId);
            }
        }, GroupPhotoRules.ASK_WAIT_SECONDS * 1000L);
    }

    /** The times of the group's JPEGs taken in the last 24 hours, the older ones forgotten. */
    private List<Long> takenTimes(final String g, final long now)
    {
        List<Long> times = taken.get(g);
        if (times == null)
        {
            times = new ArrayList<>();
            taken.put(g, times);
        }
        for (final Iterator<Long> it = times.iterator(); it.hasNext(); )
        {
            if (now - it.next() >= GroupPhotoRules.DAY_SECONDS)
            {
                it.remove();
            }
        }
        return times;
    }

    /** Rule 23: once the 24 hours allow, the asks of the state held begin again from none. */
    private void waitForBudget(final String groupId, final List<Long> times, final long now)
    {
        final String g = GroupPhotoBook.id(groupId);
        if (budgetWaits.containsKey(g) || times.isEmpty())
        {
            return;
        }
        long oldest = Long.MAX_VALUE;
        for (final Long t : times)
        {
            oldest = Math.min(oldest, t);
        }
        final long delayS = Math.max(1L, oldest + GroupPhotoRules.DAY_SECONDS - now);
        Log.i(TAG, "budget:gn=" + platform.groupNumber(groupId) + ":wait s=" + delayS);
        budgetWaits.put(g, platform.schedule(() -> {
            budgetWaits.remove(g);
            final Asks a = asks.get(g);
            if (a != null)
            {
                a.stop();
                a.asked.clear();
            }
            askNext(groupId);
        }, delayS * 1000L));
    }

    private void takePhoto(final String groupId, final long groupNumber, final String peerKey, final byte[] bytes)
    {
        final String g = GroupPhotoBook.id(groupId);
        final GroupPhotoRules.State held = book.state(groupId);
        final long now = nowS();
        final GroupPhotoRules.PhotoOutcome out = GroupPhotoRules.takePhoto(
                held, book.hasJpeg(groupId, held), bytes, takenTimes(g, now), now);
        final Asks a = asks.get(g);
        if (GroupPhotoRules.TAKEN.equals(out.outcome))
        {
            takenTimes(g, now).add(now);
            if (!platform.decodes(out.read.jpeg))
            {
                // Rule 24: counted, and the state stays without a picture.
                undecodable.put(g, held);
                Log.i(TAG, "photo:gn=" + groupNumber + ":undecodable");
                stopAsks(groupId);
                return;
            }
            if (!book.putJpeg(groupId, held, out.read.jpeg))
            {
                Log.i(TAG, "photo:gn=" + groupNumber + ":not written");
                return;
            }
            Log.i(TAG, "photo:gn=" + groupNumber + ":taken");
            stopAsks(groupId);
            platform.changed(groupId);
        }
        else if (GroupPhotoRules.ASK_NEXT.equals(out.outcome))
        {
            if (a != null && peerKey.equals(a.out))
            {
                a.stop();
                askNext(groupId);
            }
        }
        else if (GroupPhotoRules.BUDGET.equals(out.reason))
        {
            Log.i(TAG, "photo:gn=" + groupNumber + ":dropped:budget");
            if (a != null)
            {
                a.stop();
            }
            waitForBudget(groupId, takenTimes(g, now), now);
        }
        else if (!GroupPhotoRules.ALREADY_HELD.equals(out.reason))
        {
            Log.i(TAG, "photo:gn=" + groupNumber + ":dropped:" + out.reason);
        }
    }

    private void answer(final String groupId, final long groupNumber, final String peerKey, final byte[] bytes)
    {
        final String g = GroupPhotoBook.id(groupId);
        final GroupPhotoRules.State held = book.state(groupId);
        final long now = nowS();
        for (final Iterator<Long> it = answered.iterator(); it.hasNext(); )
        {
            if (now - it.next() >= GroupPhotoRules.MINUTE_SECONDS)
            {
                it.remove();
            }
        }
        final String peer = g + "|" + peerKey;
        final GroupPhotoRules.Answer out = GroupPhotoRules.answer(
                bytes, held, book.hasJpeg(groupId, held), community(groupId), platform.selfRole(groupNumber),
                lastAnswer.get(peer), answered, now);
        if (GroupPhotoRules.SILENT.equals(out.outcome))
        {
            Log.i(TAG, "answer:gn=" + groupNumber + ":silent:" + out.reason);
            return;
        }
        final byte[] wanted = GroupPhotoRules.readAsk(bytes);
        final byte[] jpeg = GroupPhotoRules.PHOTO.equals(out.outcome) ? book.jpeg(groupId, held) : null;
        final long peerId = platform.peerId(groupId, peerKey);
        if (wanted == null || peerId < 0)
        {
            return;
        }
        lastAnswer.put(peer, now);
        answered.add(now);
        final boolean sent = platform.sendPrivate(groupNumber, peerId, GroupPhotoRules.photoPacket(wanted, jpeg));
        Log.i(TAG, "answer:gn=" + groupNumber + ":" + (jpeg != null ? "photo" : "notHeld") + (sent ? "" : ":not sent"));
    }

    // ---- a peer that joins (rule 20) ----

    void peerJoined(final long groupNumber, final long peerId)
    {
        final String groupId = platform.groupId(groupNumber);
        if (GroupPhotoBook.id(groupId) == null || community(groupId))
        {
            return;
        }
        final String peerKey = GroupPhotoRules.key(platform.peerKey(groupNumber, peerId));
        if (peerKey.isEmpty())
        {
            return;
        }
        final long delayMs = GroupPhotoRules.JOIN_DELAY_SECONDS * 1000L
                             + platform.random((int) (GroupPhotoRules.JOIN_JITTER_SECONDS * 1000L) + 1);
        platform.schedule(() -> serveJoin(groupId, peerKey), delayMs);
    }

    private void serveJoin(final String groupId, final String peerKey)
    {
        final long groupNumber = platform.groupNumber(groupId);
        final long peerId = groupNumber < 0 ? -1L : platform.peerId(groupId, peerKey);
        if (peerId < 0)
        {
            return;
        }
        final int ourRole = platform.selfRole(groupNumber);
        final GroupPhotoRules.State held = book.state(groupId);
        if (!GroupPhotoRules.isManager(ourRole) || held == null)
        {
            return;
        }
        final String ourKey = GroupPhotoRules.key(platform.selfKey(groupNumber));
        final List<String> managers = new ArrayList<>();
        managers.add(ourKey);
        for (final long peer : platform.peers(groupNumber))
        {
            if (GroupPhotoRules.isManager(platform.peerRole(groupNumber, peer)))
            {
                final String key = GroupPhotoRules.key(platform.peerKey(groupNumber, peer));
                if (!key.isEmpty())
                {
                    managers.add(key);
                }
            }
        }
        final boolean[] out = GroupPhotoRules.join(community(groupId), ourRole, platform.peerRole(groupNumber, peerId),
                                                   held, book.hasJpeg(groupId, held), ourKey, managers);
        if (out[0])
        {
            platform.sendPrivate(groupNumber, peerId, GroupPhotoRules.statePacket(false, held));
        }
        if (out[1])
        {
            final byte[] jpeg = book.jpeg(groupId, held);
            if (jpeg != null)
            {
                platform.sendPrivate(groupNumber, peerId, GroupPhotoRules.photoPacket(held.hash(), jpeg));
            }
        }
        Log.i(TAG, "join:gn=" + groupNumber + ":state=" + out[0] + ":photo=" + out[1]);
    }

    // ---- a change made here (rules 13, 19 and 26) ----

    Result allowed(@Nullable final String groupId)
    {
        if (GroupPhotoBook.id(groupId) == null || community(groupId))
        {
            return Result.NOT_ALLOWED;
        }
        final long groupNumber = platform.groupNumber(groupId);
        if (groupNumber < 0 || !platform.connected(groupNumber))
        {
            return Result.NOT_CONNECTED;
        }
        return GroupPhotoRules.isManager(platform.selfRole(groupNumber)) ? Result.DONE : Result.NOT_ALLOWED;
    }

    Result setPhoto(final String groupId, final Bitmap picture)
    {
        final Result allowed = allowed(groupId);
        if (allowed != Result.DONE)
        {
            return allowed;
        }
        if (Math.min(picture.getWidth(), picture.getHeight()) < GroupPhotoRules.SOURCE_SIDE_MIN)
        {
            return Result.TOO_SMALL;
        }
        final byte[] jpeg = encode(picture);
        if (jpeg == null)
        {
            return Result.UNUSABLE;
        }
        return change(groupId, jpeg);
    }

    Result removePhoto(final String groupId)
    {
        final Result allowed = allowed(groupId);
        return allowed != Result.DONE ? allowed : change(groupId, null);
    }

    private Result change(final String groupId, @Nullable final byte[] jpeg)
    {
        try
        {
            return platform.call(() -> {
                final GroupPhotoRules.State held = book.state(groupId);
                final long setAt = GroupPhotoRules.setAtFor(held, nowS());
                final GroupPhotoRules.State state = jpeg == null ? GroupPhotoRules.State.removed(setAt)
                        : new GroupPhotoRules.State(setAt, jpeg.length, GroupPhotoRules.sha256(jpeg));
                if ((jpeg != null && !book.putJpeg(groupId, state, jpeg)) || !book.put(groupId, state))
                {
                    return Result.FAILED;
                }
                stopAsks(groupId);
                undecodable.remove(GroupPhotoBook.id(groupId));
                final long groupNumber = platform.groupNumber(groupId);
                Log.i(TAG, "change:gn=" + groupNumber + ":" + (jpeg != null ? "photo" : "removed"));
                if (groupNumber >= 0)
                {
                    platform.line(groupId, groupNumber, -1L, jpeg == null);
                }
                platform.changed(groupId);
                sendChangeWhenAllowed(groupId);
                return Result.DONE;
            });
        }
        catch (Exception e)
        {
            Log.i(TAG, "change:EE:" + e.getMessage());
            return Result.FAILED;
        }
    }

    /** Rule 26: one change a group in 30 s; a change made sooner goes when they end, the last one alone. */
    private void sendChangeWhenAllowed(final String groupId)
    {
        final String g = GroupPhotoBook.id(groupId);
        if (changeWaits.containsKey(g))
        {
            return;
        }
        final Long last = changeSentMs.get(g);
        final long waitMs = last == null ? 0L : last + GroupPhotoRules.CHANGE_SECONDS * 1000L - platform.nowMs();
        if (waitMs <= 0L)
        {
            sendChange(groupId);
            return;
        }
        changeWaits.put(g, platform.schedule(() -> {
            changeWaits.remove(g);
            sendChange(groupId);
        }, waitMs));
    }

    private void sendChange(final String groupId)
    {
        final String g = GroupPhotoBook.id(groupId);
        final long groupNumber = platform.groupNumber(groupId);
        final GroupPhotoRules.State held = book.state(groupId);
        if (groupNumber < 0 || held == null || !GroupPhotoRules.isManager(platform.selfRole(groupNumber)))
        {
            return;
        }
        changeSentMs.put(g, platform.nowMs());
        boolean sent = platform.sendGroup(groupNumber, GroupPhotoRules.statePacket(true, held));
        if (held.hasPhoto())
        {
            final byte[] jpeg = book.jpeg(groupId, held);
            if (jpeg != null)
            {
                sent &= platform.sendGroup(groupNumber, GroupPhotoRules.photoPacket(held.hash(), jpeg));
            }
        }
        Log.i(TAG, "change:gn=" + groupNumber + ":sent=" + sent);
    }

    // ---- gone ----

    void gone(final String groupId)
    {
        platform.run(() -> {
            final String g = GroupPhotoBook.id(groupId);
            stopAsks(groupId);
            cancel(budgetWaits.remove(g));
            cancel(changeWaits.remove(g));
            taken.remove(g);
            undecodable.remove(g);
            changeSentMs.remove(g);
            book.forget(groupId);
            platform.changed(groupId);
        });
    }

    void allGone()
    {
        platform.run(() -> {
            for (final Asks a : asks.values())
            {
                a.stop();
            }
            asks.clear();
            for (final Runnable r : budgetWaits.values())
            {
                cancel(r);
            }
            budgetWaits.clear();
            for (final Runnable r : changeWaits.values())
            {
                cancel(r);
            }
            changeWaits.clear();
            taken.clear();
            undecodable.clear();
            changeSentMs.clear();
            lastAnswer.clear();
            answered.clear();
            book.forgetAll();
        });
    }

    private static void cancel(@Nullable final Runnable r)
    {
        if (r != null)
        {
            r.run();
        }
    }

    // ---- what the screens draw ----

    @Nullable
    ChatBubbleUiHelper.AvatarMeta meta(final String groupId)
    {
        if (community(groupId))
        {
            return null;
        }
        final GroupPhotoRules.State held = book.state(groupId);
        if (!book.hasJpeg(groupId, held))
        {
            return null;
        }
        final String folder = book.folder(groupId);
        return new ChatBubbleUiHelper.AvatarMeta(true, folder.substring(0, folder.length() - 1),
                                                 GroupPhotoBook.fileName(held), held.setAt);
    }

    // ---- the picture (rule 7) ----

    /** The JPEG of the first step of the ladder that fits, or null when none does. */
    @Nullable
    static byte[] encode(final Bitmap picture)
    {
        final int side = Math.min(picture.getWidth(), picture.getHeight());
        for (final int[] step : GroupPhotoRules.LADDER)
        {
            final Bitmap scaled = square(picture, Math.min(step[0], side), true);
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final boolean written = scaled.compress(Bitmap.CompressFormat.JPEG, step[1], out);
            scaled.recycle();
            if (written && out.size() <= GroupPhotoRules.PHOTO_MAX)
            {
                return out.toByteArray();
            }
        }
        return null;
    }

    /**
     * The middle square of a picture at a side, drawn on sRGB pixels; over white when {@code opaque} (rule 7: no
     * alpha).
     */
    static Bitmap square(final Bitmap picture, final int sidePx, final boolean opaque)
    {
        final int w = picture.getWidth();
        final int h = picture.getHeight();
        final int s = Math.min(w, h);
        final Rect from = new Rect((w - s) / 2, (h - s) / 2, (w - s) / 2 + s, (h - s) / 2 + s);
        final Bitmap out = Bitmap.createBitmap(sidePx, sidePx, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(out);
        if (opaque)
        {
            canvas.drawColor(Color.WHITE);
        }
        canvas.drawBitmap(picture, from, new Rect(0, 0, sidePx, sidePx),
                          new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
        return out;
    }

    // ---- the app ----

    /** The app's thread for photos, toxcore and the group's log. */
    static final class AppPlatform implements Platform
    {
        private static final ScheduledExecutorService LATER = Executors.newSingleThreadScheduledExecutor(r -> {
            final Thread t = new Thread(r, "GroupPhoto");
            t.setDaemon(true);
            return t;
        });
        private static final Random RANDOM = new Random();
        private static final Handler MAIN = new Handler(Looper.getMainLooper());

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
        public long nowMs()
        {
            return System.currentTimeMillis();
        }

        @Override
        public int random(final int bound)
        {
            return RANDOM.nextInt(bound);
        }

        @Override
        public void run(final Runnable task)
        {
            LATER.execute(guarded(task));
        }

        @Override
        public Runnable schedule(final Runnable task, final long delayMs)
        {
            final java.util.concurrent.ScheduledFuture<?> f = LATER.schedule(guarded(task), delayMs,
                                                                               TimeUnit.MILLISECONDS);
            return () -> f.cancel(false);
        }

        @Override
        public <T> T call(final Callable<T> task) throws Exception
        {
            return LATER.submit(task).get(30, TimeUnit.SECONDS);
        }

        @Override
        public long groupNumber(final String groupId)
        {
            return HelperGroup.tox_group_by_groupid__wrapper(groupId);
        }

        @Override
        public String groupId(final long groupNumber)
        {
            return HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
        }

        @Override
        public boolean connected(final long groupNumber)
        {
            try
            {
                return MainActivity.tox_group_is_connected(groupNumber)
                       == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
            }
            catch (Throwable e)
            {
                return false;
            }
        }

        @Override
        public int selfRole(final long groupNumber)
        {
            try
            {
                return MainActivity.tox_group_self_get_role(groupNumber);
            }
            catch (Throwable e)
            {
                return -1;
            }
        }

        @Override
        public String selfKey(final long groupNumber)
        {
            try
            {
                return MainActivity.tox_group_self_get_public_key(groupNumber);
            }
            catch (Throwable e)
            {
                return null;
            }
        }

        @Override
        public int peerRole(final long groupNumber, final long peerId)
        {
            try
            {
                return MainActivity.tox_group_peer_get_role(groupNumber, peerId);
            }
            catch (Throwable e)
            {
                return -1;
            }
        }

        @Override
        public String peerKey(final long groupNumber, final long peerId)
        {
            return HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId);
        }

        @Override
        public long peerId(final String groupId, final String peerKey)
        {
            return HelperGroup.get_group_peernum_from_peer_pubkey(groupId, peerKey);
        }

        @Override
        public long[] peers(final long groupNumber)
        {
            try
            {
                final long[] peers = MainActivity.tox_group_get_peerlist(groupNumber);
                return peers == null ? new long[0] : peers;
            }
            catch (Throwable e)
            {
                return new long[0];
            }
        }

        @Override
        public boolean sendGroup(final long groupNumber, final byte[] packet)
        {
            try
            {
                return HelperGroup.is_ngc_custom_packet_send_ok(
                        MainActivity.tox_group_send_custom_packet(groupNumber, 1, packet, packet.length));
            }
            catch (Throwable e)
            {
                return false;
            }
        }

        @Override
        public boolean sendPrivate(final long groupNumber, final long peerId, final byte[] packet)
        {
            try
            {
                return HelperGroup.is_ngc_custom_packet_send_ok(
                        MainActivity.tox_group_send_custom_private_packet(groupNumber, peerId, 1, packet,
                                                                          packet.length));
            }
            catch (Throwable e)
            {
                return false;
            }
        }

        @Override
        public boolean decodes(final byte[] jpeg)
        {
            try
            {
                final BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
                if (bounds.outWidth < 1 || bounds.outHeight < 1 || bounds.outWidth > GroupPhotoRules.SIDE_MAX
                    || bounds.outHeight > GroupPhotoRules.SIDE_MAX)
                {
                    return false;
                }
                final Bitmap b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
                if (b == null)
                {
                    return false;
                }
                b.recycle();
                return true;
            }
            catch (Throwable e)
            {
                return false;
            }
        }

        @Override
        public void line(final String groupId, final long groupNumber, final long peerId, final boolean removed)
        {
            HelperGroup.add_group_photo_line(groupId, groupNumber, peerId, removed);
        }

        @Override
        public void changed(final String groupId)
        {
            MAIN.post(() -> {
                for (final Listener l : LISTENERS)
                {
                    try
                    {
                        l.onGroupPhotoChanged(groupId);
                    }
                    catch (Throwable e)
                    {
                        Log.i(TAG, "listener:EE:" + e.getMessage());
                    }
                }
            });
        }
    }
}
