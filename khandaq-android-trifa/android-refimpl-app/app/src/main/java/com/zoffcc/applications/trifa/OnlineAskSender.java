package com.zoffcc.applications.trifa;

import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md sections 12.1 and 12.2): when the packets of {@link OnlineSeenBy} go.
 * To a contact once per connection, as their link comes up, and to every contact online when a change of the setting
 * changes what contacts are asked; to a member of a group as toxcore says they joined, and to every group connected
 * when a change changes what members are asked. Nothing goes while the setting of the profile was never changed.
 *
 * <p>toxcore refuses a packet to a contact while its queue for them is full: it is tried again about once a second,
 * with the setting of that moment, until it is taken or the contact goes. One refused to a member goes at the next
 * join.
 *
 * <p>No lock is held while toxcore is asked: a callback of toxcore and a choice of the person can send at the same
 * time. Whoever sent looks at the setting once more and sends again if it has changed since, so the last packet to go
 * says what the setting says.
 */
final class OnlineAskSender
{
    private static final String TAG = "trifa.OnlineAskSender";
    private static final long AGAIN_MS = 1000L;

    /** What this asks of toxcore about our groups. A unit test, which has no toxcore, answers instead. */
    interface Groups
    {
        /** The numbers of the groups we are connected to now. */
        List<Long> connected();

        /** Whether we may only read there: toxcore takes no custom packet from an observer. */
        boolean observer(long groupNumber);

        /** A lossless private packet to a member: true when toxcore took it. */
        boolean toMember(long groupNumber, long peerId, byte[] packet);

        /** A lossless packet to the whole group. */
        boolean toAll(long groupNumber, byte[] packet);
    }

    /** Runs the next try a while later. A unit test runs it when it wants. */
    interface Later
    {
        void run(Runnable next);
    }

    static volatile ContactIds.Friends FRIENDS = new ContactIds.NativeFriends();
    static volatile Groups GROUPS = new NativeGroups();
    static volatile Later LATER = new Clock();

    /** The contacts online whose packet toxcore has not taken yet, by friend number, each with the mark of its debt. */
    private static final Map<Long, Object> OWED = new ConcurrentHashMap<>();
    private static final AtomicBoolean TRY_WAITS = new AtomicBoolean(false);

    private OnlineAskSender()
    {
    }

    // ---- contacts ----

    /**
     * The friend connection callback, with the friend's connection before the change and now: one that comes up is told
     * what our setting asks, once; a change between TCP and UDP is the same connection. Never a push relay, which is a
     * friend for toxcore and no contact.
     */
    static void onConnectionChanged(final long friendNumber, @Nullable final String friendKey,
                                    final int connectionBefore, final int connectionNow)
    {
        try
        {
            if (connectionNow == ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value)
            {
                OWED.remove(friendNumber);
            }
            else if (FileResume.friendCameBack(connectionBefore, connectionNow) && OnlineAsks.told() != null
                     && isContact(friendKey))
            {
                owe(friendNumber);
                tryLater();
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "onConnectionChanged:EE:" + e.getClass().getSimpleName());
        }
    }

    private static boolean isContact(@Nullable final String friendKey)
    {
        final String key = ContactIds.cleanKey(friendKey);
        return key != null && !FRIENDS.isRelay(key);
    }

    /** What our setting asks now is to reach this contact, whatever they were told before. */
    private static void owe(final long friendNumber)
    {
        final Object debt = new Object();
        OWED.put(friendNumber, debt);
        settle(friendNumber, debt);
    }

    private static void settle(final long friendNumber, final Object debt)
    {
        if (said(setting -> FRIENDS.send(friendNumber, setting.contactPacket()), OnlineSeenBy::asksContacts))
        {
            // This debt alone: the contact may have come back meanwhile, or been owed another choice.
            OWED.remove(friendNumber, debt);
        }
    }

    /** Every contact toxcore refused, once more; one whose link is gone is told at their next connection. */
    static void again()
    {
        for (final Map.Entry<Long, Object> owed : OWED.entrySet())
        {
            if (OnlineAsks.told() == null
                || FRIENDS.connection(owed.getKey()) == ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value)
            {
                OWED.remove(owed.getKey(), owed.getValue());
            }
            else
            {
                settle(owed.getKey(), owed.getValue());
            }
        }
    }

    private static void tryLater()
    {
        if (OWED.isEmpty() || !TRY_WAITS.compareAndSet(false, true))
        {
            return;
        }
        LATER.run(() -> {
            TRY_WAITS.set(false);
            try
            {
                again();
            }
            catch (Throwable e)
            {
                Log.i(TAG, "again:EE:" + e.getClass().getSimpleName());
            }
            tryLater();
        });
    }

    // ---- members ----

    /** toxcore says that a member joined; at our own join it says so of every member there. */
    static void memberJoined(final long groupNumber, final long peerId)
    {
        try
        {
            if (OnlineAsks.told() != null && !GROUPS.observer(groupNumber))
            {
                said(setting -> GROUPS.toMember(groupNumber, peerId, setting.memberPacket()),
                     OnlineSeenBy::asksMembers);
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "memberJoined:EE:" + e.getClass().getSimpleName());
        }
    }

    // ---- our own setting ----

    /** The setting changed and is kept: whom the change asks something else is told at once. */
    static void settingChosen(final OnlineSeenBy before, final OnlineSeenBy now)
    {
        try
        {
            if (before.asksContacts() != now.asksContacts())
            {
                final long[] friends = FRIENDS.friends();
                for (final long friendNumber : friends == null ? new long[0] : friends)
                {
                    if (FRIENDS.connection(friendNumber) != ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value
                        && isContact(FRIENDS.keyOf(friendNumber)))
                    {
                        owe(friendNumber);
                    }
                }
                tryLater();
            }
            if (before.asksMembers() != now.asksMembers())
            {
                for (final long groupNumber : GROUPS.connected())
                {
                    if (!GROUPS.observer(groupNumber))
                    {
                        said(setting -> GROUPS.toAll(groupNumber, setting.memberPacket()), OnlineSeenBy::asksMembers);
                    }
                }
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "settingChosen:EE:" + e.getClass().getSimpleName());
        }
    }

    /** Hands over the packet of the setting, and again if the setting asks something else by then: whether it went. */
    private static boolean said(final Predicate<OnlineSeenBy> send, final Predicate<OnlineSeenBy> asks)
    {
        OnlineSeenBy setting = OnlineAsks.told();
        while (setting != null && send.test(setting))
        {
            final OnlineSeenBy now = OnlineAsks.told();
            if (now == null || asks.test(now) == asks.test(setting))
            {
                return true;
            }
            setting = now;
        }
        return false;
    }

    // ---- toxcore ----

    private static final class Clock implements Later
    {
        private final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor(runnable -> {
            final Thread thread = new Thread(runnable, "kq-online-again");
            thread.setDaemon(true);
            return thread;
        });

        @Override
        public void run(final Runnable next)
        {
            clock.schedule(next, AGAIN_MS, TimeUnit.MILLISECONDS);
        }
    }

    private static final class NativeGroups implements Groups
    {
        @Override
        public List<Long> connected()
        {
            final List<Long> connected = new ArrayList<>();
            for (final long groupNumber : GroupContactExchange.heldGroupNumbers().values())
            {
                if (MainActivity.tox_group_is_connected(groupNumber)
                    == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
                {
                    connected.add(groupNumber);
                }
            }
            return connected;
        }

        @Override
        public boolean observer(final long groupNumber)
        {
            return MainActivity.tox_group_self_get_role(groupNumber) == AirGroupModel.ROLE_OBSERVER;
        }

        @Override
        public boolean toMember(final long groupNumber, final long peerId, final byte[] packet)
        {
            return HelperGroup.is_ngc_custom_packet_send_ok(
                    MainActivity.tox_group_send_custom_private_packet(groupNumber, peerId, 1, packet, packet.length));
        }

        @Override
        public boolean toAll(final long groupNumber, final byte[] packet)
        {
            return HelperGroup.is_ngc_custom_packet_send_ok(
                    MainActivity.tox_group_send_custom_packet(groupNumber, 1, packet, packet.length));
        }
    }
}
