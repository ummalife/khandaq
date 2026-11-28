package com.zoffcc.applications.trifa;

import android.net.IpPrefix;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.RouteInfo;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.net.InetAddress;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (RU 2026-11, docs/NETWORK.md rule 7): a network with IPv6 and no IPv4 default route is IPv6-only, and a
 * pass then gives every node's IPv6 address first (BootstrapPlanner.Ip.V6_ONLY). 464XLAT's IPv4 sits on a stacked
 * link, so such a network stays IPv6-only. The framework fills LinkProperties through methods hidden from apps, hence
 * the reflection.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class NetworkConnectivityMonitorIpv6OnlyTest
{
    @Test
    public void ipv6_without_an_ipv4_default_route_is_ipv6_only_and_464xlat_keeps_it_so() throws Exception
    {
        final LinkProperties dual = link("wlan0", "2001:db8:1::10/64", "192.168.1.20/24");
        route(dual, "::/0", "fe80::1");
        route(dual, "0.0.0.0/0", "192.168.1.1");
        assertTrue(NetworkConnectivityMonitor.hasGlobalIpv6(dual));
        assertFalse(NetworkConnectivityMonitor.isIpv6Only(dual));

        final LinkProperties only = link("rmnet0", "2001:db8:2::10/64");
        route(only, "::/0", "fe80::1");
        assertTrue(NetworkConnectivityMonitor.isIpv6Only(only));

        // clatd's address and its IPv4 default route are on a stacked link, which getRoutes() leaves out.
        final LinkProperties clat = link("v4-rmnet0", "192.0.0.4/32");
        route(clat, "0.0.0.0/0", null);
        assertTrue((Boolean) LinkProperties.class.getMethod("addStackedLink", LinkProperties.class)
                                                 .invoke(only, clat));
        assertTrue(NetworkConnectivityMonitor.isIpv6Only(only));

        final LinkProperties v4 = link("wlan0", "192.168.1.20/24");
        route(v4, "0.0.0.0/0", "192.168.1.1");
        assertFalse(NetworkConnectivityMonitor.isIpv6Only(v4));

        // A global address without an IPv6 default route gives bootstrap no IPv6, so no IPv6-only either.
        final LinkProperties unrouted = link("wlan0", "2001:db8:3::10/64");
        assertFalse(NetworkConnectivityMonitor.isIpv6Only(unrouted));
        route(unrouted, "0.0.0.0/0", "192.168.1.1");
        assertFalse(NetworkConnectivityMonitor.isIpv6Only(unrouted));
        assertFalse(NetworkConnectivityMonitor.isIpv6Only(null));
    }

    private static LinkProperties link(final String iface, final String... addresses) throws Exception
    {
        final LinkProperties properties = new LinkProperties();
        properties.setInterfaceName(iface);
        for (final String address : addresses)
        {
            LinkProperties.class.getMethod("addLinkAddress", LinkAddress.class)
                                .invoke(properties, LinkAddress.class.getConstructor(String.class)
                                                                     .newInstance(address));
        }
        return properties;
    }

    private static void route(final LinkProperties properties, final String destination, final String gateway)
            throws Exception
    {
        final String[] parts = destination.split("/");
        final IpPrefix prefix = new IpPrefix(InetAddress.getByName(parts[0]), Integer.parseInt(parts[1]));
        properties.addRoute(RouteInfo.class.getConstructor(IpPrefix.class, InetAddress.class, String.class)
                                           .newInstance(prefix, gateway == null ? null
                                                                                : InetAddress.getByName(gateway),
                                                        properties.getInterfaceName()));
    }
}
