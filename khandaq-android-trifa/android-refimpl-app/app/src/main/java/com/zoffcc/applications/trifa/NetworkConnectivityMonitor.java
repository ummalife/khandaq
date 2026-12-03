package com.zoffcc.applications.trifa;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.RouteInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;

import static com.zoffcc.applications.trifa.HelperGeneric.append_logger_msg;
import static com.zoffcc.applications.trifa.HelperGeneric.sync_have_internet_connectivity;
import static com.zoffcc.applications.trifa.TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
import static com.zoffcc.applications.trifa.ReconnectBackoffCoordinator.Reason.NETWORK_CHANGE;

/**
 * Modern network change detection (WiFi/mobile/VPN/IP changes).
 * Replaces unreliable CONNECTIVITY_ACTION on API 24+.
 */
final class NetworkConnectivityMonitor
{
    private static final String TAG = "trifa.NetMonitor";
    private static final long REBOOTSTRAP_DEBOUNCE_MS = 500L;
    private static final long REBOOTSTRAP_MIN_INTERVAL_MS = 10_000L;

    private static NetworkConnectivityMonitor instance;
    private static ConnectivityManager.NetworkCallback networkCallback;
    /**
     * KHANDAQ (redesign, stage 3b): true from the default network's onLost until a network is the default
     * again. The Air line under your name and the Network screen say "no network" at once then, instead
     * of waiting for Tox's own timeouts (about 25 s) to notice.
     */
    private static volatile boolean defaultNetworkLost = false;

    static boolean defaultNetworkLost()
    {
        return defaultNetworkLost;
    }

    /**
     * KHANDAQ (RU 2026-11): true while the default network has a global IPv6 address and an IPv6 default route.
     * Without a proxy, bootstrap hands toxcore IPv6 addresses only then (TrifaToxService.bootstrap_ip): on a network
     * without IPv6 an add fails before it starts, and costs its relay a pass of the two it has before resting.
     */
    private static volatile boolean globalIpv6 = false;
    /**
     * KHANDAQ (RU 2026-11, docs/NETWORK.md rule 7): true while the default network has IPv6 (globalIpv6) and no IPv4
     * default route: IPv6-only, with NAT64 most likely. Bootstrap then hands toxcore every node's IPv6 address first,
     * hosting nodes' included (BootstrapPlanner.Ip.V6_ONLY), unless a proxy is set (Ip.PROXY, rule 7). 464XLAT's
     * IPv4 route is on a stacked link that getRoutes() leaves out, so a network with it counts as IPv6-only here,
     * which is what the rule means.
     */
    private static volatile boolean ipv6Only = false;

    static boolean globalIpv6()
    {
        return globalIpv6;
    }

    static boolean ipv6Only()
    {
        return ipv6Only;
    }

    /** IPv6 and no IPv4 default route, as ipv6Only() says. */
    static boolean isIpv6Only(final LinkProperties properties)
    {
        if (!hasGlobalIpv6(properties))
        {
            return false;
        }
        for (final RouteInfo r : properties.getRoutes())
        {
            if (r.isDefaultRoute() && r.getDestination().getAddress() instanceof Inet4Address)
            {
                return false;
            }
        }
        return true;
    }

    static boolean hasGlobalIpv6(final LinkProperties properties)
    {
        if (properties == null)
        {
            return false;
        }
        boolean address = false;
        for (final LinkAddress a : properties.getLinkAddresses())
        {
            if (isGlobalIpv6(a.getAddress()))
            {
                address = true;
                break;
            }
        }
        if (!address)
        {
            return false;
        }
        for (final RouteInfo r : properties.getRoutes())
        {
            if (r.isDefaultRoute() && r.getDestination().getAddress() instanceof Inet6Address)
            {
                return true;
            }
        }
        return false;
    }

    /** A global unicast IPv6 address: not loopback, link-local, site-local, multicast or unique local (fc00::/7). */
    static boolean isGlobalIpv6(final InetAddress address)
    {
        if (!(address instanceof Inet6Address) || address.isLoopbackAddress() || address.isLinkLocalAddress()
            || address.isSiteLocalAddress() || address.isAnyLocalAddress() || address.isMulticastAddress())
        {
            return false;
        }
        return (address.getAddress()[0] & 0xfe) != 0xfc;
    }

    private final Handler debounceHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingRebootstrap;
    private long lastNetworkHandle = -1L;
    private boolean lastValidated = false;
    private long lastRebootstrapMs = 0L;

    static void register(final Context context)
    {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N)
        {
            return;
        }
        if (instance != null)
        {
            return;
        }
        instance = new NetworkConnectivityMonitor();
        instance.start(context.getApplicationContext());
    }

    private void start(final Context appContext)
    {
        sync_have_internet_connectivity(appContext);

        final ConnectivityManager cm =
                (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null)
        {
            return;
        }

        networkCallback = new ConnectivityManager.NetworkCallback()
        {
            @Override
            public void onAvailable(final Network network)
            {
                AirNoNetworkBand.networkChanged(true);
                if (defaultNetworkLost)
                {
                    // Tox's own state speaks again: connecting until it finds the network.
                    defaultNetworkLost = false;
                    AirRepository.requestRefresh();
                    // KHANDAQ (UX-1, NET-01): our node may be back: the groups' queues wait for their peers.
                    HelperGroup.observe_own_node();
                }
                final boolean networkChanged = updateNetworkHandle(network);
                handleNetworkEvent(appContext, "available", networkChanged);
            }

            @Override
            public void onLinkPropertiesChanged(final Network network, final LinkProperties properties)
            {
                globalIpv6 = hasGlobalIpv6(properties);
                ipv6Only = isIpv6Only(properties);
            }

            @Override
            public void onLost(final Network network)
            {
                // A default network callback hears onLost only when no other network took its place.
                defaultNetworkLost = true;
                AirNoNetworkBand.networkChanged(false);
                AirRepository.requestRefresh();
                HelperGroup.observe_own_node();
                globalIpv6 = false;
                ipv6Only = false;
                sync_have_internet_connectivity(appContext);
                append_logger_msg(TAG + "::onLost HAVE_INTERNET=" + HAVE_INTERNET_CONNECTIVITY);
                if (!HAVE_INTERNET_CONNECTIVITY)
                {
                    lastNetworkHandle = -1L;
                    lastValidated = false;
                    ConnectionQualityMonitor.get().onInternetLost();
                    NetworkDiagnosticsLog.log("network_lost", "default network lost");
                }
            }

            @Override
            public void onCapabilitiesChanged(final Network network, final NetworkCapabilities caps)
            {
                // fires every few seconds on mobile (signal level changes) — only react
                // to a real network switch or the network becoming validated
                final boolean networkChanged = updateNetworkHandle(network);
                final boolean validated =
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                final boolean becameValidated = validated && !lastValidated;
                lastValidated = validated;
                if (networkChanged || becameValidated)
                {
                    handleNetworkEvent(appContext, "capabilities", true);
                }
            }
        };

        try
        {
            cm.registerDefaultNetworkCallback(networkCallback);
            Log.i(TAG, "registerDefaultNetworkCallback OK");
        }
        catch (Exception e)
        {
            Log.w(TAG, "registerDefaultNetworkCallback failed, fallback to NetworkRequest", e);
            try
            {
                final NetworkRequest request = new NetworkRequest.Builder()
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .build();
                cm.registerNetworkCallback(request, networkCallback);
            }
            catch (Exception e2)
            {
                Log.e(TAG, "registerNetworkCallback failed", e2);
            }
        }

        // KHANDAQ (0.2.57, SPEC-network part 2): a start without any network hears no callback at all, and the
        // "no network" band has to come all the same.
        try
        {
            if (cm.getActiveNetwork() == null)
            {
                AirNoNetworkBand.networkChanged(false);
            }
        }
        catch (Exception e)
        {
            Log.w(TAG, "getActiveNetwork failed", e);
        }
    }

    private boolean updateNetworkHandle(final Network network)
    {
        final long handle = network.getNetworkHandle();
        final boolean changed = (lastNetworkHandle != -1L) && (handle != lastNetworkHandle);
        if (handle != lastNetworkHandle)
        {
            lastValidated = false;
        }
        lastNetworkHandle = handle;
        return changed;
    }

    private void handleNetworkEvent(final Context appContext, final String reason,
                                    final boolean meaningfulChange)
    {
        final boolean wasOnline = HAVE_INTERNET_CONNECTIVITY;
        sync_have_internet_connectivity(appContext);
        append_logger_msg(TAG + "::" + reason + " HAVE_INTERNET=" + HAVE_INTERNET_CONNECTIVITY
                + " was=" + wasOnline + " change=" + meaningfulChange);

        if (!HAVE_INTERNET_CONNECTIVITY)
        {
            return;
        }

        if (!TrifaToxService.is_tox_started || TrifaToxService.orma == null)
        {
            return;
        }

        final boolean cameBackOnline = !wasOnline;
        if (!meaningfulChange && !cameBackOnline)
        {
            return;
        }
        // KHANDAQ (power, task 10, P1): another network, or back online: the tox loop at full speed now.
        PowerSignals.wake(IteratePacer.Wake.NETWORK);

        // tox already connected and same network: skip churn unless enough time passed
        final long now = android.os.SystemClock.elapsedRealtime();
        if (TRIFAGlobals.global_self_connection_status !=
            ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value
            && (now - lastRebootstrapMs) < REBOOTSTRAP_MIN_INTERVAL_MS)
        {
            NetworkDiagnosticsLog.log("rebootstrap_skip",
                    "reason=" + reason + " tox online, too soon");
            return;
        }
        lastRebootstrapMs = now;

        scheduleRebootstrap(reason);
    }

    private void scheduleRebootstrap(final String reason)
    {
        if (pendingRebootstrap != null)
        {
            debounceHandler.removeCallbacks(pendingRebootstrap);
        }
        pendingRebootstrap = new Runnable()
        {
            @Override
            public void run()
            {
                Log.i(TAG, "network rebootstrap (" + reason + ")");
                append_logger_msg(TAG + "::rebootstrap reason=" + reason);
                ReconnectBackoffCoordinator.get().scheduleReconnect(NETWORK_CHANGE, true);
            }
        };
        debounceHandler.postDelayed(pendingRebootstrap, REBOOTSTRAP_DEBOUNCE_MS);
    }
}
