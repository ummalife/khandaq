package com.zoffcc.applications.trifa;

import com.google.common.net.InetAddresses;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * KHANDAQ (RU 2026-11): what a bootstrap pass hands to toxcore, by the contract in docs/NETWORK.md, "Bootstrap list,
 * tiers and the fast set". Pure Java, without Android and without native calls, so every rule is tested on the JVM;
 * TrifaToxService feeds it the node rows and toxcore's relay report, and makes the calls it returns.
 * <ol>
 * <li>Relays in list order: the user's own node first, then the fast set (rule 9), then the rest of the list.</li>
 * <li>A relay that is not connected takes tcp_ports[n % len] on the n-th pass that adds it, n counted per relay:
 * toxcore keeps the first address added for a key, so a pass adds each key once, and a relay the cap of rule 3
 * leaves out of a pass does not lose its turn.</li>
 * <li>At most 6 new relays and 2 of one ASN; a node without an ASN, such as the user's own, is an ASN of its own.
 * Relays still in their handshake ({@link #SETTLE_MS}) count against both, so passes close together (a group join
 * right after a reconnect) never have more than 6 handshakes going.</li>
 * <li>±30 % jitter on pass timing: {@link #jitter}, used by every timer that starts a pass.</li>
 * <li>A relay that failed 2 passes rests 5 minutes, and so does one toxcore dropped for stalling (wave 2, C2), which no
 * pass waits for ({@link #dropped}).</li>
 * <li>UDP bootstrap to ru and other nodes first, and to at most 2 hosting nodes a pass, in turn.</li>
 * <li>Both address families for ru and other nodes (and the user's own): UDP to both, and a relay's families
 * alternate from one add to the next, so that its addresses and ports all come in turn. On an IPv6-only network
 * ({@link Ip#V6_ONLY}) every node's IPv6 address comes first, hosting nodes' too. Through a proxy ({@link Ip#PROXY})
 * every node takes its IPv4 address alone, and its IPv6 one only when it has no IPv4.</li>
 * <li>Only IP literals reach toxcore: a name is looked up beforehand, off the tox thread (BootstrapHostResolver).</li>
 * <li>The fast set gives the first candidates; a list without one takes its first {@link #FALLBACK_FAST_NODES} TCP
 * nodes, 2 of an ASN at most.</li>
 * </ol>
 * Liveness (rules 10 to 14): no new relay while toxcore has 3 connected ({@link #ENOUGH_RELAYS}), but only while the
 * node itself is online. toxcore keeps that many relays it does not use (RECOMMENDED_FRIEND_TCP_CONNECTIONS) and closes
 * the others 10 s after they connect, so more would only be handshakes that toxcore throws away again. Offline, a
 * relay toxcore counts as connected may have frozen after its handshake, so every pass still adds 1 or 2 from other
 * ASNs; and a pass while offline never ends without a relay to try, resting or not ({@link #OFFLINE_RELAYS}). Those
 * added beside 3 connected count no failure, as toxcore may close one although it works; never resting, they are
 * taken in turn around the list ({@link #spareTurnKey}). After a network change the handshakes begun on the old
 * network leave the budget to the new one, and a wake starts over at most once per 5 minutes ({@link #wake}).
 */
final class BootstrapPlanner
{
    static final int MAX_NEW_RELAYS = 6;
    static final int MAX_NEW_RELAYS_PER_ASN = 2;
    static final int MAX_HOSTING_UDP = 2;
    static final int FAILED_PASSES_BEFORE_REST = 2;
    static final long REST_MS = 5L * 60L * 1000L;
    /**
     * Rule 12: a relay added this recently is still in its handshake. toxcore gives one that never connected 10 s
     * (TCP_CONNECTION_TIMEOUT, in whole seconds, checked on a later iteration) and silently drops an add of a relay key
     * it still holds, so until then the relay is neither added again nor judged failed.
     */
    static final long SETTLE_MS = 15_000L;
    /** While the node itself is online, no new relay while toxcore has this many connected (rule 10). */
    static final int ENOUGH_RELAYS = 3;
    /**
     * Rules 10 and 11: while the node is offline, the relays a pass still adds though toxcore has ENOUGH_RELAYS
     * connected, and the resting ones it takes when every relay rests.
     */
    static final int OFFLINE_RELAYS = 2;
    /** Rule 9: a list without a fast set takes this many of its first TCP nodes as one. */
    static final int FALLBACK_FAST_NODES = 8;
    /** Rule 13: the app in front and a push wake start over at most this often ({@link #wake}). */
    static final long WAKE_START_OVER_MS = 5L * 60L * 1000L;
    /**
     * KHANDAQ (Android NET-09, docs/NETWORK.md rule 67): after a return to the screen (of battery saving, or from a
     * pause of the loop: ScreenReturn), this long a pass plans as offline whatever our node's status
     * ({@link #doubtConnectedRelays}).
     */
    static final long RETURN_CHECK_MS = 15_000L;
    static final double JITTER = 0.30;

    /** The address families the network reaches now (rule 7). */
    enum Ip
    {
        /** IPv4 only: no IPv6, or IPv6 off. */
        V4,
        /** Both: each node's IPv4 address first, its IPv6 one too for the tiers that take both families. */
        DUAL,
        /**
         * IPv6 and no IPv4 route (IPv6-only, NAT64 most likely): each node's IPv6 address first, hosting nodes'
         * included, as toxcore takes literals and synthesizes no NAT64 address. An IPv4 address comes after it, and
         * alone for a node without IPv6: 464XLAT usually carries it.
         */
        V6_ONLY,
        /**
         * Through a proxy, whatever the network: each node's IPv4 address alone, and its IPv6 one only for a node
         * without IPv4. The proxy reaches the nodes: a SOCKS5 proxy reaches IPv6 only when it has IPv6 itself, and
         * toxcore writes an IPv6 target into an HTTP CONNECT without brackets, so an IPv6 attempt could cost a relay a
         * pass before its next port is ever tried.
         */
        PROXY
    }

    static final String TIER_CUSTOM = "custom";
    static final String TIER_RU = "ru";
    static final String TIER_OTHER = "other";
    static final String TIER_HOSTING = "hosting";

    private static final Pattern RELAY_LINE = Pattern.compile("port=\\s*(\\d+)\\s+ip=(\\S+)");

    /** An address and port of a node, as toxcore takes them. */
    static final class Endpoint
    {
        final String host;
        final int port;
        final String key;

        Endpoint(final String host, final int port, final String key)
        {
            this.host = host;
            this.port = port;
            this.key = key;
        }

        @Override
        public boolean equals(final Object o)
        {
            if (!(o instanceof Endpoint))
            {
                return false;
            }
            final Endpoint e = (Endpoint) o;
            return port == e.port && host.equals(e.host) && key.equals(e.key);
        }

        @Override
        public int hashCode()
        {
            return (host.hashCode() * 31 + port) * 31 + key.hashCode();
        }

        /** "95.181.230.108:3389", "[2a03:c980:db:5d::]:3389". */
        @Override
        public String toString()
        {
            return address(host, port);
        }
    }

    /** A row of a node table, or the user's own node: an IP literal, a port and a key. */
    static final class Row
    {
        final String host;
        final long port;
        final String key;

        Row(final String host, final long port, final String key)
        {
            this.host = host;
            this.port = port;
            this.key = key;
        }
    }

    /** A public key of the list: its tier and ASN, its UDP addresses, and its relay endpoints in turn. */
    static final class Node
    {
        final String key;
        final String tier;
        final String asn;
        final boolean fast;
        final List<Endpoint> udp;
        /** The endpoints a relay goes through, one for each pass that adds it (rules 2 and 7). */
        final List<Endpoint> relay;

        Node(final String key, final String tier, final String asn, final boolean fast, final List<Endpoint> udp,
             final List<Endpoint> relay)
        {
            this.key = key;
            this.tier = tier;
            this.asn = asn;
            this.fast = fast;
            this.udp = Collections.unmodifiableList(udp);
            this.relay = Collections.unmodifiableList(relay);
        }

        /** The user's own node and the fast set: all a pass in restricted mode takes. */
        boolean first()
        {
            return fast || TIER_CUSTOM.equals(tier);
        }

        /** The ASN rule 3 counts: a node without one is an ASN of its own. */
        String asnKey()
        {
            return asn.isEmpty() ? "key:" + key : asn;
        }
    }

    /** The calls of one pass: UDP bootstrap first, then the relays to add. */
    static final class Pass
    {
        final List<Endpoint> udp;
        final List<Endpoint> relays;
        final boolean fastOnly;
        /** Relays toxcore reported connected when the pass began, the list's or not. */
        final int connected;
        /** Relays still in their handshake when the pass began. */
        final int settling;
        /** Relays resting when the pass began (rule 5). */
        final int resting;

        Pass(final List<Endpoint> udp, final List<Endpoint> relays, final boolean fastOnly, final int connected,
             final int settling, final int resting)
        {
            this.udp = Collections.unmodifiableList(udp);
            this.relays = Collections.unmodifiableList(relays);
            this.fastOnly = fastOnly;
            this.connected = connected;
            this.settling = settling;
            this.resting = resting;
        }
    }

    /** What the planner keeps of a relay between passes. */
    private static final class RelayState
    {
        /** How many passes added it; the next one takes the endpoint at this index. */
        int tries;
        int failedPasses;
        long addedAtMs;
        /** False from an add until it connected, or SETTLE_MS passed without it connecting. */
        boolean settled = true;
        long restUntilMs;
        /**
         * Its last add, not a rule 11 pick, came beside ENOUGH_RELAYS connected ones (offline, rule 10). toxcore gives
         * an onion slot only while fewer than 3 are taken (TCP_connection.c, NUM_ONION_TCP_CONNECTIONS) and closes a
         * connected relay that carries no friend 10 s after it connected (kill_nonused_tcp), so this one may be closed
         * although it works: not connecting proves nothing, and it counts no failure.
         */
        boolean spare;
        /**
         * Its last add was a rule 11 pick, taken while it rested. One that ends without connecting rests again from
         * then, whatever the connected count: a new rest is what hands the fallback to the next pair, where keeping
         * the old one would take the same pair on every pass until that rest ended.
         */
        boolean fallback;
        /**
         * Its handshake began on a network that has gone since (startOver with a new network): it takes no place in
         * the budget, counts no failure, and is still not added again before SETTLE_MS (rule 12).
         */
        boolean stale;
    }

    private final Map<String, RelayState> states = new HashMap<>();
    /** When startOver last ran, for {@link #wake}; nothing before the first one. */
    private boolean startedOver;
    private long startedOverAtMs;
    private int hostingCursor;
    /**
     * Rule 10: the last relay a pass beside ENOUGH_RELAYS connected took; the next such pass starts after it, around
     * the list. Those relays never rest, so without it every such pass would take the same first two, blocked or not,
     * for as long as the slots stay frozen. Null until one is taken and after {@link #startOver}; a wake keeps it.
     */
    private String spareTurnKey;
    /**
     * KHANDAQ (wave 2, C2, docs/NETWORK.md rule 19): run each time the passes start over, after the planner did:
     * toxcore is to forget the stalls of every relay then (TcpRelayStalls#forgetSoon). It runs under the planner's
     * lock, so it must not block.
     */
    private final Runnable onStartOver;
    /** C2: how many times the passes started over, so that a drop from before the last one rests nothing. */
    private long startOvers;
    /** Rule 67: until then a pass plans as offline whatever our node's status; nothing before the first return. */
    private long doubtUntilMs = Long.MIN_VALUE;

    BootstrapPlanner()
    {
        this(() -> {
        });
    }

    /** @param onStartOver run each time the passes start over ({@link #clear}) */
    BootstrapPlanner(final Runnable onStartOver)
    {
        this.onStartOver = onStartOver;
    }

    // =============================================================================================
    // the nodes
    // =============================================================================================

    /**
     * The nodes of a pass in the order they are tried: the user's own, the fast set, then the rest of the list in
     * DEFAULT_NODE_INFO order; rows of a key not in DEFAULT_NODE_INFO (a node list fetched by hand) last, as hosting.
     *
     * @param info      DEFAULT_NODE_INFO: {public_key, tier, asn} in list order
     * @param fast      FAST_NODES: {ip, udp_port, public_key, tcp_ports, tier, asn}, one row per address
     * @param udpRows   the UDP table, IP literals
     * @param tcpRows   the TCP relay table, IP literals
     * @param customUdp the user's own UDP node, IP literals
     * @param customTcp the user's own relay, IP literals
     * @param ip        the address families the network reaches now
     */
    static List<Node> nodes(final String[][] info, final String[][] fast, final List<Row> udpRows,
                            final List<Row> tcpRows, final List<Row> customUdp, final List<Row> customTcp,
                            final Ip ip)
    {
        final Map<String, String[]> infoByKey = new HashMap<>();
        final Map<String, Integer> rankByKey = new HashMap<>();
        for (int i = 0; info != null && i < info.length; i++)
        {
            if (info[i] != null && info[i].length >= 3 && info[i][0] != null)
            {
                final String key = upper(info[i][0]);
                infoByKey.put(key, info[i]);
                rankByKey.put(key, i);
            }
        }

        final Map<String, Builder> builders = new LinkedHashMap<>();
        for (final Row r : nonNull(customTcp))
        {
            builder(builders, r.key, TIER_CUSTOM, "").relay(r.host, r.port);
        }
        for (final Row r : nonNull(customUdp))
        {
            builder(builders, r.key, TIER_CUSTOM, "").udp(r.host, r.port);
        }
        for (final String[] f : fast == null ? new String[0][] : fast)
        {
            if (f == null || f.length < 6 || f[2] == null)
            {
                continue;
            }
            final Builder b = builder(builders, f[2], f[4], f[5]);
            b.fast = true;
            b.udp(f[0], parsePort(f[1]));
            for (final String p : f[3] == null ? new String[0] : f[3].split(","))
            {
                b.relay(f[0], parsePort(p));
            }
        }
        for (final Row r : nonNull(udpRows))
        {
            final String[] i = infoByKey.get(upper(r.key));
            builder(builders, r.key, i == null ? TIER_HOSTING : i[1], i == null ? "" : i[2]).udp(r.host, r.port);
        }
        for (final Row r : nonNull(tcpRows))
        {
            final String[] i = infoByKey.get(upper(r.key));
            builder(builders, r.key, i == null ? TIER_HOSTING : i[1], i == null ? "" : i[2]).relay(r.host, r.port);
        }

        final List<Builder> ordered = new ArrayList<>(builders.values());
        final Map<String, Integer> appearance = new HashMap<>();
        for (int i = 0; i < ordered.size(); i++)
        {
            appearance.put(ordered.get(i).key, i);
        }
        final Comparator<Builder> order = (a, b) -> {
            final int ga = group(a);
            final int gb = group(b);
            if (ga != gb)
            {
                return ga - gb;
            }
            final int ra = rankByKey.containsKey(a.key) ? rankByKey.get(a.key) : Integer.MAX_VALUE;
            final int rb = rankByKey.containsKey(b.key) ? rankByKey.get(b.key) : Integer.MAX_VALUE;
            if (ra != rb)
            {
                return ra < rb ? -1 : 1;
            }
            return appearance.get(a.key) - appearance.get(b.key);
        };
        Collections.sort(ordered, order);
        if (fallbackFastSet(ordered, ip))
        {
            Collections.sort(ordered, order);
        }

        final List<Node> out = new ArrayList<>();
        for (final Builder b : ordered)
        {
            out.add(b.build(ip));
        }
        return out;
    }

    /**
     * Rule 9: a list without a fast set (none of its nodes is in FAST_NODES, or FAST_NODES is empty) takes its first
     * FALLBACK_FAST_NODES TCP nodes in list order as one, 2 of an ASN at most. The user's own nodes come first anyway
     * and are not counted. True when it took any.
     */
    private static boolean fallbackFastSet(final List<Builder> ordered, final Ip ip)
    {
        for (final Builder b : ordered)
        {
            if (b.fast)
            {
                return false;
            }
        }
        final Map<String, Integer> perAsn = new HashMap<>();
        int taken = 0;
        for (final Builder b : ordered)
        {
            if (taken >= FALLBACK_FAST_NODES)
            {
                break;
            }
            final String asn = b.asn.isEmpty() ? "key:" + b.key : b.asn;
            if (TIER_CUSTOM.equals(b.tier) || !b.hasRelay(ip) || count(perAsn, asn) >= MAX_NEW_RELAYS_PER_ASN)
            {
                continue;
            }
            increment(perAsn, asn);
            b.fast = true;
            taken++;
        }
        return taken > 0;
    }

    /** The user's own nodes, then the fast set, then the rest. */
    private static int group(final Builder b)
    {
        if (TIER_CUSTOM.equals(b.tier))
        {
            return 0;
        }
        return b.fast ? 1 : 2;
    }

    private static Builder builder(final Map<String, Builder> builders, final String key, final String tier,
                                   final String asn)
    {
        final String k = upper(key);
        Builder b = builders.get(k);
        if (b == null)
        {
            b = new Builder(k, tier == null ? TIER_HOSTING : tier, asn == null ? "" : asn);
            builders.put(k, b);
        }
        return b;
    }

    private static final class Builder
    {
        final String key;
        final String tier;
        final String asn;
        boolean fast;
        /** Addresses in the order met, each with its UDP port. */
        final Map<String, Long> udpPortByHost = new LinkedHashMap<>();
        /** Addresses in the order met, each with its TCP ports in the order met. */
        final Map<String, LinkedHashSet<Long>> tcpPortsByHost = new LinkedHashMap<>();

        Builder(final String key, final String tier, final String asn)
        {
            this.key = key;
            this.tier = tier;
            this.asn = asn;
        }

        void udp(final String host, final long port)
        {
            final String h = canonicalIp(host);
            if (isIpLiteral(h) && validPort(port) && !udpPortByHost.containsKey(h))
            {
                udpPortByHost.put(h, port);
            }
        }

        void relay(final String host, final long port)
        {
            final String h = canonicalIp(host);
            if (!isIpLiteral(h) || !validPort(port))
            {
                return;
            }
            LinkedHashSet<Long> ports = tcpPortsByHost.get(h);
            if (ports == null)
            {
                ports = new LinkedHashSet<>();
                tcpPortsByHost.put(h, ports);
            }
            ports.add(port);
        }

        /** The tiers that take both families (rule 7). */
        boolean both()
        {
            return TIER_CUSTOM.equals(tier) || TIER_RU.equals(tier) || TIER_OTHER.equals(tier);
        }

        /** Whether the node has a relay address of a family the network reaches. */
        boolean hasRelay(final Ip ip)
        {
            return !families(tcpPortsByHost.keySet(), both(), ip).isEmpty();
        }

        Node build(final Ip ip)
        {
            final boolean both = both();

            final List<Endpoint> udp = new ArrayList<>();
            for (final String h : families(udpPortByHost.keySet(), both, ip))
            {
                udp.add(new Endpoint(h, (int) (long) udpPortByHost.get(h), key));
            }

            final List<String> hosts = families(tcpPortsByHost.keySet(), both, ip);
            final List<Long> ports = new ArrayList<>();
            for (final String h : hosts)
            {
                for (final long p : tcpPortsByHost.get(h))
                {
                    if (!ports.contains(p))
                    {
                        ports.add(p);
                    }
                }
            }
            // Add n takes ports[n % P] (rule 2). With two families it also alternates them (rule 7); when P is even,
            // plain alternation would pair each port with one family only, so the second round of ports swaps the
            // families: P = 2 gives v4:p0, v6:p1, v6:p0, v4:p1. Every address and port comes once in 2P adds.
            final List<Endpoint> relay = new ArrayList<>();
            final int p = ports.size();
            final int a = hosts.size();
            for (int n = 0; n < a * p; n++)
            {
                final long port = ports.get(n % p);
                final int family = a == 1 ? 0 : (p % 2 == 0 ? (n + n / p) % 2 : n % 2);
                final String host = hosts.get(family);
                if (tcpPortsByHost.get(host).contains(port))
                {
                    relay.add(new Endpoint(host, (int) port, key));
                }
            }
            return new Node(key, tier, asn, fast, udp, relay);
        }
    }

    /**
     * The addresses a node uses, the first one first: its first IPv4 and, for the tiers that take both families, its
     * first IPv6 too; IPv6 only when it can be reached, and alone only for a node without IPv4. On an IPv6-only
     * network the other way round: IPv6 first for every node, IPv4 after it for the tiers of both families, and
     * alone for a node without IPv6. Through a proxy one address whatever the tier: IPv4, or IPv6 without it.
     */
    private static List<String> families(final Set<String> hosts, final boolean both, final Ip ip)
    {
        String v4 = null;
        String v6 = null;
        for (final String h : hosts)
        {
            if (h.indexOf(':') >= 0)
            {
                if (ip != Ip.V4 && v6 == null)
                {
                    v6 = h;
                }
            }
            else if (v4 == null)
            {
                v4 = h;
            }
        }
        final String first = (ip == Ip.V6_ONLY) ? v6 : v4;
        final String second = (ip == Ip.V6_ONLY) ? v4 : v6;
        final List<String> out = new ArrayList<>();
        if (first != null)
        {
            out.add(first);
        }
        if (second != null && ((both && ip != Ip.PROXY) || first == null))
        {
            out.add(second);
        }
        return out;
    }

    // =============================================================================================
    // a pass
    // =============================================================================================

    /**
     * The calls of one pass; remembers the relays it adds, to judge them on a later pass.
     *
     * @param nodes    from {@link #nodes}
     * @param report   tox_get_all_tcp_relays(): the relays toxcore has connected; null when it could not say
     * @param nowMs    a clock that only goes forward
     * @param fastOnly restricted mode: the user's own nodes and the fast set only
     * @param relays   false when relays are off ("Direct connections only"): UDP bootstrap only
     * @param online   the node's own connection status is not none (rules 10 and 11); taken as offline for
     *                 RETURN_CHECK_MS after a return ({@link #doubtConnectedRelays})
     */
    synchronized Pass plan(final List<Node> nodes, final String report, final long nowMs, final boolean fastOnly,
                           final boolean relays, final boolean online)
    {
        final Map<String, Node> byAddress = nodesByAddress(nodes);
        final Set<String> connected = new HashSet<>();
        final Set<String> connectedAsns = new HashSet<>();
        int connectedCount = 0;
        for (final Connected c : parseConnected(report))
        {
            if (!c.group)
            {
                connectedCount++;
                final Node n = nodeAt(byAddress, c.ip, c.port);
                if (n != null)
                {
                    connected.add(n.key);
                    connectedAsns.add(n.asnKey());
                }
            }
        }
        final int resting = judge(connected, nowMs);

        final List<Endpoint> udp = new ArrayList<>();
        final List<Node> hosting = new ArrayList<>();
        for (final Node n : nodes)
        {
            if (fastOnly && !n.first())
            {
                continue;
            }
            if (TIER_CUSTOM.equals(n.tier) || TIER_RU.equals(n.tier) || TIER_OTHER.equals(n.tier))
            {
                udp.addAll(n.udp);
            }
            else if (!n.udp.isEmpty())
            {
                hosting.add(n);
            }
        }
        if (!hosting.isEmpty())
        {
            final int take = Math.min(MAX_HOSTING_UDP, hosting.size());
            for (int i = 0; i < take; i++)
            {
                udp.addAll(hosting.get((hostingCursor + i) % hosting.size()).udp);
            }
            hostingCursor = (hostingCursor + take) % hosting.size();
        }

        // In their handshake, and in the budget and the ASN cap; not one begun on a network that has gone since.
        int settling = 0;
        final Map<String, Integer> perAsn = new HashMap<>();
        for (final Node n : nodes)
        {
            final RelayState s = states.get(n.key);
            if (s != null && !s.settled && !s.stale)
            {
                settling++;
                increment(perAsn, n.asnKey());
            }
        }
        // KHANDAQ (Android NET-09, rule 67): right after a return, our node's status proves nothing of the relays
        // toxcore lists connected; rules 10 and 11 take it as offline.
        final boolean confirmed = online && nowMs >= doubtUntilMs;
        // Rule 10: "enough relays" holds only while the node itself is online. Offline, a relay toxcore counts as
        // connected may have frozen after its handshake (toxcore reconnects it to the same address), so new ones still
        // come, from ASNs that none of the connected relays is in.
        final int budget;
        if (!relays || (confirmed && connectedCount >= ENOUGH_RELAYS))
        {
            budget = 0;
        }
        else if (connectedCount >= ENOUGH_RELAYS)
        {
            budget = Math.min(OFFLINE_RELAYS, MAX_NEW_RELAYS - settling);
        }
        else
        {
            budget = MAX_NEW_RELAYS - settling;
        }
        // Beside that many connected (offline only, as online the budget is 0) an add counts no failure and so never
        // rests: such passes take the list in turn, each starting after the last relay the one before it took.
        final boolean spare = connectedCount >= ENOUGH_RELAYS;
        final int first = spare ? after(nodes, spareTurnKey) : 0;
        final Set<String> avoidAsns = confirmed ? Collections.<String>emptySet() : connectedAsns;
        final List<Endpoint> added = new ArrayList<>();
        for (int i = 0; i < nodes.size(); i++)
        {
            if (added.size() >= budget)
            {
                break;
            }
            final Node n = nodes.get((first + i) % nodes.size());
            if (!candidate(n, fastOnly, connected, avoidAsns))
            {
                continue;
            }
            final RelayState s = state(n.key);
            if (!s.settled || s.restUntilMs > nowMs || count(perAsn, n.asnKey()) >= MAX_NEW_RELAYS_PER_ASN)
            {
                continue;
            }
            add(n, s, perAsn, added, nowMs, spare, false);
            if (spare)
            {
                spareTurnKey = n.key;
            }
        }

        // Rule 11: offline, a pass never ends with no relay to try. When every one rests, the ones whose rest ends
        // first, under the same caps. They keep their rest while in their handshake, one that ends without connecting
        // rests again from then (RelayState#fallback), and they leave the spare relays' turn where it was.
        if (relays && !confirmed && settling == 0 && added.isEmpty())
        {
            final List<Node> waiting = new ArrayList<>();
            for (final Node n : nodes)
            {
                final RelayState s = states.get(n.key);
                if (s != null && s.restUntilMs > nowMs && candidate(n, fastOnly, connected, avoidAsns))
                {
                    waiting.add(n);
                }
            }
            // A stable sort: the same end of rest keeps list order.
            Collections.sort(waiting, (a, b) -> Long.compare(states.get(a.key).restUntilMs,
                                                             states.get(b.key).restUntilMs));
            for (final Node n : waiting)
            {
                if (added.size() >= OFFLINE_RELAYS)
                {
                    break;
                }
                if (count(perAsn, n.asnKey()) < MAX_NEW_RELAYS_PER_ASN)
                {
                    add(n, states.get(n.key), perAsn, added, nowMs, false, true);
                }
            }
        }
        return new Pass(udp, added, fastOnly, connectedCount, settling, resting);
    }

    /** Where a pass that takes the list in turn starts: after the node of this key, at the head for none. */
    private static int after(final List<Node> nodes, final String key)
    {
        for (int i = 0; key != null && i < nodes.size(); i++)
        {
            if (nodes.get(i).key.equals(key))
            {
                return i + 1;
            }
        }
        return 0;
    }

    /** A relay this pass may add, rests and caps aside. */
    private static boolean candidate(final Node n, final boolean fastOnly, final Set<String> connected,
                                     final Set<String> avoidAsns)
    {
        return !n.relay.isEmpty() && (!fastOnly || n.first()) && !connected.contains(n.key)
               && !avoidAsns.contains(n.asnKey());
    }

    /**
     * Adds a relay on its next endpoint (rule 2); it is in its handshake from now.
     *
     * @param spare    beside ENOUGH_RELAYS connected ones: it counts no failure ({@link RelayState#spare})
     * @param fallback a rule 11 pick: if it ends without connecting it rests again ({@link RelayState#fallback})
     */
    private static void add(final Node n, final RelayState s, final Map<String, Integer> perAsn,
                            final List<Endpoint> added, final long nowMs, final boolean spare, final boolean fallback)
    {
        increment(perAsn, n.asnKey());
        added.add(n.relay.get(s.tries % n.relay.size()));
        s.tries++;
        s.addedAtMs = nowMs;
        s.settled = false;
        s.spare = spare;
        s.fallback = fallback;
        s.stale = false;
    }

    /**
     * Judges the relays added before: connected, or failed once SETTLE_MS went by without it, unless it was a spare or
     * a stale add. A relay that failed FAILED_PASSES_BEFORE_REST passes rests REST_MS, and a rule 11 pick that failed
     * rests REST_MS again at once, whatever the connected count. Returns how many rest now, out of their handshake.
     */
    private int judge(final Set<String> connected, final long nowMs)
    {
        int resting = 0;
        for (final Map.Entry<String, RelayState> e : states.entrySet())
        {
            final RelayState s = e.getValue();
            if (connected.contains(e.getKey()))
            {
                s.settled = true;
                s.failedPasses = 0;
                s.restUntilMs = 0L;
            }
            else if (!s.settled && nowMs - s.addedAtMs >= SETTLE_MS)
            {
                s.settled = true;
                if (s.fallback && !s.stale)
                {
                    s.failedPasses = 0;
                    s.restUntilMs = nowMs + REST_MS;
                }
                else if (!s.spare && !s.stale)
                {
                    s.failedPasses++;
                    if (s.failedPasses >= FAILED_PASSES_BEFORE_REST)
                    {
                        s.failedPasses = 0;
                        s.restUntilMs = nowMs + REST_MS;
                    }
                }
            }
            if (s.settled && s.restUntilMs > nowMs)
            {
                resting++;
            }
        }
        return resting;
    }

    private RelayState state(final String key)
    {
        RelayState s = states.get(key);
        if (s == null)
        {
            s = new RelayState();
            states.put(key, s);
        }
        return s;
    }

    /**
     * Rule 13: another network or the user asking start over, every time ({@link #clear}), and the passes beside
     * ENOUGH_RELAYS connected take the list from its head again ({@link #spareTurnKey}).
     *
     * @param newNetwork another network: a handshake begun before it went with the old one, so it leaves the budget
     *                   to the new network and counts no failure ({@link RelayState#stale})
     */
    synchronized void startOver(final long nowMs, final boolean newNetwork)
    {
        clear(nowMs, newNetwork);
        spareTurnKey = null;
    }

    /**
     * Rule 13: the app came to the front or a push woke it while the node is offline. It starts over only when
     * nothing did for WAKE_START_OVER_MS: wakes come every 15 to 25 s while a message waits, and starting over on each
     * would clear every failure before a relay could rest, while rests are what take a pass past the head of the
     * list. For the same reason it leaves the spare relays their turn ({@link #spareTurnKey}). The caller asks for a
     * pass at once either way.
     *
     * @return whether it started over
     */
    synchronized boolean wake(final long nowMs)
    {
        if (startedOver && nowMs - startedOverAtMs < WAKE_START_OVER_MS)
        {
            return false;
        }
        clear(nowMs, false);
        return true;
    }

    /**
     * KHANDAQ (Android NET-09, docs/NETWORK.md rule 67): a return to the screen at nowMs, of battery saving with the
     * screen on or from a pause of the loop (ScreenReturn). The relays toxcore lists connected may have died with their
     * connections in the pause, and toxcore's word that our node is online is as old as it: for RETURN_CHECK_MS a pass
     * plans as offline (rules 10 and 11), so 3 connected relays let it add up to OFFLINE_RELAYS, of ASNs none of them
     * is in, while toxcore takes a connected one that does not answer for dead. Then online counts again. A later
     * return keeps its own end; an earlier one never shortens it. The drop of the relays that stall goes by our node's
     * status as it is (rule 16).
     */
    synchronized void doubtConnectedRelays(final long nowMs)
    {
        doubtUntilMs = Math.max(doubtUntilMs, nowMs + RETURN_CHECK_MS);
    }

    /** KHANDAQ (wave 2, C2): how many times the passes started over so far; a drop names it ({@link #dropped}). */
    synchronized long startOvers()
    {
        return startOvers;
    }

    /**
     * KHANDAQ (wave 2, C2, docs/NETWORK.md rule 17): the relays of the list toxcore dropped for stalling, by their
     * keys, at nowMs. Each rests REST_MS from then on, as one that failed FAILED_PASSES_BEFORE_REST passes, so its
     * failures before are forgotten; and no pass waits for it under rule 12: toxcore holds it no more, so it is neither
     * in its handshake nor connected. Its next add takes its next endpoint (rule 2).
     *
     * @param startOversBefore {@link #startOvers} before toxcore was asked to drop them: should the passes have started
     *                         over since, on another thread, none of them rests, as that start over lifted every rest
     */
    synchronized void dropped(final Collection<String> keys, final long nowMs, final long startOversBefore)
    {
        if (startOversBefore != startOvers)
        {
            return;
        }
        for (final String key : keys)
        {
            final RelayState s = state(upper(key));
            s.settled = true;
            s.failedPasses = 0;
            s.restUntilMs = nowMs + REST_MS;
        }
    }

    /**
     * A start over: what failed before may work now, so nothing rests and no failed pass counts. A relay added less
     * than SETTLE_MS ago stays in its handshake (rule 12): toxcore still holds it and would drop it if it came again.
     * Each relay keeps its place in its endpoints. toxcore forgets the stalls too ({@link #onStartOver}, C2).
     */
    private void clear(final long nowMs, final boolean newNetwork)
    {
        for (final RelayState s : states.values())
        {
            s.settled = s.settled || nowMs - s.addedAtMs >= SETTLE_MS;
            if (newNetwork && !s.settled)
            {
                s.stale = true;
            }
            s.failedPasses = 0;
            s.restUntilMs = 0L;
        }
        startedOver = true;
        startedOverAtMs = nowMs;
        startOvers++;
        onStartOver.run();
    }

    // =============================================================================================
    // what toxcore reports
    // =============================================================================================

    /** A relay toxcore reports connected. */
    static final class Connected
    {
        final String ip;
        final int port;
        /** A relay of a group chat's own connections rather than of the node's. */
        final boolean group;

        Connected(final String ip, final int port, final boolean group)
        {
            this.ip = ip;
            this.port = port;
            this.group = group;
        }
    }

    /**
     * The relays of a tox_get_all_tcp_relays() report: "port=%5d ip=%s" lines, under "FRS:" for the node's own
     * connections and under "GRP:" for group chats. toxcore lists connected relays only.
     */
    static List<Connected> parseConnected(final String report)
    {
        final List<Connected> out = new ArrayList<>();
        if (report == null)
        {
            return out;
        }
        boolean group = false;
        for (final String line : report.split("\n"))
        {
            if (line.startsWith("GRP:"))
            {
                group = true;
                continue;
            }
            if (line.startsWith("FRS:"))
            {
                group = false;
                continue;
            }
            final Matcher m = RELAY_LINE.matcher(line);
            if (m.find())
            {
                try
                {
                    out.add(new Connected(canonicalIp(m.group(2)), Integer.parseInt(m.group(1)), group));
                }
                catch (NumberFormatException ignored)
                {
                    // not a port: not a relay line
                }
            }
        }
        return out;
    }

    /**
     * The node of each address a relay report can name, for {@link #nodeAt}: every endpoint as "ip:port"
     * ({@link #address}), a relay endpoint before a UDP one, and an IP alone where one node alone has it. Two nodes on
     * one IP are told apart by their ports.
     */
    static Map<String, Node> nodesByAddress(final List<Node> nodes)
    {
        final Map<String, Node> out = new HashMap<>();
        final Map<String, Node> byIp = new HashMap<>();
        final Set<String> shared = new HashSet<>();
        for (final boolean relay : new boolean[]{true, false})
        {
            for (final Node n : nodes)
            {
                for (final Endpoint e : relay ? n.relay : n.udp)
                {
                    final String at = address(e.host, e.port);
                    if (!out.containsKey(at))
                    {
                        out.put(at, n);
                    }
                    final Node other = byIp.get(e.host);
                    if (other == null)
                    {
                        byIp.put(e.host, n);
                    }
                    else if (other != n)
                    {
                        shared.add(e.host);
                    }
                }
            }
        }
        for (final Map.Entry<String, Node> e : byIp.entrySet())
        {
            if (!shared.contains(e.getKey()))
            {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /**
     * The node of a relay toxcore reports at ip:port: by both, else by the IP where one node alone has it (toxcore
     * may connect a relay on a port of its own memory); null for a relay of none of the nodes.
     */
    static Node nodeAt(final Map<String, Node> byAddress, final String ip, final int port)
    {
        final Node n = byAddress.get(address(ip, port));
        return (n != null) ? n : byAddress.get(ip);
    }

    /**
     * For the log: each relay by tier, ASN and port, never by address, as the user's own node is their own server:
     * "[ru/AS210079:3389, custom:443]".
     */
    static String describe(final List<Endpoint> relays, final List<Node> nodes)
    {
        final Map<String, Node> byKey = new HashMap<>();
        for (final Node n : nodes)
        {
            byKey.put(n.key, n);
        }
        final StringBuilder out = new StringBuilder("[");
        for (final Endpoint e : relays)
        {
            if (out.length() > 1)
            {
                out.append(", ");
            }
            final Node n = byKey.get(e.key);
            out.append(n == null ? "unlisted" : n.tier);
            if (n != null && !n.asn.isEmpty())
            {
                out.append("/AS").append(n.asn);
            }
            out.append(':').append(e.port);
        }
        return out.append(']').toString();
    }

    // =============================================================================================
    // timing and addresses
    // =============================================================================================

    /** Rule 4: an interval with ±30 % jitter; {@code unit} is uniform in [0, 1), 0.5 keeps the interval as it is. */
    static long jitter(final long baseMs, final double unit)
    {
        final double u = Math.max(0d, Math.min(1d, unit));
        return Math.round(baseMs * (1d - JITTER + 2d * JITTER * u));
    }

    /** True for an IPv4 or IPv6 literal, with or without brackets; false for a name, which would need DNS. */
    static boolean isIpLiteral(final String host)
    {
        return host != null && InetAddresses.isInetAddress(unbracket(host.trim()));
    }

    /**
     * One spelling per address, so that a relay toxcore reports is found in the list: IPv6 in the form inet_ntop gives
     * (RFC 5952). Anything that is no literal comes back trimmed.
     */
    static String canonicalIp(final String host)
    {
        if (host == null)
        {
            return "";
        }
        final String h = unbracket(host.trim());
        return InetAddresses.isInetAddress(h) ? InetAddresses.toAddrString(InetAddresses.forString(h)) : h;
    }

    /** "1.2.3.4:443", "[2a03::1]:3389". */
    static String address(final String host, final long port)
    {
        return (host.indexOf(':') >= 0 ? "[" + host + "]" : host) + ":" + port;
    }

    private static String unbracket(final String h)
    {
        return (h.length() > 2 && h.startsWith("[") && h.endsWith("]")) ? h.substring(1, h.length() - 1) : h;
    }

    private static boolean validPort(final long port)
    {
        return port > 0 && port <= 65535;
    }

    private static long parsePort(final String text)
    {
        try
        {
            return Long.parseLong(text == null ? "" : text.trim());
        }
        catch (NumberFormatException e)
        {
            return -1L;
        }
    }

    private static String upper(final String key)
    {
        return key == null ? "" : key.trim().toUpperCase(Locale.ROOT);
    }

    private static int count(final Map<String, Integer> counts, final String key)
    {
        final Integer n = counts.get(key);
        return n == null ? 0 : n;
    }

    private static void increment(final Map<String, Integer> counts, final String key)
    {
        counts.put(key, count(counts, key) + 1);
    }

    private static <T> List<T> nonNull(final List<T> list)
    {
        return list == null ? Collections.<T>emptyList() : list;
    }
}
