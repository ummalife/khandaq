package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (NET-02, docs/NETWORK.md "A proxy that cannot be used", rules 47 to 52): the user's own proxy is switched
 * on, but its stored address or port cannot carry a connection. The person switched it on to hide the phone's address,
 * so the network is held: toxcore is made (contacts, history and settings stay readable), but with no proxy, no UDP,
 * no local network and no hole punching, its loop does not turn (TrifaToxService.iterate) and no bootstrap pass runs
 * (TrifaToxService.bootstrap_pass); nothing of the app goes out over HTTP either (KhandaqPushCapability.relayHeld).
 * Never a direct connection, and never Orbot in its place. Before, Tox started without a proxy: Orbot when its switch
 * was on, else direct, UDP as set. It ends as any change of the proxy does: at the next start of Tox.
 */
final class NetworkHold
{
    /** The fault this run of Tox started with, or null: its network runs. Set as Tox is made (begin). */
    private static volatile SocksProxy.Fault fault = null;

    private NetworkHold()
    {
    }

    /** This run of Tox holds its network. */
    static boolean held()
    {
        return fault != null;
    }

    /** The field at fault of this run, or null. */
    @Nullable
    static SocksProxy.Fault fault()
    {
        return fault;
    }

    /** What create_tox is given for this start of Tox. */
    static final class Start
    {
        /** create_tox's proxy flag: 1 through a SOCKS5 proxy (the user's own or Orbot's). */
        final int proxy;
        final String host;
        final long port;
        final int udp;
        final int lan;

        Start(final int proxy, final String host, final long port, final int udp, final int lan)
        {
            this.proxy = proxy;
            this.host = host;
            this.port = port;
            this.udp = udp;
            this.lan = lan;
        }
    }

    /**
     * Rule 48 for create_tox: held, no proxy, no UDP and no local network (hole punching follows UDP there), whatever
     * the switches say and whichever proxy was found; else as asked.
     */
    static Start start(@Nullable final SocksProxy.Fault held, final int proxy, final String host, final long port,
                       final int udp, final int lan)
    {
        if (held != null)
        {
            return new Start(0, host, port, 0, 0);
        }
        return new Start(proxy, host, port, udp, lan);
    }

    /** Called as Tox is made: the fault of the settings it is made with becomes this run's, and is said once. */
    static Start begin(@Nullable final SocksProxy.Fault held, final int proxy, final String host, final long port,
                       final int udp, final int lan)
    {
        fault = held;
        if (held != null)
        {
            // The log for support, and the system's (NetworkDiagnosticsLog writes both).
            NetworkDiagnosticsLog.log("network", logLine(held));
        }
        return start(held, proxy, host, port, udp, lan);
    }

    /** Rule 51: the type and the field, never the address or the port. Android's own proxy is SOCKS5 alone. */
    static String logLine(final SocksProxy.Fault held)
    {
        return "network held: the SOCKS5 proxy cannot be used (" + (held == SocksProxy.Fault.PORT ? "port" : "address")
               + ")";
    }
}
