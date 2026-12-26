package com.zoffcc.applications.trifa;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * KHANDAQ (RU 2026-11, C10): the text "Copy diagnostics" on the Network screen puts on this phone's clipboard, for
 * support. How the network looks from here: the transport, the relays connected with their tier and port, the last
 * bootstrap passes and how long they took, the restricted-network mode (C5), the proxy, the app and its libraries.
 * Sections of key=value lines, as the desktop's NetworkDiagnostics::supportReport. Nothing is sent anywhere: the
 * person copies it and passes it on. As on the desktop it holds states and counts, never an address, a whole key, a
 * name or a message: a relay a pass dropped goes by the first 8 digits of its key, as the logs name keys (C2).
 */
final class NetworkDiagnosticsReport
{
    /** The passes the report keeps: the last ones, enough to see how they are paced. */
    static final int MAX_PASSES = 12;
    /** The tier of a relay that is in none of our lists. */
    static final String TIER_UNLISTED = "unlisted";

    private static final Deque<Pass> PASSES = new ArrayDeque<>();
    /** When our node last lost the network (self connection NONE), wall clock; -1 while it has not since start. */
    private static volatile long wentOfflineWallMs = -1L;

    private NetworkDiagnosticsReport()
    {
    }

    /** One bootstrap pass, as TrifaToxService.bootstrap_pass made it. */
    static final class Pass
    {
        final long wallMs;
        final boolean fastOnly;
        final long tookMs;
        final int udpAccepted;
        final int udpTotal;
        final int relaysAdded;
        final int connected;
        final int settling;
        final int resting;
        /**
         * KHANDAQ (wave 2, C2, docs/NETWORK.md rule 16): how many relays toxcore dropped for stalling when the pass
         * began, and the first 8 digits of the key of each it named (TcpRelayStalls.Dropped); -1 for a pass that asked
         * for no drop: the node was online, or C2 is off.
         */
        final int dropped;
        final List<String> droppedKeys;

        Pass(final long wallMs, final boolean fastOnly, final long tookMs, final int udpAccepted, final int udpTotal,
             final int relaysAdded, final int connected, final int settling, final int resting)
        {
            this(wallMs, fastOnly, tookMs, udpAccepted, udpTotal, relaysAdded, connected, settling, resting, -1,
                 Collections.<String>emptyList());
        }

        Pass(final long wallMs, final boolean fastOnly, final long tookMs, final int udpAccepted, final int udpTotal,
             final int relaysAdded, final int connected, final int settling, final int resting, final int dropped,
             final List<String> droppedKeys)
        {
            this.wallMs = wallMs;
            this.fastOnly = fastOnly;
            this.tookMs = tookMs;
            this.udpAccepted = udpAccepted;
            this.udpTotal = udpTotal;
            this.relaysAdded = relaysAdded;
            this.connected = connected;
            this.settling = settling;
            this.resting = resting;
            this.dropped = dropped;
            this.droppedKeys = Collections.unmodifiableList(new ArrayList<>(droppedKeys));
        }
    }

    /** A relay toxcore reports connected, and what our list says of it: its tier and port, not its address. */
    static final class Relay
    {
        final int port;
        /** custom, ru, other or hosting, as BootstrapPlanner tiers the lists; TIER_UNLISTED for none of them. */
        final String tier;
        final boolean fast;
        /** Used by our node's own connections (the friends' section of the report). */
        final boolean node;
        /** Used by group chats. */
        final boolean groups;

        Relay(final int port, final String tier, final boolean fast, final boolean node, final boolean groups)
        {
            this.port = port;
            this.tier = tier;
            this.fast = fast;
            this.node = node;
            this.groups = groups;
        }
    }

    /** What the report says, read by NetworkDiagnosticsCollector. */
    static final class Snapshot
    {
        long nowWallMs;
        String app = "";
        String android = "";
        String device = "";
        String toxcore = "";
        String jni = "";
        String sodium = "";
        long uptimeMs = -1L;
        /** TOX_CONNECTION: 0 none, 1 TCP, 2 UDP. */
        int selfConnection;
        /** Wall clock: when the node came online (connected) or lost the network (not); -1 when unknown. */
        long sinceWallMs = -1L;
        boolean internet;
        boolean defaultNetworkLost;
        String transport = "none";
        boolean validated;
        boolean ipv6;
        /** IPv6 and no IPv4 route: every node's IPv6 address first (docs/NETWORK.md rule 7). */
        boolean ipv6Only;
        /** proxy(...): which proxy Tox talks through and how it answers (C7). */
        String proxy = "none";
        /** RestrictedNetworkMode.summary (C5). */
        String restricted = "no";
        /** KHANDAQ (task 45, docs/NETWORK.md rule 59): how many nodes of the person's own; never an address. */
        int ownNodes;
        /** KHANDAQ (task 45, rule 59): Only my nodes. */
        boolean onlyMine;
        int reconnectAttempt;
        List<Relay> relays = new ArrayList<>();
        List<Pass> passes = new ArrayList<>();
        /** KHANDAQ (Android NET-09, docs/NETWORK.md rule 66): the pauses of the tox loop, the oldest first. */
        List<PauseMeter.Pause> pauses = new ArrayList<>();
    }

    // =============================================================================================
    // what the node does, as it happens
    // =============================================================================================

    static void recordPass(final Pass pass)
    {
        synchronized (PASSES)
        {
            PASSES.addLast(pass);
            while (PASSES.size() > MAX_PASSES)
            {
                PASSES.removeFirst();
            }
        }
    }

    /** The last passes, the oldest first. */
    static List<Pass> recentPasses()
    {
        synchronized (PASSES)
        {
            return new ArrayList<>(PASSES);
        }
    }

    /** The self connection callback: our node lost the network now. */
    static void wentOffline(final long wallMs)
    {
        wentOfflineWallMs = wallMs;
    }

    static long wentOfflineWallMs()
    {
        return wentOfflineWallMs;
    }

    // =============================================================================================
    // the relays
    // =============================================================================================

    /**
     * The relays of a tox_get_all_tcp_relays() report, each once in the order toxcore gives them, with their tier and
     * fast-set place from the nodes of the last pass. A relay is listed under our node's own connections and again
     * under every group chat that uses it.
     */
    static List<Relay> relays(final String report, final List<BootstrapPlanner.Node> nodes)
    {
        final Map<String, BootstrapPlanner.Node> byAddress =
                BootstrapPlanner.nodesByAddress(nodes == null ? new ArrayList<>() : nodes);
        final Map<String, Use> uses = new LinkedHashMap<>();
        for (final BootstrapPlanner.Connected c : BootstrapPlanner.parseConnected(report))
        {
            final String at = BootstrapPlanner.address(c.ip, c.port);
            Use use = uses.get(at);
            if (use == null)
            {
                use = new Use(c.ip, c.port);
                uses.put(at, use);
            }
            use.node |= !c.group;
            use.groups |= c.group;
        }
        final List<Relay> out = new ArrayList<>();
        for (final Use use : uses.values())
        {
            final BootstrapPlanner.Node n = BootstrapPlanner.nodeAt(byAddress, use.ip, use.port);
            out.add(new Relay(use.port, n == null ? TIER_UNLISTED : n.tier, n != null && n.fast, use.node,
                              use.groups));
        }
        return out;
    }

    private static final class Use
    {
        final String ip;
        final int port;
        boolean node;
        boolean groups;

        Use(final String ip, final int port)
        {
            this.ip = ip;
            this.port = port;
        }
    }

    // =============================================================================================
    // the text
    // =============================================================================================

    /**
     * C7: "none", or the proxy Tox talks through and how it answers now: "orbot answer=ok", "own local=yes port=10808
     * answer=none". Whether it is on this phone, never its address.
     */
    static String proxy(final SocksProxy proxy, final SocksProxy.Answer answer)
    {
        if (proxy == null)
        {
            return "none";
        }
        final String kind = proxy.own ? "own local=" + yesNo(proxy.loopback()) + " port=" + proxy.port : "orbot";
        return kind + " answer=" + (answer == null ? "unknown" : answer.name().toLowerCase(Locale.ROOT));
    }

    /**
     * KHANDAQ (NET-02, docs/NETWORK.md rule 48): the own proxy this run of Tox holds its network for, as the desktop
     * says it: "own held=address", "own held=port". Nothing is asked of it.
     */
    static String heldProxy(final SocksProxy.Fault fault)
    {
        return "own held=" + (fault == SocksProxy.Fault.PORT ? "port" : "address");
    }

    static String format(final Snapshot s, final TimeZone zone)
    {
        final SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT);
        day.setTimeZone(zone);
        final SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.ROOT);
        time.setTimeZone(zone);

        final StringBuilder out = new StringBuilder();
        out.append("--- khandaq network diagnostics ---\n");
        line(out, "time", day.format(new Date(s.nowWallMs)));
        line(out, "app", s.app);
        line(out, "android", s.android);
        line(out, "device", s.device);
        out.append("toxcore=").append(text(s.toxcore)).append(" jni=").append(text(s.jni)).append(" sodium=")
           .append(text(s.sodium)).append('\n');
        line(out, "uptime", duration(s.uptimeMs));

        out.append("--- network ---\n");
        line(out, "self_connection", connectionName(s.selfConnection));
        line(out, s.selfConnection == 0 ? "offline_for" : "online_for",
             s.sinceWallMs > 0L ? duration(s.nowWallMs - s.sinceWallMs) : "since start");
        line(out, "internet", yesNo(s.internet));
        line(out, "default_network_lost", yesNo(s.defaultNetworkLost));
        line(out, "transport", s.transport);
        line(out, "validated", yesNo(s.validated));
        line(out, "ipv6", s.ipv6 && s.ipv6Only ? "only" : yesNo(s.ipv6));
        line(out, "proxy", s.proxy);
        out.append("own_nodes=").append(s.ownNodes).append(" only_mine=").append(s.onlyMine ? "on" : "off")
           .append('\n');
        line(out, "restricted", s.restricted);
        line(out, "reconnect_attempt", String.valueOf(s.reconnectAttempt));

        out.append("--- relays ---\n");
        line(out, "relays", String.valueOf(s.relays.size()));
        for (final Relay r : s.relays)
        {
            out.append("relay tier=").append(r.tier)
               .append(" port=").append(r.port)
               .append(" fast=").append(yesNo(r.fast))
               .append(" use=").append(r.node ? (r.groups ? "node+groups" : "node") : "groups")
               .append('\n');
        }

        out.append("--- passes, the last ").append(s.passes.size()).append(" ---\n");
        long previous = -1L;
        for (final Pass p : s.passes)
        {
            out.append("pass=").append(time.format(new Date(p.wallMs)))
               .append(" gap=").append(previous < 0L ? "-" : duration(p.wallMs - previous))
               .append(" kind=").append(p.fastOnly ? "fast" : "full")
               .append(" took_ms=").append(p.tookMs)
               .append(" udp=").append(p.udpAccepted).append('/').append(p.udpTotal)
               .append(" relays_added=").append(p.relaysAdded)
               .append(" connected=").append(p.connected)
               .append(" settling=").append(p.settling)
               .append(" resting=").append(p.resting)
               .append(droppedOf(p))
               .append('\n');
            previous = p.wallMs;
        }

        // KHANDAQ (Android NET-09, docs/NETWORK.md rule 66): how long ago, not when; durations, states and counts only.
        if (!s.pauses.isEmpty())
        {
            out.append("--- pauses, the last ").append(s.pauses.size()).append(" ---\n");
            for (final PauseMeter.Pause p : s.pauses)
            {
                out.append("pause ago=").append(duration(s.nowWallMs - p.wallMs))
                   .append(" kind=").append(p.battery ? "battery" : "loop")
                   .append(" away=").append(duration(p.awayMs))
                   .append(" slept=").append(duration(p.sleptMs))
                   .append(" status=").append(p.status < 0 ? "-" : connectionName(p.status))
                   .append(" dropped=").append(countOrNone(p.dropped))
                   .append(" offline_ms=").append(countOrNone(p.offlineMs))
                   .append(" online_ms=").append(countOrNone(p.onlineMs))
                   .append(" friend_drop_ms=").append(countOrNone(p.friendDropMs))
                   .append(" friend_up_ms=").append(countOrNone(p.friendUpMs))
                   .append(" watched=").append(duration(p.watchedMs))
                   .append('\n');
            }
        }
        return out.toString();
    }

    /** A count or milliseconds, "-" for none (-1). */
    private static String countOrNone(final long value)
    {
        return value < 0L ? "-" : String.valueOf(value);
    }

    /**
     * KHANDAQ (wave 2, C2): what a pass dropped, as its line here and its bootstrap_pass line in the log end, as on the
     * desktop: " dropped=2 dropped_keys=1A2B3C4D,5E6F7A8B", " dropped=0", and nothing for a pass that asked for no
     * drop.
     */
    static String droppedOf(final Pass pass)
    {
        if (pass.dropped < 0)
        {
            return "";
        }
        final String said = " dropped=" + pass.dropped;
        return pass.droppedKeys.isEmpty() ? said : said + " dropped_keys=" + String.join(",", pass.droppedKeys);
    }

    /** "45s", "3m10s", "1h02m", "2d03h"; "unknown" for a negative span. */
    static String duration(final long ms)
    {
        if (ms < 0L)
        {
            return "unknown";
        }
        final long s = ms / 1000L;
        if (s < 60L)
        {
            return s + "s";
        }
        if (s < 3600L)
        {
            return (s / 60L) + "m" + two(s % 60L) + "s";
        }
        if (s < 86400L)
        {
            return (s / 3600L) + "h" + two((s / 60L) % 60L) + "m";
        }
        return (s / 86400L) + "d" + two((s / 3600L) % 24L) + "h";
    }

    static String connectionName(final int selfConnection)
    {
        // TOX_CONNECTION_NONE, TOX_CONNECTION_TCP and TOX_CONNECTION_UDP, as the desktop names them.
        switch (selfConnection)
        {
            case 1:
                return "tcp";
            case 2:
                return "udp";
            default:
                return "none";
        }
    }

    private static void line(final StringBuilder out, final String key, final String value)
    {
        out.append(key).append('=').append(text(value)).append('\n');
    }

    /** One line, whatever a library or the system wrote. */
    private static String text(final String value)
    {
        if (value == null || value.trim().isEmpty())
        {
            return "unknown";
        }
        return value.trim().replace('\n', ' ').replace('\r', ' ');
    }

    private static String yesNo(final boolean value)
    {
        return value ? "yes" : "no";
    }

    private static String two(final long n)
    {
        return n < 10L ? "0" + n : String.valueOf(n);
    }
}
