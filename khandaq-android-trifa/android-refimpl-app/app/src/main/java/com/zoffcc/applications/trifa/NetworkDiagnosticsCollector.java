package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.preference.PreferenceManager;

import androidx.annotation.WorkerThread;

import org.khandaq.messenger.BuildConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

import static com.zoffcc.applications.trifa.HelperGeneric.sync_have_internet_connectivity;
import static com.zoffcc.applications.trifa.HelperGeneric.get_network_connections;
import static com.zoffcc.applications.trifa.MainActivity.tox_get_all_tcp_relays;
import static com.zoffcc.applications.trifa.TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_self_connection_status;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_get_connection_status;

/**
 * Collects a snapshot of network / tox state for the diagnostics screen.
 */
final class NetworkDiagnosticsCollector
{
    private NetworkDiagnosticsCollector()
    {
    }

    /**
     * Reads the node through JNI, which may wait for the tox thread a moment, so not on the main thread. One reader at a
     * time: the connections of the last part are collected in lists of the process.
     */
    @WorkerThread
    static synchronized String collect(final Context context)
    {
        sync_have_internet_connectivity(context);

        final StringBuilder sb = new StringBuilder();
        sb.append("HAVE_INTERNET=").append(HAVE_INTERNET_CONNECTIVITY).append('\n');
        sb.append("global_self_connection_status=").append(global_self_connection_status).append('\n');

        try
        {
            sb.append("tox_self_connection_status=").append(tox_self_get_connection_status()).append('\n');
        }
        catch (Exception e)
        {
            sb.append("tox_self_connection_status=error:").append(e.getMessage()).append('\n');
        }

        sb.append("reconnect_attempt=").append(ReconnectBackoffCoordinator.get().getAttempt()).append('\n');
        sb.append("connection_quality=").append(ConnectionQualityMonitor.get().getLabel()).append('\n');
        sb.append("estimated_rtt_ms=").append(ConnectionQualityMonitor.get().getEstimatedRttMs()).append('\n');
        sb.append(PowerSignals.describe()).append('\n'); // KHANDAQ (power, task 10, P1)

        try
        {
            // KHANDAQ (task 45, docs/NETWORK.md rule 59): toxcore's lists name every node by its address; the person's
            // own are said as "custom" in the log, on the screen and in the file it shares.
            final List<String> own = TrifaToxService.own_node_addresses();
            sb.append("\n--- TCP relays ---\n").append(OwnBootstrapPass.redact(tox_get_all_tcp_relays(), own))
              .append('\n');
            sb.append("\n--- UDP ---\n")
              .append(OwnBootstrapPass.redact(MainActivity.tox_get_all_udp_connections(), own)).append('\n');
            sb.append("\n--- legacy ---\n").append(OwnBootstrapPass.redact(get_network_connections(), own))
              .append('\n');
        }
        catch (Exception e)
        {
            sb.append("native_dump_error=").append(e.getMessage()).append('\n');
        }

        return sb.toString();
    }

    /**
     * KHANDAQ (RU 2026-11, C10): the text of "Copy diagnostics" on the Network screen (NetworkDiagnosticsReport).
     * Reads the node through JNI, which may wait for the tox thread a moment, so not on the main thread.
     */
    static String report(final Context context)
    {
        final NetworkDiagnosticsReport.Snapshot s = new NetworkDiagnosticsReport.Snapshot();
        s.nowWallMs = System.currentTimeMillis();
        s.app = BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")";
        s.android = Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")";
        s.device = Build.MANUFACTURER + " " + Build.MODEL;
        s.toxcore = nativeText(() -> MainActivity.tox_version_major() + "." + MainActivity.tox_version_minor() + "."
                                     + MainActivity.tox_version_patch());
        s.jni = nativeText(MainActivity::jnictoxcore_version);
        s.sodium = nativeText(MainActivity::libsodium_version);
        s.uptimeMs = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime();

        s.selfConnection = global_self_connection_status;
        s.sinceWallMs = (s.selfConnection != 0) ? TRIFAGlobals.global_self_last_went_online_timestamp
                                                : NetworkDiagnosticsReport.wentOfflineWallMs();
        s.internet = sync_have_internet_connectivity(context);
        s.defaultNetworkLost = NetworkConnectivityMonitor.defaultNetworkLost();
        transport(context, s);
        s.ipv6 = NetworkConnectivityMonitor.globalIpv6();
        s.ipv6Only = NetworkConnectivityMonitor.ipv6Only();
        // C7: asked now, off the main thread as all of this report is.
        final SocksProxy proxy = SocksProxy.inUse();
        final SocksProxy.Fault held = NetworkHold.fault();
        s.proxy = held != null ? NetworkDiagnosticsReport.heldProxy(held)
                               : NetworkDiagnosticsReport.proxy(proxy, proxy == null ? null
                                                                      : proxy.probe(SocksProxy.PROBE_TIMEOUT_MS));
        s.restricted = RestrictedNetworkMode.MODE.summary(SystemClock.elapsedRealtime());
        try
        {
            final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(context);
            s.ownNodes = OwnBootstrapNodesStore.nodes(settings).size();
            s.onlyMine = OwnBootstrapNodesStore.onlyMine(settings);
        }
        catch (RuntimeException e)
        {
            s.ownNodes = 0;
            s.onlyMine = false;
        }
        s.reconnectAttempt = ReconnectBackoffCoordinator.get().getAttempt();

        s.relays = NetworkDiagnosticsReport.relays(nativeText(MainActivity::tox_get_all_tcp_relays),
                                                   TrifaToxService.last_bootstrap_nodes);
        s.passes = NetworkDiagnosticsReport.recentPasses();
        // KHANDAQ (Android NET-09, docs/NETWORK.md rule 66).
        s.pauses = TrifaToxService.pause_meter.pauses(SystemClock.elapsedRealtime());
        return NetworkDiagnosticsReport.format(s, TimeZone.getDefault());
    }

    /** The default network's transports ("wifi", "vpn+cellular") and whether the system validated it. */
    private static void transport(final Context context, final NetworkDiagnosticsReport.Snapshot s)
    {
        try
        {
            final ConnectivityManager cm =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            final Network network = (cm == null) ? null : cm.getActiveNetwork();
            final NetworkCapabilities caps = (network == null) ? null : cm.getNetworkCapabilities(network);
            if (caps == null)
            {
                s.transport = "none";
                return;
            }
            final List<String> names = new ArrayList<>();
            final int[] transports = {NetworkCapabilities.TRANSPORT_VPN, NetworkCapabilities.TRANSPORT_WIFI,
                                      NetworkCapabilities.TRANSPORT_CELLULAR, NetworkCapabilities.TRANSPORT_ETHERNET,
                                      NetworkCapabilities.TRANSPORT_BLUETOOTH};
            final String[] words = {"vpn", "wifi", "cellular", "ethernet", "bluetooth"};
            for (int i = 0; i < transports.length; i++)
            {
                if (caps.hasTransport(transports[i]))
                {
                    names.add(words[i]);
                }
            }
            s.transport = names.isEmpty() ? "other" : String.join("+", names);
            s.validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        }
        catch (Exception e)
        {
            s.transport = "unknown";
        }
    }

    private interface NativeText
    {
        Object read();
    }

    /** What a library says, or why it said nothing: the natives are missing in a test, toxcore may not run yet. */
    private static String nativeText(final NativeText read)
    {
        try
        {
            final Object value = read.read();
            return (value == null) ? "" : value.toString();
        }
        catch (Throwable t)
        {
            return "unavailable";
        }
    }
}
