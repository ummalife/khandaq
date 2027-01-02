package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.khandaq.messenger.KhandaqPush;
import org.khandaq.messenger.WakeAddress;

import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1, docs/PUSH_RELAY.md "Route ids"): which address this phone gives each friend.
 *
 * <p>Every friend that comes online is sent packet 190/04 first (P1, P2): this phone wakes a route address. A friend
 * that says the same ({@code wakesRoute}, P3) is given the space's route address, https://push.khandaq.org/wake?r=, in
 * place of the token address, so no contact on such a build holds the device token; the others keep the token address
 * of the main space (P4), and a friend gets its address only once its 10 s to say so passed (P5). The space's route id
 * is asked for, refreshed and revoked by P6.
 *
 * <p>The rules are the reference's (tools/wake/build_wake_vectors.py), ported as {@link #readAbility},
 * {@link #addressChoice}, {@link Giving} and {@link Keeper}, and held to its vectors (PushRoutesVectorsTest). The rest
 * runs them for the profile open now: what it keeps is in its database ({@code wakesRoute} of each friend, the route
 * capability, the route id and when it was made, the token it was made for as a hash), which no backup carries, and
 * neither the route capability nor the route id is ever logged. The second space keeps its own (A6): while neither
 * its level nor the main space's is Off it registers push with the device's token, asks for a route id of its own and
 * gives a route address only, to a friend that wakes one.
 */
final class PushRoutes
{
    private static final String TAG = "trifa.PushRoutes";

    // ---------------------------------------------------------------------------------- the contract (WAKE.md 2.1)

    static final byte SUBTYPE_ROUTE_ABILITY = 0x04;
    private static final byte VERSION = 0x01;
    static final int WAKES_ROUTE = 0x01;
    static final long ABILITY_WAIT_MS = 10_000L;
    static final long ROUTE_REFRESH_MS = 30L * 24 * 60 * 60 * 1000;
    private static final long RETRY_MS = 60_000L;
    private static final long RETRY_MAX_MS = 2L * 60 * 60 * 1000;
    private static final Pattern ROUTE_ID = Pattern.compile("[0-9a-f]{32}");

    /** P4: what packet 181 carries to a friend. Only ROUTE and TOKEN send one. */
    enum Give
    {
        ROUTE, TOKEN, NONE, KEEP
    }

    private PushRoutes()
    {
    }

    /** P1: BE 04 01, then bit 0 set: this phone wakes a route address of our relay. */
    static byte[] abilityPacket()
    {
        return new byte[]{(byte) PushPreviewCrypto.PKT_PUSH_PREVIEW, SUBTYPE_ROUTE_ABILITY, VERSION,
                          (byte) WAKES_ROUTE};
    }

    /** P1: what a packet 190/04 says, its id first: TRUE, FALSE, or null for any other length or version. */
    static Boolean readAbility(final byte[] data, final int length)
    {
        if ((data == null) || (length != 4) || (data.length < 4)
            || (data[0] != (byte) PushPreviewCrypto.PKT_PUSH_PREVIEW) || (data[1] != SUBTYPE_ROUTE_ABILITY)
            || (data[2] != VERSION))
        {
            return null;
        }
        return (data[3] & WAKES_ROUTE) != 0;
    }

    /**
     * P4: what packet 181 carries to a friend of this space. routeFailed: the last request for a route id failed, in
     * any way, and none is held since; while one is under way a friend that wakes routes gets nothing new.
     */
    static Give addressChoice(final boolean second, final boolean off, final boolean wakesRoute,
                              final boolean routeHeld, final boolean routeFailed)
    {
        if (off)
        {
            return Give.NONE;
        }
        if (wakesRoute && routeHeld)
        {
            return Give.ROUTE;
        }
        if (second)
        {
            return Give.NONE;
        }
        if (!wakesRoute)
        {
            return Give.TOKEN;
        }
        return routeFailed ? Give.TOKEN : Give.KEEP;
    }

    /** P6 (as W7 holds an address): 1 min after a call without an answer, doubling, at most 2 h. */
    static long missMs(final int misses)
    {
        return Math.min(RETRY_MS << Math.min(Math.max(misses, 1) - 1, 20), RETRY_MAX_MS);
    }

    /**
     * P3 and P5 for one space: when packet 181 goes to each friend. The sink is told who gets it and what P4 gives
     * them; the 10 s of a friend that came online end before anything else that happens at that moment
     * ({@link #endWaits} first).
     */
    static final class Giving
    {
        interface Sink
        {
            void give(String friend, Give what);
        }

        private static final class Friend
        {
            boolean wakesRoute;
            boolean online;
            boolean confirmed;
            boolean deferred;
            long ends = -1;
        }

        private final boolean second;
        private final Sink sink;
        private final Map<String, Friend> friends = new TreeMap<>();
        private boolean off;
        private boolean routeHeld;
        private boolean routeFailed;

        Giving(final boolean second, final boolean off, final boolean routeHeld, final boolean routeFailed,
               final Set<String> wakesRoute, final Sink sink)
        {
            this.second = second;
            this.off = off;
            this.routeHeld = routeHeld;
            this.routeFailed = routeFailed;
            this.sink = sink;
            for (final String key : wakesRoute)
            {
                friend(key).wakesRoute = true;
            }
        }

        private Friend friend(final String key)
        {
            Friend friend = friends.get(key);
            if (friend == null)
            {
                friend = new Friend();
                friends.put(key, friend);
            }
            return friend;
        }

        synchronized Give choiceFor(final String key)
        {
            final Friend friend = friends.get(key);
            return addressChoice(second, off, (friend != null) && friend.wakesRoute, routeHeld, routeFailed);
        }

        synchronized boolean deferred(final String key)
        {
            final Friend friend = friends.get(key);
            return (friend != null) && friend.deferred;
        }

        synchronized Set<String> wakesRoute()
        {
            final Set<String> out = new TreeSet<>();
            for (final Map.Entry<String, Friend> entry : friends.entrySet())
            {
                if (entry.getValue().wakesRoute)
                {
                    out.add(entry.getKey());
                }
            }
            return out;
        }

        private void give(final String key)
        {
            final Friend friend = friend(key);
            friend.deferred = false;
            final Give what = addressChoice(second, off, friend.wakesRoute, routeHeld, routeFailed);
            if ((what == Give.ROUTE) || (what == Give.TOKEN))
            {
                sink.give(key, what);
            }
        }

        private void toEveryone(final boolean onlyWakesRoute)
        {
            for (final Map.Entry<String, Friend> entry : friends.entrySet())
            {
                final Friend friend = entry.getValue();
                if (friend.online && !friend.deferred && (friend.wakesRoute || !onlyWakesRoute))
                {
                    give(entry.getKey());
                }
            }
        }

        private void wakesRouteNow(final String key, final boolean wakes)
        {
            final Friend friend = friend(key);
            final boolean was = friend.wakesRoute;
            friend.wakesRoute = wakes;
            if ((was != wakes) || friend.deferred)
            {
                give(key);
            }
        }

        /** The friend's link came up: the route address at once when it wakes routes, else its 10 s begin. */
        synchronized void online(final String key, final long now)
        {
            final Friend friend = friend(key);
            friend.online = true;
            friend.confirmed = false;
            friend.ends = now + ABILITY_WAIT_MS;
            friend.deferred = !friend.wakesRoute;
            if (friend.wakesRoute)
            {
                give(key);
            }
        }

        synchronized void offline(final String key)
        {
            final Friend friend = friend(key);
            friend.online = false;
            friend.confirmed = false;
            friend.deferred = false;
            friend.ends = -1;
        }

        /** A packet 190/04 that said something (P1), from a friend online. */
        synchronized void ability(final String key, final boolean says)
        {
            final Friend friend = friend(key);
            if (!friend.online)
            {
                return;
            }
            friend.confirmed = friend.confirmed || says;
            if (!says)
            {
                friend.ends = -1;
            }
            wakesRouteNow(key, says);
        }

        /** The 10 s of each friend that ends now: without a 190/04 with bit 0, wakesRoute is cleared (P3). */
        synchronized void endWaits(final long now)
        {
            for (final Map.Entry<String, Friend> entry : friends.entrySet())
            {
                final Friend friend = entry.getValue();
                if (friend.online && (friend.ends >= 0) && (friend.ends <= now))
                {
                    friend.ends = -1;
                    if (!friend.confirmed)
                    {
                        wakesRouteNow(entry.getKey(), false);
                    }
                }
            }
        }

        /** When the next 10 s end, or -1. */
        synchronized long nextEnd()
        {
            long next = -1;
            for (final Friend friend : friends.values())
            {
                if (friend.online && (friend.ends >= 0) && ((next < 0) || (friend.ends < next)))
                {
                    next = friend.ends;
                }
            }
            return next;
        }

        /** The space got a route id, or a new one: to every online friend that wakes routes. */
        synchronized void route()
        {
            routeHeld = true;
            routeFailed = false;
            toEveryone(true);
        }

        /**
         * A new token: the route id held is gone with the old one and a new one is under way; every online friend gets
         * what P4 gives now.
         */
        synchronized void token()
        {
            routeHeld = false;
            routeFailed = false;
            toEveryone(false);
        }

        /**
         * A request for a route id failed, in any way (P4): the friends that wake routes get the token address, the
         * first time since a route id was held or asked for; a failure after it changes nothing they hold.
         */
        synchronized void routeFailed()
        {
            if (routeHeld || !routeFailed)
            {
                routeHeld = false;
                routeFailed = true;
                toEveryone(true);
            }
        }

        synchronized void off(final boolean isOff)
        {
            off = isOff;
            if (isOff)
            {
                routeHeld = false;
            }
        }

        synchronized void forget(final String key)
        {
            friends.remove(key);
        }
    }

    /** One call P6 made, with the answer it took (for the vectors). */
    static final class Call
    {
        final long at;
        final String kind;
        final int status;

        Call(final long at, final String kind, final int status)
        {
            this.at = at;
            this.kind = kind;
            this.status = status;
        }
    }

    /**
     * P5: what a call of P6 tells Giving: "route" for a new route id, "routeFailed" for a request for one that failed
     * in any way, null for a refresh or a revoke (a refresh answered 404 is followed at once by a request whose answer
     * tells).
     */
    static String told(final Call call)
    {
        if (!"new".equals(call.kind))
        {
            return null;
        }
        return ((call.status >= 200) && (call.status <= 299)) ? "route" : "routeFailed";
    }

    /** P6 for one space: when it asks the relay for its route id, refreshes it and revokes it. */
    static final class Keeper
    {
        /** The relay's three calls; each gives the HTTP status, -1 for no answer. */
        interface Relay
        {
            /** A challenge for the token, then POST /route; on 200 {@code route[0]} is the new route id. */
            int newRoute(String[] route);

            int refresh(String route);

            int revoke();
        }

        final boolean second;
        boolean token;
        boolean off;
        boolean mainOff;
        String route;          // the route id held, or null
        long routeAt = -1;     // when it was made or refreshed
        boolean capability;    // the space ever asked for a route id
        boolean routesUnknown;
        boolean refreshDue;
        boolean revokeDue;
        int misses;
        long retryAt;

        Keeper(final boolean second)
        {
            this.second = second;
        }

        boolean closed()
        {
            return off || (second && mainOff);
        }

        boolean held()
        {
            return (route != null) && !closed();
        }

        private void waitAfter(final long now)
        {
            misses++;
            retryAt = now + missMs(misses);
        }

        private void answered()
        {
            misses = 0;
            retryAt = 0;
        }

        private Call step(final long now, final Relay relay)
        {
            if (now < retryAt)
            {
                return null;
            }
            if (closed())
            {
                if (!revokeDue)
                {
                    return null;
                }
                final int status = relay.revoke();
                if ((status >= 200) && (status <= 299))
                {
                    revokeDue = false;
                    answered();
                }
                else
                {
                    waitAfter(now);
                }
                return new Call(now, "revoke", status);
            }
            if (!token || routesUnknown)
            {
                return null;
            }
            if (route == null)
            {
                final String[] made = new String[1];
                final int status = relay.newRoute(made);
                capability = true;
                if ((status >= 200) && (status <= 299) && (made[0] != null) && ROUTE_ID.matcher(made[0]).matches())
                {
                    route = made[0];
                    routeAt = now;
                    answered();
                }
                else if ((status == 404) || (status == 501))
                {
                    routesUnknown = true;
                    answered();
                }
                else
                {
                    waitAfter(now);
                }
                return new Call(now, "new", status);
            }
            if (refreshDue)
            {
                final int status = relay.refresh(route);
                if ((status >= 200) && (status <= 299))
                {
                    routeAt = now;
                    refreshDue = false;
                    answered();
                }
                else if (status == 404)
                {
                    route = null;
                    routeAt = -1;
                    refreshDue = false;
                    answered();
                }
                else
                {
                    waitAfter(now);
                }
                return new Call(now, "refresh", status);
            }
            return null;
        }

        /** Every call due now, one after another. */
        List<Call> check(final long now, final Relay relay)
        {
            final List<Call> out = new ArrayList<>();
            for (int guard = 0; guard < 8; guard++)
            {
                final Call call = step(now, relay);
                if (call == null)
                {
                    break;
                }
                out.add(call);
            }
            return out;
        }

        private void close()
        {
            revokeDue = capability;
            route = null;
            routeAt = -1;
            refreshDue = false;
            answered();
        }

        private void change(final boolean wasClosed)
        {
            if (closed() && !wasClosed)
            {
                close();
            }
            else if (wasClosed && !closed())
            {
                revokeDue = false;
                answered();
            }
        }

        /** A start: the waits begin anew, a relay without routes is asked again, an old route id is refreshed. */
        void start(final long now)
        {
            routesUnknown = false;
            answered();
            if ((route != null) && (now - routeAt > ROUTE_REFRESH_MS))
            {
                refreshDue = true;
            }
        }

        /** The token changed, came or went: the route id held named the old one. */
        void token(final boolean has)
        {
            token = has;
            route = null;
            routeAt = -1;
            refreshDue = false;
            answered();
        }

        void off(final boolean isOff)
        {
            final boolean was = closed();
            off = isOff;
            change(was);
        }

        void mainOff(final boolean isOff)
        {
            final boolean was = closed();
            mainOff = isOff;
            change(was);
        }
    }

    // ---------------------------------------------------------------------------------- the profile open now

    static final String KEY_FRIENDS = "push_route_friends";
    static final String KEY_CAPABILITY = "push_route_cap";
    static final String KEY_ROUTE = "push_route_id";
    static final String KEY_ROUTE_AT = "push_route_at";
    static final String KEY_TOKEN = "push_route_token";
    static final String KEY_REVOKE = "push_route_revoke";

    private static final String ROUTE_URL = KhandaqPush.RELAY_BASE + "/route";
    private static final String REVOKE_URL = KhandaqPush.RELAY_BASE + "/route/revoke";

    /** Giving, its 10 s and the packets 181 it sends. */
    private static final ScheduledExecutorService STATE = Executors.newSingleThreadScheduledExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "kq-push-route");
        thread.setDaemon(true);
        return thread;
    });
    /** The keeper: only this thread touches it, and its calls may wait 30 s for a challenge. */
    private static final ScheduledExecutorService RELAY = Executors.newSingleThreadScheduledExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "kq-push-route-relay");
        thread.setDaemon(true);
        return thread;
    });

    private static final Object LOCK = new Object();
    private static Giving giving;
    /** The keeper's thread only. */
    private static Keeper keeper;
    /** The keeper's thread only: the route id Giving was last told of. */
    private static String givenRoute;
    /** The keeper's thread only: the hash of the token the keeper holds (tokenHash). */
    private static String keeperTokenHash;
    /** The route id held, for the address packet 181 carries; null when none. */
    private static volatile String heldRoute;
    /** A task queued for a profile the tests have since dropped does nothing. */
    private static volatile int generation;

    /** Packet 190/04 to a friend; a test's own in its place. */
    interface Packets
    {
        void send(long friendNumber, byte[] packet);
    }

    static Packets packets = (friendNumber, packet) -> MainActivity.tox_friend_send_lossless_packet(friendNumber,
                                                                                                    packet,
                                                                                                    packet.length);

    /** Who gets packet 181 when Giving says so: the friend, if push is on and it is no relay, as before R2. */
    static Giving.Sink sink = (friend, what) -> {
        if (MainActivity.PREF__use_push_service && !HelperRelay.is_any_relay(friend))
        {
            HelperFriend.send_pushurl_to_friend(friend);
        }
    };

    /** The relay's calls through the profile's proxy (KhandaqPushCapability.postToRelay); a test's own in its place. */
    static Keeper.Relay relay = new Keeper.Relay()
    {
        @Override
        public int newRoute(final String[] route)
        {
            final String token = currentToken();
            if (token == null)
            {
                return -1;
            }
            final String capability = capability();
            final String[] proof = new String[2];
            final int challenge = KhandaqPushCapability.challengeFor(token, proof);
            if (challenge != 200)
            {
                return challenge;
            }
            final String[] answer = new String[1];
            final int status = KhandaqPushCapability.postToRelay(
                    ROUTE_URL, "{\"token\":" + KhandaqPush.jsonString(token) + ",\"cap\":"
                               + KhandaqPush.jsonString(capability) + ",\"cid\":" + KhandaqPush.jsonString(proof[0])
                               + ",\"nonce\":" + KhandaqPush.jsonString(proof[1]) + "}", answer);
            if ((status == 200) && (answer[0] != null))
            {
                route[0] = KhandaqPushCapability.jsonValue(answer[0], "r");
            }
            return status;
        }

        @Override
        public int refresh(final String route)
        {
            final String token = currentToken();
            if (token == null)
            {
                return -1;
            }
            return KhandaqPushCapability.postToRelay(
                    ROUTE_URL, "{\"token\":" + KhandaqPush.jsonString(token) + ",\"cap\":"
                               + KhandaqPush.jsonString(capability()) + ",\"r\":" + KhandaqPush.jsonString(route) + "}",
                    null);
        }

        @Override
        public int revoke()
        {
            final String capability = HelperGeneric.get_g_opts(KEY_CAPABILITY);
            if ((capability == null) || capability.isEmpty())
            {
                return 200;
            }
            return KhandaqPushCapability.postToRelay(REVOKE_URL,
                                                     "{\"cap\":" + KhandaqPush.jsonString(capability) + "}", null);
        }
    };

    /** The clock of the waits and of a route id's age. */
    static java.util.function.LongSupplier clock = System::currentTimeMillis;

    /** The token the open space registers push with (HelperRelay.route_space_token). */
    private static String currentToken()
    {
        final String token = HelperRelay.route_space_token();
        return ((token == null) || token.isEmpty()) ? null : token;
    }

    /** KHANDAQ (SEC-05, R2 A6): the second space runs, and neither its level nor the main space's is Off. */
    static boolean secondRegisters()
    {
        return Spaces.secondLive() && !PushOff.off && (MainActivity.PREF__notification_level != NotifyLevel.OFF);
    }

    /**
     * The second space's own level was set (PushOff.settingsChanged in its process): at Off no address goes and its
     * route id is revoked; out of Off it gives its route address again, with a new route id. Says whether a token is
     * wanted.
     */
    static boolean secondLevelChanged()
    {
        if (!secondRegisters())
        {
            levelOff();
            return false;
        }
        levelOn();
        tokenChanged();
        return currentToken() == null;
    }

    /** The space's route capability, made once (32 random bytes, base64url), given to nobody. */
    private static String capability()
    {
        String capability = HelperGeneric.get_g_opts(KEY_CAPABILITY);
        if ((capability == null) || capability.isEmpty())
        {
            capability = KhandaqPushCapability.mint();
            HelperGeneric.set_g_opts(KEY_CAPABILITY, capability);
        }
        return capability;
    }

    static String tokenHash(final String token)
    {
        if (token == null)
        {
            return "";
        }
        try
        {
            final byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            final StringBuilder out = new StringBuilder();
            for (final byte b : digest)
            {
                out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            return out.toString();
        }
        catch (Exception e)
        {
            return "";
        }
    }

    private static Set<String> loadFriends()
    {
        final Set<String> out = new TreeSet<>();
        try
        {
            final String text = HelperGeneric.get_g_opts(KEY_FRIENDS);
            if ((text != null) && !text.isEmpty())
            {
                final JSONArray array = new JSONArray(text);
                for (int i = 0; i < array.length(); i++)
                {
                    out.add(array.getString(i).toUpperCase(Locale.ROOT));
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "friends:EE:" + e.getClass().getSimpleName());
        }
        return out;
    }

    private static void saveFriends()
    {
        HelperGeneric.set_g_opts(KEY_FRIENDS, new JSONArray(giving().wakesRoute()).toString());
    }

    /**
     * Giving of the profile open now, its friends' wakesRoute read from its database at the first use in this process
     * (a process runs one space, Spaces). It learns of a route id from the keeper (route), which a start reads.
     */
    private static Giving giving()
    {
        synchronized (LOCK)
        {
            if (giving == null)
            {
                final boolean second = Spaces.secondLive();
                giving = new Giving(second, second ? !secondRegisters() : PushOff.off, false, false, loadFriends(),
                                    (friend, what) -> run(STATE, () -> sink.give(friend, what)));
            }
            return giving;
        }
    }

    /** The keeper of the profile open now, read from its database on the keeper's thread at its first use. */
    private static Keeper keeper()
    {
        if (keeper == null)
        {
            final Keeper kept = new Keeper(Spaces.secondLive());
            // KHANDAQ (R2 A6): the second space's own level, and the main space's, which closes it too (P6).
            kept.off = kept.second ? (MainActivity.PREF__notification_level == NotifyLevel.OFF) : PushOff.off;
            kept.mainOff = kept.second && PushOff.off;
            final String token = currentToken();
            kept.token = token != null;
            final String route = HelperGeneric.get_g_opts(KEY_ROUTE);
            if ((token != null) && (route != null) && ROUTE_ID.matcher(route).matches()
                && tokenHash(token).equals(HelperGeneric.get_g_opts(KEY_TOKEN)))
            {
                kept.route = route;
                kept.routeAt = parseLong(HelperGeneric.get_g_opts(KEY_ROUTE_AT));
            }
            final String capability = HelperGeneric.get_g_opts(KEY_CAPABILITY);
            kept.capability = (capability != null) && !capability.isEmpty();
            kept.revokeDue = kept.capability && "1".equals(HelperGeneric.get_g_opts(KEY_REVOKE));
            keeper = kept;
            keeperTokenHash = tokenHash(token);
        }
        return keeper;
    }

    private static long parseLong(final String text)
    {
        try
        {
            return Long.parseLong(text);
        }
        catch (Exception e)
        {
            return -1;
        }
    }

    /** What the keeper holds, kept in the profile's database; the route id with the hash of the token it names. */
    private static void saveKeeper(final Keeper kept, final String token)
    {
        if (kept.route != null)
        {
            HelperGeneric.set_g_opts(KEY_ROUTE, kept.route);
            HelperGeneric.set_g_opts(KEY_ROUTE_AT, Long.toString(kept.routeAt));
            HelperGeneric.set_g_opts(KEY_TOKEN, tokenHash(token));
        }
        else
        {
            HelperGeneric.del_g_opts(KEY_ROUTE);
            HelperGeneric.del_g_opts(KEY_ROUTE_AT);
            HelperGeneric.del_g_opts(KEY_TOKEN);
        }
        if (kept.revokeDue)
        {
            HelperGeneric.set_g_opts(KEY_REVOKE, "1");
        }
        else
        {
            HelperGeneric.del_g_opts(KEY_REVOKE);
        }
        heldRoute = kept.held() ? kept.route : null;
    }

    private static void run(final ScheduledExecutorService on, final Runnable task)
    {
        schedule(on, task, 0);
    }

    private static void schedule(final ScheduledExecutorService on, final Runnable task, final long delayMs)
    {
        final int queuedIn = generation;
        try
        {
            on.schedule(() -> {
                if (queuedIn != generation)
                {
                    return;
                }
                try
                {
                    task.run();
                }
                catch (Throwable e)
                {
                    // A Tox call can fail while Tox shuts down; the next connection gives the address again.
                    Log.i(TAG, "worker:EE:" + e.getClass().getSimpleName());
                }
            }, Math.max(0, delayMs), TimeUnit.MILLISECONDS);
        }
        catch (RejectedExecutionException e)
        {
            Log.i(TAG, "worker:EE:rejected");
        }
    }

    /**
     * On the keeper's thread: what changed first, then the calls of P6 due now. A route id they bring goes to the
     * friends that wake routes, unless the token changed while they ran (its change is queued and asks again).
     */
    private static void onKeeper(final java.util.function.Consumer<Keeper> change)
    {
        run(RELAY, () -> {
            final Keeper kept = keeper();
            final String token = currentToken();
            change.accept(kept);
            if (kept.held() && !kept.route.equals(givenRoute))
            {
                // A route id read from the database or kept: given with its address before the calls, which may wait.
                givenRoute = kept.route;
                heldRoute = kept.route;
                run(STATE, () -> giving().route());
            }
            final List<Call> calls = kept.check(clock.getAsLong(), relay);
            saveKeeper(kept, token);
            for (final Call call : calls)
            {
                // The kind of the call and its status only: never the route id nor the route capability.
                Log.i(TAG, "relay " + call.kind + ": " + call.status);
            }
            String last = null;
            for (final Call call : calls)
            {
                last = (told(call) != null) ? told(call) : last;
            }
            final boolean sameToken = tokenHash(token).equals(tokenHash(currentToken()));
            if (kept.held())
            {
                if (sameToken && !kept.route.equals(givenRoute))
                {
                    givenRoute = kept.route;
                    run(STATE, () -> giving().route());
                }
            }
            else
            {
                givenRoute = null;
                if (sameToken && (last != null))
                {
                    // A request for a route id that brought none (P4): the token address to the friends that wake one.
                    run(STATE, () -> giving().routeFailed());
                }
            }
            final long now = clock.getAsLong();
            if (kept.retryAt > now)
            {
                schedule(RELAY, () -> onKeeper(k -> { }), kept.retryAt - now);
            }
        });
    }

    // ---------------------------------------------------------------------------------- what calls in

    /** The database of the profile is open (MainActivity): an old route id refreshed, a missing one asked for. */
    static void started()
    {
        onKeeper(kept -> kept.start(clock.getAsLong()));
    }

    /** A friend's link came up (MainActivity, before any other packet): 190/04, then its address by P5. */
    static void friendOnline(final long friendNumber, final String friend)
    {
        if ((friend == null) || HelperRelay.is_any_relay(friend))
        {
            return;
        }
        packets.send(friendNumber, abilityPacket());
        final String key = friend.toUpperCase(Locale.ROOT);
        run(STATE, () -> {
            giving().online(key, clock.getAsLong());
            schedule(STATE, PushRoutes::endWaits, ABILITY_WAIT_MS);
        });
    }

    /** The 10 s that ended by now (on Giving's thread). */
    static void endWaits()
    {
        giving().endWaits(clock.getAsLong());
        saveFriends();
    }

    static void friendOffline(final String friend)
    {
        if (friend != null)
        {
            final String key = friend.toUpperCase(Locale.ROOT);
            run(STATE, () -> giving().offline(key));
        }
    }

    /** Packet 190/04 from a friend (PushPreviewPeers.onPacket), whatever previews this phone can read. */
    static void onAbility(final long friendNumber, final byte[] data, final int length)
    {
        final Boolean says = readAbility(data, length);
        if (says != null)
        {
            ability(HelperFriend.tox_friend_get_public_key__wrapper(friendNumber), says);
        }
    }

    static void ability(final String friend, final boolean says)
    {
        if ((friend == null) || HelperRelay.is_any_relay(friend))
        {
            return;
        }
        final String key = friend.toUpperCase(Locale.ROOT);
        run(STATE, () -> {
            giving().ability(key, says);
            saveFriends();
        });
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): an import over the profile with another own key took the friends' word
     * (KEY_FRIENDS, ImportLeftovers): Giving forgets it too, so that no save writes it back.
     */
    static void forgetRead()
    {
        run(STATE, () -> {
            synchronized (LOCK)
            {
                if (giving != null)
                {
                    for (final String key : giving.wakesRoute())
                    {
                        giving.forget(key);
                    }
                }
            }
        });
    }

    /** A friend deleted (HelperFriend.delete_friend): what it said goes with it. */
    static void forgetFriend(final String friend)
    {
        if (friend != null)
        {
            final String key = friend.toUpperCase(Locale.ROOT);
            run(STATE, () -> {
                giving().forget(key);
                saveFriends();
            });
        }
    }

    /**
     * A token was kept (HelperRelay.apply_notification_token_auto). Another than the keeper holds: every friend online
     * gets what P4 gives, and a route id that names it is asked for. The same one again (a first start keeps the token
     * the route id was just asked for) changes nothing, so no route id is left behind on the relay.
     */
    static void tokenChanged()
    {
        onKeeper(kept -> {
            final String token = currentToken();
            if (kept.token && tokenHash(token).equals(keeperTokenHash))
            {
                return;
            }
            keeperTokenHash = tokenHash(token);
            givenRoute = null;
            heldRoute = null;
            run(STATE, () -> giving().token());
            kept.token(token != null);
        });
    }

    /** The main space's level turned Off (PushOff): no address goes, and the route id is revoked. */
    static void levelOff()
    {
        heldRoute = null;
        run(STATE, () -> giving().off(true));
        onKeeper(kept -> {
            kept.token(false);
            kept.off(true);
        });
    }

    /** The main space's level left Off (PushOff): a revoke still due is dropped; the new token comes by itself. */
    static void levelOn()
    {
        run(STATE, () -> giving().off(false));
        onKeeper(kept -> kept.off(false));
    }

    // ---------------------------------------------------------------------------------- a profile that goes

    /** The longest the end of the process waits for the revoke of a profile that goes (Leaving). */
    static final long LEAVING_WAIT_MS = 3_000L;

    /** POST /route/revoke for a profile that goes; a test's own in its place. */
    interface LeavingRelay
    {
        /** The revoke of {@code capability} through {@code proxy} (null: none); the HTTP status, -1 for no answer. */
        int revoke(String capability, Proxy proxy);
    }

    static LeavingRelay leavingRelay = (capability, proxy) -> KhandaqPushCapability.postToRelayBy(
            REVOKE_URL, "{\"cap\":" + KhandaqPush.jsonString(capability) + "}", proxy);

    /** Where the revoke of a profile that goes runs: a thread of its own; a test's own in its place. */
    static Consumer<Runnable> leavingThread = task -> {
        final Thread thread = new Thread(task, "kq-push-route-leaving");
        thread.setDaemon(true);
        thread.start();
    };

    /** The main thread after a delay: the clock of the wait; a test's own in its place. */
    interface MainLater
    {
        void post(Runnable task, long delayMs);
    }

    static MainLater mainLater = (task, delayMs) -> new Handler(Looper.getMainLooper()).postDelayed(task, delayMs);

    /** Whether the end of a profile that goes waits: a second Delete profile or Erase everything is dropped. */
    private static final AtomicBoolean LEAVING_WAITS = new AtomicBoolean();

    /**
     * KHANDAQ (docs/WAKE.md 2.1 P6, 10): Delete profile and Erase everything end the process right after their first
     * step, and the start after it deletes the profile with its route capability, so the route id of the profile in
     * use is revoked before the process ends. Its route capability and the way to the relay are read while its
     * database is open (leaving); the revoke goes on a thread of its own, not the keeper's, whose calls may wait; the
     * end (the first screen asked for, the process ended) comes on the main thread once the relay answered or
     * LEAVING_WAIT_MS passed, whichever is first, and once; a second call while it waits, from the same screen or
     * another, is dropped. With nothing to revoke (no route capability, the network held) the end comes at once, as
     * before. The capability is held in memory only, and goes with the process.
     */
    static final class Leaving
    {
        private final String capability;
        private final Proxy proxy;
        private final AtomicBoolean begun = new AtomicBoolean();

        private Leaving(final String capability, final Proxy proxy)
        {
            this.capability = capability;
            this.proxy = proxy;
        }

        /** The revoke, then {@code end} on the main thread, once; {@code end} at once with nothing to revoke. */
        void thenEnd(final Runnable end)
        {
            if (!begun.compareAndSet(false, true))
            {
                return;
            }
            if (capability == null)
            {
                if (!LEAVING_WAITS.get())
                {
                    end.run();
                }
                return;
            }
            if (!LEAVING_WAITS.compareAndSet(false, true))
            {
                return;
            }
            final AtomicBoolean ended = new AtomicBoolean();
            final Runnable once = () -> {
                if (ended.compareAndSet(false, true))
                {
                    end.run();
                    // Reached only where the end does not end the process (a test's own end).
                    LEAVING_WAITS.set(false);
                }
            };
            mainLater.post(once, LEAVING_WAIT_MS);
            leavingThread.accept(() -> {
                int status = -1;
                try
                {
                    status = leavingRelay.revoke(capability, proxy);
                }
                catch (Exception e)
                {
                    Log.i(TAG, "leaving:EE:" + e.getClass().getSimpleName());
                }
                // The kind of the call and its status only: never the route capability.
                Log.i(TAG, "relay revoke of a profile that goes: " + status);
                mainLater.post(once, 0);
            });
        }
    }

    /**
     * The profile in use goes (ProfileDetailsActivity.wipeProfile, AppLockHelper.eraseEverything): its route
     * capability and the way to the relay, read now, before its database closes.
     */
    static Leaving leaving()
    {
        final String capability = HelperGeneric.get_g_opts(KEY_CAPABILITY);
        if ((capability == null) || capability.isEmpty() || KhandaqPushCapability.relayHeld())
        {
            return new Leaving(null, null);
        }
        return new Leaving(capability, KhandaqPushCapability.relayProxy());
    }

    /** What packet 181 carries to this friend now (HelperFriend.send_pushurl_to_friend). */
    static Give choiceFor(final String friend)
    {
        return (friend == null) ? Give.NONE : giving().choiceFor(friend.toUpperCase(Locale.ROOT));
    }

    /** Whether the friend's address waits for its 190/04 (HelperFriend.send_pushurl_to_all_friends skips it). */
    static boolean deferred(final String friend)
    {
        return (friend != null) && giving().deferred(friend.toUpperCase(Locale.ROOT));
    }

    /** The route address of this space, or null when it holds none. */
    static String routeAddress()
    {
        final String route = heldRoute;
        return (route == null) ? null : WakeAddress.ROUTE_PREFIX + "r=" + route;
    }

    /** For tests: no end of a profile that goes waits any more. */
    static void resetLeavingForTests()
    {
        LEAVING_WAITS.set(false);
    }

    /** For tests: what was queued is dropped, and the next use reads the profile's database again. */
    static void resetForTests() throws Exception
    {
        generation++;
        drainForTests();
        RELAY.submit(() -> {
            keeper = null;
            givenRoute = null;
            keeperTokenHash = null;
        }).get(10, TimeUnit.SECONDS);
        synchronized (LOCK)
        {
            giving = null;
        }
        heldRoute = null;
    }

    /** For tests: waits until Giving's thread has run what was queued before (from the keeper's thread too). */
    static void drainStateForTests() throws Exception
    {
        STATE.submit(() -> { }).get(10, TimeUnit.SECONDS);
    }

    /** For tests: waits until both threads have run what was queued before. */
    static void drainForTests() throws Exception
    {
        for (int round = 0; round < 4; round++)
        {
            RELAY.submit(() -> { }).get(10, TimeUnit.SECONDS);
            STATE.submit(() -> { }).get(10, TimeUnit.SECONDS);
        }
    }
}
