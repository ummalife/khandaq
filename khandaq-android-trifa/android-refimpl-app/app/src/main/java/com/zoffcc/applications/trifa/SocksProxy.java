package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

import com.google.common.net.InetAddresses;

import org.khandaq.messenger.R;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;

/**
 * KHANDAQ (RU 2026-11, C7): a SOCKS5 proxy Tox talks through: Orbot's, or the user's own, such as the local SOCKS
 * port of v2rayNG, NekoBox, Hiddify or Clash, or an `ssh -D` tunnel. Both are read when the process starts and again
 * when Tox does (load, into MainActivity.PREF__orbot_enabled and PREF__own_proxy) and hold until it starts again:
 * <ul>
 * <li>The native init gets the proxy's address with the proxy flag, which also turns UDP, LAN discovery and hole
 * punching off (create_tox), so the node connects by TCP relays only.</li>
 * <li>Wakes and push registrations go through it (KhandaqPushCapability.relayProxy()).</li>
 * <li>With the user's own proxy no name is looked up on this phone: its address is an IP literal, a node given by
 * name is not looked up (TrifaToxService.bootstrap_lookup), and HTTP through a SOCKS proxy hands the name of the
 * host to the proxy.</li>
 * </ul>
 * The settings keep one of the two on; were both, the user's own would be used.
 */
final class SocksProxy
{
    static final String PREF_OWN_ENABLED = "own_proxy_enabled";
    static final String PREF_OWN_HOST = "own_proxy_host";
    static final String PREF_OWN_PORT = "own_proxy_port";
    /**
     * KHANDAQ (parity X-2, docs/PARITY-settings.md "The proxy"): Proxy type. SOCKS5 alone on Android until its native
     * library takes HTTP: create_tox sets SOCKS5 whenever a proxy is on, so nothing reads it yet.
     */
    static final String PREF_OWN_TYPE = "own_proxy_type";
    static final String TYPE_SOCKS5 = "socks5";
    static final String DEFAULT_OWN_PORT = "1080";
    /** How long a probe waits for the proxy to take the connection, and as long again for its answer. */
    static final int PROBE_TIMEOUT_MS = 3000;

    /** What the proxy says to the greeting toxcore opens with: SOCKS5, no authentication. */
    enum Answer
    {
        /** It takes us. */
        OK,
        /** Nothing answers at its address: not running, or not reachable. */
        NONE,
        /** Something answers, but not as a SOCKS5 proxy without a password, the only kind toxcore speaks. */
        UNUSABLE
    }

    /** Why the switch of the user's own proxy does not turn on now. */
    enum Refusal
    {
        /** Tor (Orbot) is on: one proxy at a time. */
        TOR_ON,
        /** "Direct connections only" is on, and a proxy carries relay connections only. */
        DIRECT_ONLY,
        /** No IP address to reach the proxy at. */
        NO_ADDRESS,
        /** No port from 1 to 65535. */
        NO_PORT
    }

    /** An IP literal, in the form toxcore prints: "127.0.0.1", "::1". */
    final String host;
    final int port;
    /** The user's own, not Orbot's. */
    final boolean own;

    private SocksProxy(final String host, final int port, final boolean own)
    {
        this.host = host;
        this.port = port;
        this.own = own;
    }

    /**
     * KHANDAQ (NET-02, docs/NETWORK.md rule 47): the field that makes the user's own proxy, switched on, unusable.
     * Then the network is held (rule 48, NetworkHold): never a direct connection, and never Orbot in its place.
     */
    enum Fault
    {
        /** Not an IP literal a proxy can be at: empty, a name, the unspecified or a multicast address. */
        ADDRESS,
        /** Not a port from 1 to 65535. */
        PORT
    }

    /** Rule 47 for the user's own proxy: null while it is off or can be used; the address first, as refusalToTurnOn. */
    static Fault fault(final boolean enabled, final String host, final String port)
    {
        if (!enabled)
        {
            return null;
        }
        if (host(host) == null)
        {
            return Fault.ADDRESS;
        }
        return port(port) < 0 ? Fault.PORT : null;
    }

    /**
     * KHANDAQ (NET-02, docs/NETWORK.md rule 50): the line under the address field: while the switch is on and the
     * address stored cannot be used, the words the field gives when such a value is typed; else its own line.
     */
    static int hostLine(final boolean enabled, final String host)
    {
        if (!enabled || host(host) != null)
        {
            return R.string.air_pref_own_proxy_host_summary;
        }
        return (host == null || host.trim().isEmpty()) ? R.string.air_pref_own_proxy_needs_address
                                                       : R.string.air_pref_own_proxy_bad_host;
    }

    /** NET-02, rule 50: the line under the port field, as hostLine. */
    static int portLine(final boolean enabled, final String port)
    {
        return (enabled && port(port) < 0) ? R.string.air_pref_own_proxy_bad_port
                                           : R.string.air_pref_own_proxy_port_summary;
    }

    /**
     * NET-02, rule 50: the line under the state of a node that holds its network: what the fields lack now, the
     * address first, or, once they are right (or the proxy is off), that the next start takes them.
     */
    static int heldLine(final boolean enabled, final String host, final String port)
    {
        final Fault now = fault(enabled, host, port);
        if (now == Fault.ADDRESS)
        {
            return hostLine(true, host);
        }
        return now == Fault.PORT ? R.string.air_pref_own_proxy_bad_port : R.string.air_pref_network_next_start;
    }

    /**
     * KHANDAQ (SEC-05, NET-02): the proxy of the settings, into the fields the requests of the app take it from. At
     * the start of every process, before anything can send one (MainApplication.onCreate): a new push token asks the
     * relay as soon as the database is open, before MainActivity comes to its settings, and a check for updates follows
     * any screen of ours, one the system brought back without MainActivity too. Both went past Orbot while the fields
     * were still empty. And again as Tox starts (MainActivity), for a change since then.
     *
     * <p>One proxy at a time: with the user's own, Orbot is neither waited for nor used, whatever its switch says; nor
     * in its place while the own one is on but cannot be used, which holds the network (docs/NETWORK.md rule 48).
     */
    static void load(final SharedPreferences settings)
    {
        final boolean ownEnabled = settings.getBoolean(PREF_OWN_ENABLED, false);
        final String ownHost = settings.getString(PREF_OWN_HOST, "");
        final String ownPort = settings.getString(PREF_OWN_PORT, DEFAULT_OWN_PORT);
        MainActivity.PREF__own_proxy = own(ownEnabled, ownHost, ownPort);
        MainActivity.PREF__own_proxy_fault = fault(ownEnabled, ownHost, ownPort);
        MainActivity.PREF__orbot_enabled = settings.getBoolean(NetworkDefaults.TOR, false)
                                           && (MainActivity.PREF__own_proxy == null)
                                           && (MainActivity.PREF__own_proxy_fault == null);
    }

    /** The user's own proxy as the settings give it, or null: switched off, or without a usable address and port. */
    static SocksProxy own(final boolean enabled, final String host, final String port)
    {
        if (!enabled)
        {
            return null;
        }
        final String h = host(host);
        final int p = port(port);
        return (h == null || p < 0) ? null : new SocksProxy(h, p, true);
    }

    /** Orbot's SOCKS port, as the init has always passed it. */
    static SocksProxy orbot()
    {
        return new SocksProxy(TRIFAGlobals.ORBOT_PROXY_HOST, (int) TRIFAGlobals.ORBOT_PROXY_PORT, false);
    }

    /** The proxy this run of Tox talks through, or null for none. */
    static SocksProxy inUse()
    {
        final SocksProxy own = MainActivity.PREF__own_proxy;
        if (own != null)
        {
            return own;
        }
        return MainActivity.PREF__orbot_enabled ? orbot() : null;
    }

    /** For the switch of the user's own proxy: why it cannot turn on with these settings, or null when it can. */
    static Refusal refusalToTurnOn(final boolean torOn, final boolean directOnly, final String host, final String port)
    {
        if (torOn)
        {
            return Refusal.TOR_ON;
        }
        if (directOnly)
        {
            return Refusal.DIRECT_ONLY;
        }
        if (host(host) == null)
        {
            return Refusal.NO_ADDRESS;
        }
        return port(port) < 0 ? Refusal.NO_PORT : null;
    }

    /**
     * The address an entry gives, as an IP literal ("[::1]" is "::1"), or null for anything else: a name too, which
     * would have to be looked up here, past the proxy. An address no proxy can be at (0.0.0.0, multicast) is none.
     */
    static String host(final String text)
    {
        if (text == null)
        {
            return null;
        }
        String h = text.trim();
        if (h.length() > 2 && h.startsWith("[") && h.endsWith("]"))
        {
            h = h.substring(1, h.length() - 1);
        }
        if (h.indexOf('%') >= 0 || !InetAddresses.isInetAddress(h))
        {
            return null;
        }
        final InetAddress a = InetAddresses.forString(h);
        if (a.isAnyLocalAddress() || a.isMulticastAddress())
        {
            return null;
        }
        return InetAddresses.toAddrString(a);
    }

    /**
     * The port an entry gives, 1 to 65535, or -1. Digits of any script count: a number field takes the digits of the
     * phone's language, such as the Arabic-Indic ones.
     */
    static int port(final String text)
    {
        if (text == null)
        {
            return -1;
        }
        final String t = text.trim();
        if (t.isEmpty() || t.length() > 5)
        {
            return -1;
        }
        int p = 0;
        for (int i = 0; i < t.length(); i++)
        {
            final int digit = Character.digit(t.charAt(i), 10);
            if (digit < 0)
            {
                return -1;
            }
            p = p * 10 + digit;
        }
        return (p >= 1 && p <= 65535) ? p : -1;
    }

    /** Parsed from the literal, never looked up. */
    private InetSocketAddress socketAddress()
    {
        return new InetSocketAddress(InetAddresses.forString(host), port);
    }

    /** On this phone: a VPN app's local port, as a rule. */
    boolean loopback()
    {
        return InetAddresses.forString(host).isLoopbackAddress();
    }

    /** For HTTP through it: its address is a literal, so nothing is looked up, and a request names its host to it. */
    Proxy javaProxy()
    {
        return new Proxy(Proxy.Type.SOCKS, socketAddress());
    }

    /**
     * The greeting toxcore opens with (version 5, one method: no authentication), and what comes back. Waits up to
     * {@code timeoutMs} to connect and as long again for the answer, so never on the main thread.
     */
    Answer probe(final int timeoutMs)
    {
        try (Socket socket = new Socket())
        {
            try
            {
                socket.connect(socketAddress(), timeoutMs);
            }
            catch (IOException e)
            {
                return Answer.NONE;
            }
            // Connected: from here on, whatever goes wrong is a port that does not speak SOCKS5 to us.
            socket.setSoTimeout(timeoutMs);
            final OutputStream out = socket.getOutputStream();
            out.write(new byte[]{5, 1, 0});
            out.flush();
            final InputStream in = socket.getInputStream();
            final int version = in.read();
            final int method = in.read();
            return (version == 5 && method == 0) ? Answer.OK : Answer.UNUSABLE;
        }
        catch (IOException e)
        {
            return Answer.UNUSABLE;
        }
    }
}
