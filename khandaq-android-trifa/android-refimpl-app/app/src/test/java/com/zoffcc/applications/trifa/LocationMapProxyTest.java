package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.net.InetSocketAddress;
import java.net.Proxy;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;
import okhttp3.OkHttpClient;

import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.bare;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.body;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.source;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (NET-02, docs/NETWORK.md rule 49; found 14.12.2026): the map of a shared location fetched its tiles from
 * tile.openstreetmap.org with a client of its own that knew of no proxy, so with Orbot or the user's own proxy on, the
 * tile server still saw the phone's address and the place on the map. The tiles now go as the wakes go.
 */
@RunWith(RobolectricTestRunner.class)
public class LocationMapProxyTest
{
    @After
    public void asBefore()
    {
        MainActivity.PREF__own_proxy = null;
        MainActivity.PREF__own_proxy_fault = null;
        MainActivity.PREF__orbot_enabled = false;
        NetworkHold.begin(null, 0, TRIFAGlobals.ORBOT_PROXY_HOST, TRIFAGlobals.ORBOT_PROXY_PORT, 1, 1);
    }

    @Test
    public void the_tiles_go_through_the_users_own_proxy()
    {
        MainActivity.PREF__own_proxy = SocksProxy.own(true, "127.0.0.1", "10808");
        final OkHttpClient client = LocationMapSnapshot.client();
        assertNotNull(client);
        final Proxy proxy = client.proxy();
        assertNotNull("never past the proxy", proxy);
        assertEquals(Proxy.Type.SOCKS, proxy.type());
        assertEquals(new InetSocketAddress("127.0.0.1", 10808), proxy.address());
    }

    @Test
    public void the_tiles_go_through_orbot_while_tox_does()
    {
        MainActivity.PREF__orbot_enabled = true;
        final Proxy proxy = LocationMapSnapshot.client().proxy();
        assertNotNull(proxy);
        assertEquals(Proxy.Type.SOCKS, proxy.type());
        assertEquals(new InetSocketAddress(TRIFAGlobals.ORBOT_PROXY_HOST, (int) TRIFAGlobals.ORBOT_PROXY_PORT),
                     proxy.address());
    }

    /** SocksProxy.load, at the start of every process and of Tox (PushRoutesWiringTest): what the tiles then take. */
    @Test
    public void the_proxy_is_what_the_settings_say_one_at_a_time_and_never_another_in_its_place()
    {
        final SharedPreferences settings =
                PreferenceManager.getDefaultSharedPreferences(ApplicationProvider.getApplicationContext());
        settings.edit().putBoolean("orbot_enabled", true).commit();
        SocksProxy.load(settings);
        assertEquals(new InetSocketAddress(TRIFAGlobals.ORBOT_PROXY_HOST, (int) TRIFAGlobals.ORBOT_PROXY_PORT),
                     LocationMapSnapshot.client().proxy().address());

        settings.edit().putBoolean("own_proxy_enabled", true).putString("own_proxy_host", "127.0.0.1")
                .putString("own_proxy_port", "10808").commit();
        SocksProxy.load(settings);
        assertFalse("the own one, whatever Orbot's switch says", MainActivity.PREF__orbot_enabled);
        assertEquals(new InetSocketAddress("127.0.0.1", 10808), LocationMapSnapshot.client().proxy().address());
        settings.edit().remove("own_proxy_port").commit();
        SocksProxy.load(settings);
        assertEquals(new InetSocketAddress("127.0.0.1", 1080), LocationMapSnapshot.client().proxy().address());

        // It cannot be used: nothing goes out, and Orbot is not used in its place.
        settings.edit().putString("own_proxy_host", "").commit();
        SocksProxy.load(settings);
        assertEquals(SocksProxy.Fault.ADDRESS, MainActivity.PREF__own_proxy_fault);
        assertNull(MainActivity.PREF__own_proxy);
        assertFalse(MainActivity.PREF__orbot_enabled);
        assertNull(LocationMapSnapshot.client());

        settings.edit().putBoolean("own_proxy_enabled", false).putBoolean("orbot_enabled", false).commit();
        SocksProxy.load(settings);
        assertNull(LocationMapSnapshot.client().proxy());
    }

    @Test
    public void without_a_proxy_as_before_and_held_not_at_all() throws Exception
    {
        assertNull("as the system routes, as before", LocationMapSnapshot.client().proxy());
        MainActivity.PREF__own_proxy_fault = SocksProxy.Fault.ADDRESS;
        assertNull("held: no tile at all", LocationMapSnapshot.client());
        MainActivity.PREF__own_proxy_fault = null;
        NetworkHold.begin(SocksProxy.Fault.PORT, 0, "127.0.0.1", 9050L, 1, 1);
        assertNull(LocationMapSnapshot.client());
        // The one fetch of a tile uses that client, never one of its own.
        final String map = bare(AntispamOnRequestTest.code(source("LocationMapSnapshot.java")));
        assertTrue(body(map, "privatestaticBitmaprender(doublelatitude,doublelongitude)").startsWith(
                "{finalOkHttpClientclient=client();if(client==null){returnnull;}"));
        assertTrue(map.contains("try(Responseresponse=client.newCall(request).execute())"));
        assertEquals(1, map.split("\\.newCall\\(", -1).length - 1);
    }
}
