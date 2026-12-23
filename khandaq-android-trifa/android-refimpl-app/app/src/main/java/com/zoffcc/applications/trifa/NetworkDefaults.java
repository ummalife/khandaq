package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

/**
 * KHANDAQ (task 19C, NET-06): Settings > Network > Restore default network settings, as on iOS and the desktop. The
 * network settings a person can change on Android go back to the values of a new profile (res/xml/pref_general.xml):
 * Use UDP, Use IPv6, Find contacts on the local network, Tor, their own proxy with its address, and Direct connections
 * only. Like each of them, they take effect the next time Khandaq starts, when the network is set up.
 *
 * <p>KHANDAQ (NET-03, NET-04, batch 0.2.112): the three switches of the desktop's Network page, read by the native
 * layer as the core starts (create_tox in jni-c-toxcore.c) by the desktop's rules (toxoptions.cpp): UDP never through
 * a proxy, which carries TCP alone; the local network only with UDP. Direct connections only, Android's own, needs UDP
 * too: with neither UDP nor relays Tox would reach nothing.
 */
final class NetworkDefaults
{
    static final String UDP = "udp_enabled";
    static final String IPV6 = "ipv6_enabled";
    static final String LAN = "local_discovery_enabled";
    static final String TOR = "orbot_enabled";
    static final String DIRECT_ONLY = "force_udp_only";
    /** The port of a SOCKS5 proxy a new profile offers. */
    static final String OWN_PROXY_PORT = "1080";
    /**
     * Set once this install's UDP and local network switches were put on (batch 0.2.112). Until then nothing read
     * them: the library ran with UDP and the local network whenever no proxy was on, while the stored switches said off
     * (UDP written off by the migration khandaq_ngc_udp_tcp_v3, the local network by the default the hidden row stored).
     * On, they keep what Khandaq did; off, every phone would have lost UDP, which joining a public group needs.
     */
    static final String SWITCHES_TAKEN_KEY = "khandaq_net_switches_v4";

    private NetworkDefaults()
    {
    }

    /**
     * Writes the values of a new profile into {@code editor}; the caller applies it. KHANDAQ (task 45, docs/NETWORK.md
     * rule 54): Only my nodes goes off too, and the person's own nodes stay.
     */
    static SharedPreferences.Editor restore(final SharedPreferences.Editor editor)
    {
        return OwnBootstrapNodesStore.restore(editor.putBoolean(UDP, true)
                                                    .putBoolean(IPV6, true)
                                                    .putBoolean(LAN, true)
                                                    .putBoolean(TOR, false)
                                                    .putBoolean(DIRECT_ONLY, false)
                                                    .putBoolean(SocksProxy.PREF_OWN_ENABLED, false)
                                                    .putString(SocksProxy.PREF_OWN_HOST, "")
                                                    .putString(SocksProxy.PREF_OWN_PORT, OWN_PROXY_PORT));
    }

    /**
     * Puts the UDP and local network switches on once for this install ({@link #SWITCHES_TAKEN_KEY}), before they are
     * read; true when it did so now. A choice made after it stays.
     */
    static boolean takeSwitchesOnce(final SharedPreferences settings)
    {
        if (settings.getBoolean(SWITCHES_TAKEN_KEY, false))
        {
            return false;
        }
        settings.edit().putBoolean(UDP, true).putBoolean(LAN, true).putBoolean(SWITCHES_TAKEN_KEY, true).apply();
        return true;
    }

    /** UDP as the core takes it: on, and no proxy (Orbot's or the person's own). */
    static boolean udp(final boolean udpSwitch, final boolean throughProxy)
    {
        return udpSwitch && !throughProxy;
    }

    /** The local network as the core takes it: on, with UDP in effect ({@link #udp}). */
    static boolean lan(final boolean lanSwitch, final boolean udp)
    {
        return lanSwitch && udp;
    }

    /** Direct connections only in effect: on, with UDP in effect ({@link #udp}). */
    static boolean directOnly(final boolean directSwitch, final boolean udp)
    {
        return directSwitch && udp;
    }
}
