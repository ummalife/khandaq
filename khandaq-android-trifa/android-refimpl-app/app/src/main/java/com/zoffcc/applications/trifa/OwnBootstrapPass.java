package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 54, 56, 58 and 59): what a bootstrap pass makes of the person's own
 * nodes, and what the passes saw of them. No Android here: TrifaToxService feeds it the preferences, the lookups of
 * BootstrapHostResolver and toxcore's relay report.
 */
final class OwnBootstrapPass
{
    /** What the log and Copy diagnostics say in place of a node of the person's (rule 59). */
    static final String SAID = BootstrapPlanner.TIER_CUSTOM;

    private OwnBootstrapPass()
    {
    }

    /** The addresses a name stands for as IP literals: what was found so far, empty until a lookup found any. */
    interface Names
    {
        List<String> addresses(String name);
    }

    /** The network as this run of Tox has it: what rule 56 asks of it. */
    static final class Network
    {
        final boolean udp;
        final boolean ipv6;
        final OwnBootstrapNodes.Proxy proxy;
        final boolean directOnly;

        /** @param directOnly Direct connections only in effect (NetworkDefaults.directOnly): on, with UDP in effect */
        Network(final boolean udp, final boolean ipv6, final OwnBootstrapNodes.Proxy proxy, final boolean directOnly)
        {
            this.udp = udp;
            this.ipv6 = ipv6;
            this.proxy = proxy;
            this.directOnly = directOnly;
        }

        OwnBootstrapNodes.Use useOf(final OwnBootstrapNodes.Node node)
        {
            return OwnBootstrapNodes.useOf(node.kind, udp, ipv6, proxy, directOnly);
        }
    }

    /**
     * The nodes of a pass (rule 54): the person's own first, then the built-in list as before; under Only my nodes the
     * person's alone, the built-in list, its fast set and the fallback of rule 9 left out whatever is given for them.
     */
    static List<BootstrapPlanner.Node> nodes(final String[][] info, final String[][] fast,
                                             final List<BootstrapPlanner.Row> udpRows,
                                             final List<BootstrapPlanner.Row> tcpRows,
                                             final List<OwnBootstrapNodes.Node> own, final boolean onlyMine,
                                             final Network network, final Names names, final BootstrapPlanner.Ip ip)
    {
        final List<BootstrapPlanner.Row> ownUdp = new ArrayList<>();
        final List<BootstrapPlanner.Row> ownTcp = new ArrayList<>();
        rows(own, network, names, ownUdp, ownTcp);
        if (onlyMine && !own.isEmpty())
        {
            return BootstrapPlanner.nodes(null, null, null, null, ownUdp, ownTcp, ip);
        }
        return BootstrapPlanner.nodes(info, fast, udpRows, tcpRows, ownUdp, ownTcp, ip);
    }

    /**
     * Rule 56: of each node a pass uses, tox_bootstrap on its port (the UDP rows) and, unless Direct connections only
     * holds relays back, a relay on its TCP port; nothing of an IPv6 address while Use IPv6 is off, nor of a name
     * through the own proxy, which is not even looked up then. A name gives the addresses found for it, IPv4 alone
     * while Use IPv6 is off.
     */
    static void rows(final List<OwnBootstrapNodes.Node> own, final Network network, final Names names,
                     final List<BootstrapPlanner.Row> udpOut, final List<BootstrapPlanner.Row> tcpOut)
    {
        for (final OwnBootstrapNodes.Node n : own)
        {
            final OwnBootstrapNodes.Use use = network.useOf(n);
            if (!use.used())
            {
                continue;
            }
            for (final String a : addresses(n, network.ipv6, names))
            {
                if (use.bootstrap)
                {
                    udpOut.add(new BootstrapPlanner.Row(a, n.port, n.key));
                }
                if (use.relay)
                {
                    tcpOut.add(new BootstrapPlanner.Row(a, n.relayPort(), n.key));
                }
            }
        }
    }

    /** The IP literals of a node: its address, or what its name was found to stand for (IPv4 alone without IPv6). */
    static List<String> addresses(final OwnBootstrapNodes.Node node, final boolean ipv6, final Names names)
    {
        if (node.kind != OwnBootstrapNodes.Kind.NAME)
        {
            return Collections.singletonList(BootstrapPlanner.canonicalIp(node.address));
        }
        final List<String> out = new ArrayList<>();
        final List<String> found = names == null ? null : names.addresses(node.address);
        for (final String a : found == null ? Collections.<String>emptyList() : found)
        {
            final String literal = BootstrapPlanner.canonicalIp(a);
            if (BootstrapPlanner.isIpLiteral(literal) && (ipv6 || literal.indexOf(':') < 0) && !out.contains(literal))
            {
                out.add(literal);
            }
        }
        return out;
    }

    /** The node across edits of the list: its four fields. */
    static String idOf(final OwnBootstrapNodes.Node node)
    {
        return node.address + "|" + node.port + "|" + node.key + "|" + node.tcpPort;
    }

    /** Each node's relay endpoints, "ip:port" (BootstrapPlanner.address), by {@link #idOf}. */
    static Map<String, List<String>> relayEndpoints(final List<OwnBootstrapNodes.Node> own, final Names names)
    {
        final Map<String, List<String>> out = new LinkedHashMap<>();
        for (final OwnBootstrapNodes.Node n : own)
        {
            final List<String> endpoints = new ArrayList<>();
            for (final String a : addresses(n, true, names))
            {
                endpoints.add(BootstrapPlanner.address(a, n.relayPort()));
            }
            out.put(idOf(n), endpoints);
        }
        return out;
    }

    /**
     * Rule 59: {@code text} with every address of {@code addresses} said as {@link #SAID}: an IPv4 address only where
     * no digit or dot runs on from it, an IPv6 one only where no hexadecimal digit or colon does; names whole.
     */
    static String redact(final String text, final Collection<String> addresses)
    {
        if (text == null || text.isEmpty() || addresses == null || addresses.isEmpty())
        {
            return text;
        }
        final List<String> sorted = new ArrayList<>();
        for (final String a : addresses)
        {
            if (a != null && !a.trim().isEmpty() && !sorted.contains(a.trim()))
            {
                sorted.add(a.trim());
            }
        }
        // The longest first, so that no address is cut inside a longer one that holds it.
        Collections.sort(sorted, (x, y) -> y.length() - x.length());
        String out = text;
        for (final String a : sorted)
        {
            final String edge;
            if (a.indexOf(':') >= 0)
            {
                edge = "[0-9A-Fa-f:]";
            }
            else if (BootstrapPlanner.isIpLiteral(a))
            {
                edge = "[0-9.]";
            }
            else
            {
                edge = "[0-9A-Za-z.-]";
            }
            final Pattern p = Pattern.compile("(?<!" + edge + ")" + Pattern.quote(a) + "(?!" + edge + ")",
                                              Pattern.CASE_INSENSITIVE);
            out = p.matcher(out).replaceAll(Matcher.quoteReplacement(SAID));
        }
        return out;
    }

    /**
     * Rule 58: what the passes and toxcore's relay report saw of each node: whether its relay is connected, and how
     * many passes in a row took its relay without its connecting. A take is judged once BootstrapPlanner.SETTLE_MS
     * went by, as the planner judges its relays: a pass right after another does not count against a relay still in
     * its handshake.
     */
    static final class Watch
    {
        private static final class Seen
        {
            boolean connected;
            int unanswered;
            /** The last take not judged yet; -1 for none. */
            long takenAtMs = -1L;
        }

        private final Map<String, Seen> seen = new HashMap<>();

        /**
         * toxcore's relay report now (BootstrapPlanner.parseConnected), for the nodes of {@code endpoints}
         * ({@link #relayEndpoints}); a node no more in the list is forgotten.
         */
        synchronized void report(final Map<String, List<String>> endpoints,
                                 final List<BootstrapPlanner.Connected> connected, final long nowMs)
        {
            seen.keySet().retainAll(endpoints.keySet());
            final Set<String> on = connectedIds(endpoints, connected);
            for (final String id : endpoints.keySet())
            {
                final Seen s = seenOf(id);
                if (on.contains(id))
                {
                    s.connected = true;
                    s.unanswered = 0;
                    s.takenAtMs = -1L;
                    continue;
                }
                s.connected = false;
                if (s.takenAtMs >= 0L && nowMs - s.takenAtMs >= BootstrapPlanner.SETTLE_MS)
                {
                    s.unanswered++;
                    s.takenAtMs = -1L;
                }
            }
        }

        /**
         * A pass took these relays (BootstrapPlanner.Pass#relays). A take not judged yet keeps its time: passes that
         * come closer together than SETTLE_MS do not put the judgement off.
         */
        synchronized void took(final Map<String, List<String>> endpoints,
                               final List<BootstrapPlanner.Endpoint> relays, final long nowMs)
        {
            final Set<String> taken = new HashSet<>();
            for (final BootstrapPlanner.Endpoint e : relays)
            {
                taken.add(BootstrapPlanner.address(e.host, e.port) + "|" + e.key);
            }
            for (final Map.Entry<String, List<String>> node : endpoints.entrySet())
            {
                final String key = keyOf(node.getKey());
                for (final String at : node.getValue())
                {
                    if (taken.contains(at + "|" + key))
                    {
                        final Seen s = seenOf(node.getKey());
                        if (s.takenAtMs < 0L)
                        {
                            s.takenAtMs = nowMs;
                        }
                        break;
                    }
                }
            }
        }

        synchronized boolean connected(final OwnBootstrapNodes.Node node)
        {
            final Seen s = seen.get(idOf(node));
            return s != null && s.connected;
        }

        synchronized int unanswered(final OwnBootstrapNodes.Node node)
        {
            final Seen s = seen.get(idOf(node));
            return s == null ? 0 : s.unanswered;
        }

        /** Another network: nothing seen before holds on it (rule 13, as the planner starts over). */
        synchronized void forget()
        {
            seen.clear();
        }

        private Seen seenOf(final String id)
        {
            Seen s = seen.get(id);
            if (s == null)
            {
                s = new Seen();
                seen.put(id, s);
            }
            return s;
        }

        /** The key in an {@link #idOf}: address|port|key|tcpPort. */
        private static String keyOf(final String id)
        {
            final String[] parts = id.split("\\|", -1);
            return parts.length >= 3 ? parts[2] : "";
        }

        /**
         * The nodes whose relay the report names: by address and port, else by the address alone where one node alone
         * has it (toxcore may connect a relay on a port of its own memory, as BootstrapPlanner.nodeAt reads it).
         */
        private static Set<String> connectedIds(final Map<String, List<String>> endpoints,
                                                final List<BootstrapPlanner.Connected> connected)
        {
            final Map<String, Set<String>> byEndpoint = new HashMap<>();
            final Map<String, Set<String>> byIp = new HashMap<>();
            for (final Map.Entry<String, List<String>> node : endpoints.entrySet())
            {
                for (final String at : node.getValue())
                {
                    add(byEndpoint, at.toLowerCase(Locale.ROOT), node.getKey());
                    add(byIp, ipOf(at).toLowerCase(Locale.ROOT), node.getKey());
                }
            }
            final Set<String> out = new HashSet<>();
            for (final BootstrapPlanner.Connected c : connected)
            {
                if (c.group)
                {
                    continue;
                }
                final Set<String> exact =
                        byEndpoint.get(BootstrapPlanner.address(c.ip, c.port).toLowerCase(Locale.ROOT));
                if (exact != null)
                {
                    out.addAll(exact);
                    continue;
                }
                final Set<String> sameIp = byIp.get(c.ip.toLowerCase(Locale.ROOT));
                if (sameIp != null && sameIp.size() == 1)
                {
                    out.addAll(sameIp);
                }
            }
            return out;
        }

        private static void add(final Map<String, Set<String>> map, final String key, final String id)
        {
            Set<String> ids = map.get(key);
            if (ids == null)
            {
                ids = new HashSet<>();
                map.put(key, ids);
            }
            ids.add(id);
        }

        /** The IP of an "ip:port" or "[ip]:port". */
        private static String ipOf(final String endpoint)
        {
            final int colon = endpoint.lastIndexOf(':');
            final String host = colon < 0 ? endpoint : endpoint.substring(0, colon);
            return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        }
    }
}
