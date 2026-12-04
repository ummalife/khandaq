package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

/**
 * KHANDAQ (task 19C, NET-06): Settings > Network > Restore default network settings, as on iOS and the desktop. The
 * network settings a person can change on Android go back to the values of a new profile (res/xml/pref_general.xml):
 * Tor, their own proxy with its address, and Direct connections only. Like each of them, they take effect the next
 * time Khandaq starts, when the network is set up.
 */
final class NetworkDefaults
{
    static final String TOR = "orbot_enabled";
    static final String DIRECT_ONLY = "force_udp_only";
    /** The port of a SOCKS5 proxy a new profile offers. */
    static final String OWN_PROXY_PORT = "1080";

    private NetworkDefaults()
    {
    }

    /** Writes the values of a new profile into {@code editor}; the caller applies it. */
    static SharedPreferences.Editor restore(final SharedPreferences.Editor editor)
    {
        return editor.putBoolean(TOR, false)
                     .putBoolean(DIRECT_ONLY, false)
                     .putBoolean(SocksProxy.PREF_OWN_ENABLED, false)
                     .putString(SocksProxy.PREF_OWN_HOST, "")
                     .putString(SocksProxy.PREF_OWN_PORT, OWN_PROXY_PORT);
    }
}
