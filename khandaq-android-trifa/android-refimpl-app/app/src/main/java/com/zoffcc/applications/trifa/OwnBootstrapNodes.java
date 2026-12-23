package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 53 to 61): the person's own bootstrap nodes, as the contract and
 * tools/own-nodes/own_nodes_vectors.json say them: the four fields of a node, the list of 8, deleting, what a pass
 * takes of a node, its state, the value of the row, the line of none answering and the move of the old keys of the
 * debug builds. No Android here: OwnNodesVectorsTest holds every case of the vectors against it.
 */
final class OwnBootstrapNodes
{
    static final int MAX_NODES = 8;
    /** Rule 61: the six keys of the debug builds, moved into the list at every start. */
    static final String[] OLD_UDP_KEYS = {"custom_bootstrap_udp_ip", "custom_bootstrap_udp_port",
                                          "custom_bootstrap_udp_keyhex"};
    static final String[] OLD_TCP_KEYS = {"custom_bootstrap_tcp_ip", "custom_bootstrap_tcp_port",
                                          "custom_bootstrap_tcp_keyhex"};

    /** Rule 53: only these are trimmed, as every platform agrees on them. */
    private static final String TRIM = " \t\r\n";
    private static final Pattern IPV4 = Pattern.compile("(?:0|[1-9][0-9]{0,2})(?:\\.(?:0|[1-9][0-9]{0,2})){3}");
    private static final Pattern DIGITS_AND_DOTS = Pattern.compile("[0-9.]+");
    private static final Pattern IPV6_CHARS = Pattern.compile("[0-9A-Fa-f:]+");
    private static final Pattern HEXTET = Pattern.compile("[0-9A-Fa-f]{1,4}");
    private static final Pattern LABEL = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
    private static final Pattern ALL_DIGITS = Pattern.compile("[0-9]+");
    private static final Pattern PORT = Pattern.compile("[0-9]{1,5}");
    private static final Pattern KEY = Pattern.compile("[0-9A-Fa-f]{64}");
    private static final Pattern KEY_SEPARATORS = Pattern.compile("[ \t\r\n:-]");
    private static final Pattern HOST_PORT = Pattern.compile("([^:\\[\\]]+):([0-9]{1,5})");
    private static final Pattern IPV6_PORT = Pattern.compile("\\[([^\\[\\]]+)\\]:([0-9]{1,5})");

    private OwnBootstrapNodes()
    {
    }

    /** The kind of a node's address, by the names of the vectors. */
    enum Kind
    {
        IPV4("ipv4"),
        IPV6("ipv6"),
        NAME("name");

        final String code;

        Kind(final String code)
        {
            this.code = code;
        }

        static Kind of(final String code)
        {
            for (final Kind k : values())
            {
                if (k.code.equals(code))
                {
                    return k;
                }
            }
            return null;
        }
    }

    /** Why a field, or the list, refuses what was typed (the words of tools/settings/settings_words.json). */
    enum Refusal
    {
        ADDRESS("address"),
        ADDRESS_NAME("addressName"),
        PORT("port"),
        KEY("key"),
        TCP_PORT("tcpPort"),
        SAME("same"),
        FULL("full");

        final String code;

        Refusal(final String code)
        {
            this.code = code;
        }
    }

    /** What a node's row says under it (rule 58). */
    enum State
    {
        CONNECTED("connected"),
        TRYING("trying"),
        NO_ANSWER("noAnswer"),
        NAME_NOT_FOUND("nameNotFound"),
        USED_FOR_UDP("usedForUdp"),
        IPV6_OFF("ipv6Off"),
        NAME_THROUGH_PROXY("nameThroughProxy");

        final String code;

        State(final String code)
        {
            this.code = code;
        }

        /** None of these answers, nor will it answer by itself (rule 58, the line of none answering). */
        boolean silent()
        {
            return this == NO_ANSWER || this == NAME_NOT_FOUND || this == IPV6_OFF || this == NAME_THROUGH_PROXY;
        }
    }

    /** The value of the row Bootstrap nodes (rule 58). */
    enum Row
    {
        BUILT_IN("builtIn"),
        YOURS_FIRST("yoursFirst"),
        YOURS_ONLY("yoursOnly");

        final String code;

        Row(final String code)
        {
            this.code = code;
        }
    }

    /** What Delete asks before it deletes. */
    enum Question
    {
        DELETE("delete"),
        DELETE_LAST("deleteLast");

        final String code;

        Question(final String code)
        {
            this.code = code;
        }
    }

    /** The proxy Tox talks through: none, the person's own (NET-02), or Orbot's Tor (Android). */
    enum Proxy
    {
        NONE,
        OWN,
        TOR
    }

    /** Where the lookup of a node's name stands (rule 57); an IP address is found. */
    enum Lookup
    {
        FOUND,
        PENDING,
        NOT_FOUND
    }

    /** A node as the list keeps it: the address as rule 53 keeps it, its kind, the port, the key, the TCP port. */
    static final class Node
    {
        final String address;
        final Kind kind;
        final int port;
        final String key;
        /** 0: the same as {@link #port}. */
        final int tcpPort;

        Node(final String address, final Kind kind, final int port, final String key, final int tcpPort)
        {
            this.address = address;
            this.kind = kind;
            this.port = port;
            this.key = key;
            this.tcpPort = tcpPort;
        }

        /** The port of its relay. */
        int relayPort()
        {
            return tcpPort == 0 ? port : tcpPort;
        }

        /** Rule 53: the same address, port and key are one node, whatever the TCP port. */
        boolean same(final Node other)
        {
            return other != null && address.equals(other.address) && port == other.port && key.equals(other.key);
        }

        @Override
        public boolean equals(final Object o)
        {
            if (!(o instanceof Node))
            {
                return false;
            }
            final Node n = (Node) o;
            return same(n) && kind == n.kind && tcpPort == n.tcpPort;
        }

        @Override
        public int hashCode()
        {
            return ((address.hashCode() * 31 + port) * 31 + key.hashCode()) * 31 + tcpPort;
        }

        /** Never in a log: a node of one's own can tell who one is (rule 59). */
        @Override
        public String toString()
        {
            return "custom:" + port;
        }
    }

    /** The four fields as typed: a node, or the refusals in the order of the fields. */
    static final class Typed
    {
        final Node node;
        final List<Refusal> refused;

        Typed(final Node node, final List<Refusal> refused)
        {
            this.node = node;
            this.refused = Collections.unmodifiableList(refused);
        }
    }

    /** The list after a node is put in it, or why it is not. */
    static final class Put
    {
        final List<Node> list;
        final Refusal refused;

        Put(final List<Node> list, final Refusal refused)
        {
            this.list = list;
            this.refused = refused;
        }
    }

    /** What Delete asks, and the list and Only my nodes after it. */
    static final class Deleted
    {
        final Question asks;
        final List<Node> list;
        final boolean onlyMine;

        Deleted(final Question asks, final List<Node> list, final boolean onlyMine)
        {
            this.asks = asks;
            this.list = list;
            this.onlyMine = onlyMine;
        }
    }

    /** What a pass takes of a node (rule 56): tox_bootstrap, its UDP, its relay; or why nothing. */
    static final class Use
    {
        final State notUsed;
        final boolean bootstrap;
        final boolean udp;
        final boolean relay;

        private Use(final State notUsed, final boolean bootstrap, final boolean udp, final boolean relay)
        {
            this.notUsed = notUsed;
            this.bootstrap = bootstrap;
            this.udp = udp;
            this.relay = relay;
        }

        static Use notUsed(final State why)
        {
            return new Use(why, false, false, false);
        }

        static Use used(final boolean udp, final boolean relay)
        {
            return new Use(null, true, udp, relay);
        }

        boolean used()
        {
            return notUsed == null;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // the fields (rule 53)
    // ---------------------------------------------------------------------------------------------

    static String trim(final String text)
    {
        if (text == null)
        {
            return "";
        }
        int start = 0;
        int end = text.length();
        while (start < end && TRIM.indexOf(text.charAt(start)) >= 0)
        {
            start++;
        }
        while (end > start && TRIM.indexOf(text.charAt(end - 1)) >= 0)
        {
            end--;
        }
        return text.substring(start, end);
    }

    /** The kind and the address as kept, or null when it is no address of a node. */
    static Object[] addressOf(final String text)
    {
        final String t = trim(text);
        if (t.isEmpty() || t.length() > 255 || !ascii(t))
        {
            return null;
        }
        if (t.startsWith("[") && t.endsWith("]"))
        {
            return ipv6Of(t.substring(1, t.length() - 1));
        }
        if (t.indexOf(':') >= 0)
        {
            return ipv6Of(t);
        }
        if (DIGITS_AND_DOTS.matcher(t).matches())
        {
            return ipv4Of(t);
        }
        return nameOf(t);
    }

    private static Object[] ipv4Of(final String text)
    {
        if (!IPV4.matcher(text).matches())
        {
            return null;
        }
        final String[] parts = text.split("\\.", -1);
        final int[] octets = new int[4];
        for (int i = 0; i < 4; i++)
        {
            octets[i] = Integer.parseInt(parts[i]);
            if (octets[i] > 255)
            {
                return null;
            }
        }
        final boolean unspecified = octets[0] == 0 && octets[1] == 0 && octets[2] == 0 && octets[3] == 0;
        final boolean multicast = octets[0] >= 224 && octets[0] <= 239;
        final boolean broadcast = octets[0] == 255 && octets[1] == 255 && octets[2] == 255 && octets[3] == 255;
        if (unspecified || multicast || broadcast)
        {
            return null;
        }
        return new Object[]{Kind.IPV4, text};
    }

    /**
     * No IPv4 address written inside and no zone; and not ::/96 but ::1, nor ::ffff:0:0/96: the platforms write those
     * differently, so no form of them would be shared. Kept in the short form of RFC 5952.
     */
    private static Object[] ipv6Of(final String text)
    {
        if (text.isEmpty() || !IPV6_CHARS.matcher(text).matches())
        {
            return null;
        }
        final int[] h = hextets(text);
        if (h == null)
        {
            return null;
        }
        boolean zero = true;
        for (final int v : h)
        {
            zero &= v == 0;
        }
        boolean high96Zero = true;
        for (int i = 0; i < 6; i++)
        {
            high96Zero &= h[i] == 0;
        }
        final boolean mapped = h[0] == 0 && h[1] == 0 && h[2] == 0 && h[3] == 0 && h[4] == 0 && h[5] == 0xFFFF;
        final boolean loopback = high96Zero && h[6] == 0 && h[7] == 1;
        if (zero || (h[0] >> 8) == 0xFF || mapped || (high96Zero && !loopback))
        {
            return null;
        }
        return new Object[]{Kind.IPV6, compressed(h)};
    }

    /** The 8 groups of an IPv6 address written with hexadecimal digits and colons only, or null. */
    private static int[] hextets(final String text)
    {
        final String[] parts = text.split(":", -1);
        if (parts.length < 3 || parts.length > 9)
        {
            return null;
        }
        int skip = -1;
        for (int i = 1; i < parts.length - 1; i++)
        {
            if (parts[i].isEmpty())
            {
                if (skip >= 0)
                {
                    return null;
                }
                skip = i;
            }
        }
        final int hi;
        final int lo;
        if (skip >= 0)
        {
            int partsHi = skip;
            int partsLo = parts.length - skip - 1;
            if (parts[0].isEmpty())
            {
                partsHi--;
                if (partsHi != 0)
                {
                    return null;
                }
            }
            if (parts[parts.length - 1].isEmpty())
            {
                partsLo--;
                if (partsLo != 0)
                {
                    return null;
                }
            }
            if (8 - (partsHi + partsLo) < 1)
            {
                return null;
            }
            hi = partsHi;
            lo = partsLo;
        }
        else
        {
            if (parts.length != 8 || parts[0].isEmpty() || parts[parts.length - 1].isEmpty())
            {
                return null;
            }
            hi = 8;
            lo = 0;
        }
        final int[] out = new int[8];
        for (int i = 0; i < hi; i++)
        {
            if (!HEXTET.matcher(parts[i]).matches())
            {
                return null;
            }
            out[i] = Integer.parseInt(parts[i], 16);
        }
        for (int i = 0; i < lo; i++)
        {
            final String part = parts[parts.length - lo + i];
            if (!HEXTET.matcher(part).matches())
            {
                return null;
            }
            out[8 - lo + i] = Integer.parseInt(part, 16);
        }
        return out;
    }

    /** RFC 5952: lower case, no leading zeros, the longest run of 2 groups of zeros or more as "::", the first. */
    private static String compressed(final int[] h)
    {
        int bestStart = -1;
        int bestLength = 0;
        int start = -1;
        int length = 0;
        for (int i = 0; i < 8; i++)
        {
            if (h[i] == 0)
            {
                if (start < 0)
                {
                    start = i;
                }
                length++;
                if (length > bestLength)
                {
                    bestLength = length;
                    bestStart = start;
                }
            }
            else
            {
                start = -1;
                length = 0;
            }
        }
        final StringBuilder out = new StringBuilder();
        if (bestLength < 2)
        {
            for (int i = 0; i < 8; i++)
            {
                out.append(i == 0 ? "" : ":").append(Integer.toHexString(h[i]));
            }
            return out.toString();
        }
        for (int i = 0; i < bestStart; i++)
        {
            out.append(i == 0 ? "" : ":").append(Integer.toHexString(h[i]));
        }
        out.append("::");
        for (int i = bestStart + bestLength; i < 8; i++)
        {
            out.append(i == bestStart + bestLength ? "" : ":").append(Integer.toHexString(h[i]));
        }
        return out.toString();
    }

    private static Object[] nameOf(final String text)
    {
        final String name = (text.endsWith(".") ? text.substring(0, text.length() - 1) : text).toLowerCase(
                Locale.ROOT);
        if (name.isEmpty() || name.length() > 253)
        {
            return null;
        }
        final String[] labels = name.split("\\.", -1);
        for (final String label : labels)
        {
            if (!LABEL.matcher(label).matches())
            {
                return null;
            }
        }
        if (ALL_DIGITS.matcher(labels[labels.length - 1]).matches())
        {
            return null;
        }
        return new Object[]{Kind.NAME, name};
    }

    /** A port from 1 to 65535 in 5 digits at most, or -1. */
    static int portOf(final String text)
    {
        final String t = trim(text);
        if (!PORT.matcher(t).matches())
        {
            return -1;
        }
        final int value = Integer.parseInt(t);
        return value >= 1 && value <= 65535 ? value : -1;
    }

    /** 64 hexadecimal digits in upper case, spaces, line ends, colons and hyphens among them dropped; or null. */
    static String keyOf(final String text)
    {
        final String t = KEY_SEPARATORS.matcher(text == null ? "" : text).replaceAll("");
        return KEY.matcher(t).matches() ? t.toUpperCase(Locale.ROOT) : null;
    }

    /** The four fields as typed (rule 53); {@code ownProxy}: the person's own proxy is on. */
    static Typed nodeOf(final String addressTyped, final String portTyped, final String keyTyped,
                        final String tcpPortTyped, final boolean ownProxy)
    {
        String address = addressTyped == null ? "" : addressTyped;
        String port = portTyped == null ? "" : portTyped;
        if (trim(port).isEmpty())
        {
            Matcher split = IPV6_PORT.matcher(trim(address));
            if (!split.matches())
            {
                split = HOST_PORT.matcher(trim(address));
            }
            if (split.matches())
            {
                address = split.group(1);
                port = split.group(2);
            }
        }
        final List<Refusal> refused = new ArrayList<>();
        final Object[] kindAndAddress = addressOf(address);
        if (kindAndAddress == null)
        {
            refused.add(Refusal.ADDRESS);
        }
        else if (kindAndAddress[0] == Kind.NAME && ownProxy)
        {
            refused.add(Refusal.ADDRESS_NAME);
        }
        final int udpPort = portOf(port);
        if (udpPort < 0)
        {
            refused.add(Refusal.PORT);
        }
        final String key = keyOf(keyTyped);
        if (key == null)
        {
            refused.add(Refusal.KEY);
        }
        int relayPort = trim(tcpPortTyped).isEmpty() ? 0 : portOf(tcpPortTyped);
        if (relayPort < 0)
        {
            refused.add(Refusal.TCP_PORT);
        }
        if (!refused.isEmpty())
        {
            return new Typed(null, refused);
        }
        if (relayPort == udpPort)
        {
            relayPort = 0;
        }
        return new Typed(new Node((String) kindAndAddress[1], (Kind) kindAndAddress[0], udpPort, key, relayPort),
                         refused);
    }

    private static boolean ascii(final String text)
    {
        for (int i = 0; i < text.length(); i++)
        {
            if (text.charAt(i) > 0x7F)
            {
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------------------------------------
    // the list (rules 53 and 54)
    // ---------------------------------------------------------------------------------------------

    /** {@code replacing}: the index of the node edited, or -1 for a node added. */
    static Put put(final List<Node> nodes, final Node node, final int replacing)
    {
        for (int i = 0; i < nodes.size(); i++)
        {
            if (i != replacing && nodes.get(i).same(node))
            {
                return new Put(null, Refusal.SAME);
            }
        }
        final List<Node> out = new ArrayList<>(nodes);
        if (replacing < 0)
        {
            if (nodes.size() >= MAX_NODES)
            {
                return new Put(null, Refusal.FULL);
            }
            out.add(node);
        }
        else
        {
            out.set(replacing, node);
        }
        return new Put(Collections.unmodifiableList(out), null);
    }

    /** Deleting the last node while Only my nodes is on asks its own question and turns Only my nodes off. */
    static Deleted delete(final List<Node> nodes, final boolean onlyMine, final int index)
    {
        final boolean last = nodes.size() == 1;
        final List<Node> out = new ArrayList<>(nodes);
        out.remove(index);
        return new Deleted(onlyMine && last ? Question.DELETE_LAST : Question.DELETE,
                           Collections.unmodifiableList(out), onlyMine && !out.isEmpty());
    }

    // ---------------------------------------------------------------------------------------------
    // a pass and what the person sees (rules 56 and 58)
    // ---------------------------------------------------------------------------------------------

    /**
     * What a pass takes of a node: tox_bootstrap always, which sends UDP only while UDP is in effect; a relay unless
     * Direct connections only holds relays back, which it does only while UDP is in effect. Nothing for an IPv6
     * address while Use IPv6 is off, nor for a name through the own proxy.
     */
    static Use useOf(final Kind kind, final boolean udp, final boolean ipv6, final Proxy proxy,
                     final boolean directOnly)
    {
        if (kind == Kind.IPV6 && !ipv6)
        {
            return Use.notUsed(State.IPV6_OFF);
        }
        if (kind == Kind.NAME && proxy == Proxy.OWN)
        {
            return Use.notUsed(State.NAME_THROUGH_PROXY);
        }
        final boolean udpInEffect = udp && proxy == Proxy.NONE;
        return Use.used(udpInEffect, !(directOnly && udpInEffect));
    }

    /**
     * @param connected  its relay is connected in toxcore's relay report
     * @param unanswered the passes in a row that took its relay without its connecting
     */
    static State stateOf(final Use use, final Kind kind, final Lookup lookup, final boolean connected,
                         final int unanswered)
    {
        if (!use.used())
        {
            return use.notUsed;
        }
        if (kind == Kind.NAME && lookup == Lookup.NOT_FOUND)
        {
            return State.NAME_NOT_FOUND;
        }
        if (use.relay && connected)
        {
            return State.CONNECTED;
        }
        if (!use.relay)
        {
            return State.USED_FOR_UDP;
        }
        if (unanswered < 2)
        {
            return State.TRYING;
        }
        return use.udp ? State.USED_FOR_UDP : State.NO_ANSWER;
    }

    static Row rowOf(final int count, final boolean onlyMine)
    {
        if (count == 0)
        {
            return Row.BUILT_IN;
        }
        return onlyMine ? Row.YOURS_ONLY : Row.YOURS_FIRST;
    }

    /** The line of none answering: Only my nodes, offline, and every node silent. */
    static boolean noneAnswers(final boolean onlyMine, final boolean online, final List<State> states)
    {
        if (!onlyMine || online || states.isEmpty())
        {
            return false;
        }
        for (final State s : states)
        {
            if (!s.silent())
            {
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------------------------------------
    // the old keys of the debug builds (rule 61)
    // ---------------------------------------------------------------------------------------------

    /**
     * The list after the old keys: {@code udp} and {@code tcp} are {address, port, key} as stored. One node when both
     * have the same address and key, the UDP port its port and the relay's its TCP port; else a node for each. A part
     * that is no node is dropped, and a full list takes nothing more.
     */
    static List<Node> migrate(final List<Node> nodes, final String[] udp, final String[] tcp)
    {
        final Node udpNode = oldNode(udp);
        final Node tcpNode = oldNode(tcp);
        final List<Node> found = new ArrayList<>();
        if (udpNode != null && tcpNode != null && udpNode.address.equals(tcpNode.address)
            && udpNode.key.equals(tcpNode.key))
        {
            found.add(new Node(udpNode.address, udpNode.kind, udpNode.port, udpNode.key,
                               tcpNode.port == udpNode.port ? 0 : tcpNode.port));
        }
        else
        {
            if (udpNode != null)
            {
                found.add(udpNode);
            }
            if (tcpNode != null)
            {
                found.add(tcpNode);
            }
        }
        List<Node> out = nodes;
        for (final Node n : found)
        {
            final Put put = put(out, n, -1);
            if (put.list != null)
            {
                out = put.list;
            }
        }
        return out;
    }

    private static Node oldNode(final String[] fields)
    {
        if (fields == null || fields.length < 3 || trim(fields[0]).isEmpty())
        {
            return null;
        }
        return nodeOf(fields[0], fields[1], fields[2], "", false).node;
    }

    // ---------------------------------------------------------------------------------------------
    // as kept in the device's preferences (rule 59)
    // ---------------------------------------------------------------------------------------------

    /** The list as the preferences keep it: the nodes of the vectors, {"address","kind","port","key","tcpPort"}. */
    static String toJson(final List<Node> nodes)
    {
        final JsonArray out = new JsonArray();
        for (final Node n : nodes)
        {
            final JsonObject o = new JsonObject();
            o.addProperty("address", n.address);
            o.addProperty("kind", n.kind.code);
            o.addProperty("port", n.port);
            o.addProperty("key", n.key);
            o.addProperty("tcpPort", n.tcpPort);
            out.add(o);
        }
        return out.toString();
    }

    /**
     * The list the preferences keep; each node checked again by rule 53 (a name passes whatever the proxy: rule 56
     * leaves it unused), one that is not a node dropped, 8 at most. Never throws: what cannot be read is no list.
     */
    static List<Node> fromJson(final String json)
    {
        final List<Node> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty())
        {
            return Collections.unmodifiableList(out);
        }
        try
        {
            final JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonArray())
            {
                return Collections.unmodifiableList(out);
            }
            List<Node> list = out;
            for (final JsonElement e : root.getAsJsonArray())
            {
                final Node n = nodeOfJson(e);
                if (n == null)
                {
                    continue;
                }
                final Put put = put(list, n, -1);
                if (put.list != null)
                {
                    list = put.list;
                }
            }
            return list;
        }
        catch (RuntimeException e)
        {
            return Collections.unmodifiableList(out);
        }
    }

    private static Node nodeOfJson(final JsonElement e)
    {
        if (e == null || !e.isJsonObject())
        {
            return null;
        }
        final JsonObject o = e.getAsJsonObject();
        final String address = string(o, "address");
        final String port = string(o, "port");
        final String key = string(o, "key");
        final String tcpPort = string(o, "tcpPort");
        if (address == null || port == null || key == null)
        {
            return null;
        }
        final Typed typed = nodeOf(address, port, key, tcpPort == null || "0".equals(tcpPort) ? "" : tcpPort, false);
        return typed.node;
    }

    private static String string(final JsonObject o, final String name)
    {
        final JsonElement e = o.get(name);
        if (e == null || !e.isJsonPrimitive())
        {
            return null;
        }
        return e.getAsString();
    }
}
