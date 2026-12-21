package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (NET-03, NET-04, batch 0.2.112): Use UDP, Use IPv6 and Find contacts on the local network, stored by Settings
 * and taken by the native layer as the core starts, by the desktop's rules (toxoptions.cpp): UDP never through a proxy,
 * the local network only with UDP; Direct connections only needs UDP too. The switches were stored off and read by
 * nothing; they are put on once, as the library ran.
 */
public class NetworkSwitchesTest
{
    @Test
    public void udp_goes_only_without_a_proxy_and_the_local_network_and_direct_only_only_with_udp()
    {
        assertTrue(NetworkDefaults.udp(true, false));
        assertFalse(NetworkDefaults.udp(true, true));
        assertFalse(NetworkDefaults.udp(false, false));
        assertFalse(NetworkDefaults.udp(false, true));
        assertTrue(NetworkDefaults.lan(true, true));
        assertFalse(NetworkDefaults.lan(true, false));
        assertFalse(NetworkDefaults.lan(false, true));
        assertTrue(NetworkDefaults.directOnly(true, true));
        assertFalse(NetworkDefaults.directOnly(true, false));
        assertFalse(NetworkDefaults.directOnly(false, true));
    }

    @Test
    public void the_switches_go_on_once_and_a_later_choice_stays()
    {
        final MemoryPreferences settings = new MemoryPreferences();
        // What an install of 0.2.111 holds: UDP written off by the migration v3, the local network by the hidden row.
        settings.values.put(NetworkDefaults.UDP, false);
        settings.values.put(NetworkDefaults.LAN, false);
        settings.values.put("khandaq_ngc_udp_tcp_v3", true);
        assertTrue(NetworkDefaults.takeSwitchesOnce(settings));
        assertEquals(Boolean.TRUE, settings.values.get(NetworkDefaults.UDP));
        assertEquals(Boolean.TRUE, settings.values.get(NetworkDefaults.LAN));
        assertEquals(Boolean.TRUE, settings.values.get(NetworkDefaults.SWITCHES_TAKEN_KEY));
        assertFalse("IPv6 is a new key, on by its default", settings.values.containsKey(NetworkDefaults.IPV6));
        assertEquals(1, settings.commits);

        settings.values.put(NetworkDefaults.UDP, false);
        settings.values.put(NetworkDefaults.LAN, false);
        assertFalse(NetworkDefaults.takeSwitchesOnce(settings));
        assertEquals(Boolean.FALSE, settings.values.get(NetworkDefaults.UDP));
        assertEquals(Boolean.FALSE, settings.values.get(NetworkDefaults.LAN));
        assertEquals(1, settings.commits);

        final MemoryPreferences fresh = new MemoryPreferences();
        assertTrue(NetworkDefaults.takeSwitchesOnce(fresh));
        assertEquals(Boolean.TRUE, fresh.values.get(NetworkDefaults.UDP));
        assertEquals(Boolean.TRUE, fresh.values.get(NetworkDefaults.LAN));
    }

    @Test
    public void the_app_puts_them_on_before_it_reads_them_and_reads_each_with_its_default()
    {
        // KHANDAQ (docs/DESIGN-start-without-screen.md, commit 2): read in AppSettings, which the main screen runs as
        // it starts and again each time it comes back.
        final String main = java("MainActivity.java");
        final String reads = java("AppSettings.java");
        final String take = "NetworkDefaults.takeSwitchesOnce(settings); "
                            + "PREF__local_discovery_enabled = settings.getBoolean(NetworkDefaults.LAN, true); "
                            + "PREF__ipv6_enabled = settings.getBoolean(NetworkDefaults.IPV6, true);";
        final String udp = "PREF__udp_enabled = settings.getBoolean(NetworkDefaults.UDP, true) ? 1 : 0;";
        assertEquals(1, count(reads, take));
        assertTrue("UDP is read after the switches went on", reads.indexOf(udp) > reads.indexOf(take));
        assertEquals(1, count(reads, udp));
        assertEquals("onCreate and onResume read the preferences", 2, count(main, "AppSettings.load(this, settings);"));
        assertFalse(main.contains("takeSwitchesOnce"));
        assertFalse(main.contains("NetworkDefaults.UDP"));
        for (final String code : new String[]{main, reads})
        {
            assertFalse("the migration that wrote UDP off is gone",
                        code.contains("putBoolean(\"udp_enabled\", false)"));
            assertFalse(code.contains("settings.getBoolean(\"local_discovery_enabled\""));
        }
        assertTrue(main.contains("static int PREF__udp_enabled = 1;"));
        assertTrue(main.contains("static boolean PREF__local_discovery_enabled = true;"));
    }

    @Test
    public void direct_connections_only_needs_udp()
    {
        final String service = java("TrifaToxService.java");
        assertTrue(body(service, "static boolean udp_in_effect()").contains(
                "return NetworkDefaults.udp(MainActivity.PREF__udp_enabled == 1, bootstrap_through_proxy());"));
        assertTrue(body(service, "static boolean direct_connections_only()").contains(
                "return NetworkDefaults.directOnly(PREF__force_udp_only, udp_in_effect());"));
    }

    @Test
    public void the_native_layer_takes_the_switches_by_the_desktop_rules() throws IOException
    {
        final String jni = new String(Files.readAllBytes(NameRulesVectorsTest.repoFile(
                "khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c").toPath()), StandardCharsets.UTF_8);
        final int start = jni.indexOf("\nTox *create_tox(int udp_enabled, int orbot_enabled,");
        assertTrue(start >= 0);
        final String create = jni.substring(start, jni.indexOf("\n}\n", start));
        assertTrue(create.contains("const bool udp_on = (udp_enabled == 1) && (orbot_enabled != 1);"));
        assertTrue(create.contains("options.udp_enabled = udp_on;"));
        assertTrue(create.contains("options.local_discovery_enabled = udp_on && (local_discovery_enabled_ == 1);"));
        assertTrue(create.contains("options.hole_punching_enabled = udp_on;"));
        assertTrue(create.contains("options.ipv6_enabled = true;") && create.contains("if (enable_ipv6 == 1)"));
        assertTrue(create.contains("options.proxy_type = TOX_PROXY_TYPE_SOCKS5;"));
        // Nothing sets UDP or the local network on or off after that, as the Tor choice alone did until this build.
        assertEquals(1, count(create, "options.udp_enabled ="));
        assertEquals(1, count(create, "options.local_discovery_enabled ="));
        final int init = jni.indexOf("void Java_com_zoffcc_applications_trifa_MainActivity_init__real(");
        final String real = jni.substring(init, jni.indexOf("\n}\n", init));
        assertTrue(real.contains("tox_set_force_udp_only_mode((force_udp_mode == 1) && (udp_enabled == 1) "
                                 + "&& (orbot_enabled != 1));"));
        assertEquals(1, count(real, "tox_set_force_udp_only_mode("));
    }

    @Test
    public void settings_draw_the_three_switches_in_the_desktop_order_with_their_dependencies()
    {
        final String settings = java("SettingsActivity.java");
        assertTrue(settings.contains("{NetworkDefaults.UDP, NetworkDefaults.IPV6, NetworkDefaults.LAN, "
                                     + "\"force_udp_only\", \"orbot_enabled\", SocksProxy.PREF_OWN_ENABLED,"));
        final String notDrawn = body(settings, "private static final String[] NOT_DRAWN_KEYS =");
        assertFalse(notDrawn.contains("udp_enabled"));
        assertFalse(notDrawn.contains("local_discovery_enabled"));
        assertFalse(notDrawn.contains("ipv6_enabled"));
        // Use UDP takes no taps while a proxy is on, and says why; the rows that need it show off with it.
        final String follow = body(settings, "private void followProxy()");
        assertTrue(follow, follow.contains("final boolean proxy = (torSwitch != null && torSwitch.isChecked()) "
                                           + "|| (ownProxySwitch != null && ownProxySwitch.isChecked());"));
        assertTrue(follow, follow.contains("udp.setEnabled(!proxy);"));
        assertTrue(follow, follow.contains(
                "udp.setSummary(proxy ? R.string.air_pref_udp_proxy : R.string.air_pref_network_next_start);"));
        assertTrue(body(settings, "private void refreshAirRows()").trim().startsWith("followProxy();"));
        assertTrue(body(settings, "static boolean shownOn(final TwoStatePreference preference)").contains(
                "return preference.isChecked() && (preference.isEnabled() || !showsOffWhileOff(preference.getKey()));"));
        final String switchRow = body(settings, "private View switchRow(");
        assertTrue(switchRow.contains("row.withSwitch(shownOn(preference), null);"));
        assertTrue(switchRow.contains("toggle.setChecked(shownOn(preference));"));
        assertFalse(switchRow.contains("toggle.setChecked(preference.isChecked())"));
        // A Direct connections only that UDP off holds back no longer refuses Tor or the own proxy.
        assertEquals(3, count(settings, "inEffect(prefDirectOnly)") + count(settings, "inEffect(directOnly)"));

        final String prefs = read("src/main/res/xml/pref_general.xml");
        final int udp = prefs.indexOf("android:key=\"udp_enabled\"");
        final int ipv6 = prefs.indexOf("android:key=\"ipv6_enabled\"");
        final int lan = prefs.indexOf("android:key=\"local_discovery_enabled\"");
        final int direct = prefs.indexOf("android:key=\"force_udp_only\"");
        assertTrue("android:dependency finds only a preference above it", udp >= 0 && udp < ipv6 && ipv6 < lan
                                                                          && lan < direct);
        for (final String key : new String[]{"udp_enabled", "ipv6_enabled", "local_discovery_enabled"})
        {
            final String element = element(prefs, key);
            assertTrue(key, element.contains("android:defaultValue=\"true\""));
            assertTrue(key, element.contains("android:summary=\"@string/air_pref_network_next_start\""));
        }
        assertTrue(element(prefs, "local_discovery_enabled").contains("android:dependency=\"udp_enabled\""));
        assertTrue(element(prefs, "force_udp_only").contains("android:dependency=\"udp_enabled\""));
        assertFalse(element(prefs, "udp_enabled").contains("android:dependency"));
        assertFalse(element(prefs, "ipv6_enabled").contains("android:dependency"));
    }

    @Test
    public void the_words_are_the_desktop_ones_in_every_language()
    {
        assertEquals("Use UDP", string("values", "air_pref_udp_title"));
        assertEquals("Use IPv6", string("values", "air_pref_ipv6_title"));
        assertEquals("Find contacts on the local network", string("values", "air_pref_lan_title"));
        assertEquals("Applies the next time Khandaq starts.", string("values", "air_pref_network_next_start"));
        assertEquals("Off while a proxy is set: a proxy carries TCP only.", string("values", "air_pref_udp_proxy"));
        for (final String folder : LANGUAGES)
        {
            for (final String name : new String[]{"air_pref_udp_title", "air_pref_ipv6_title", "air_pref_lan_title",
                                                  "air_pref_network_next_start", "air_pref_udp_proxy"})
            {
                final String words = string(folder, name);
                assertNotNull(folder + " " + name, words);
                assertFalse(folder + " " + name, words.trim().isEmpty());
            }
        }
        assertEquals("Использовать UDP", string("values-ru", "air_pref_udp_title"));
        // Restore default network settings says what it puts back, the three switches too (NET-06).
        assertEquals("UDP, IPv6, the local network, Tor, your own proxy and Direct connections only go back to the "
                     + "values of a new profile. They take effect the next time Khandaq starts.",
                     string("values", "air_settings_restore_network_note"));
        assertEquals("Действует со следующего запуска Khandaq.", string("values-ru", "air_pref_network_next_start"));
    }

    private static String element(final String prefs, final String key)
    {
        final Matcher found = Pattern.compile("<SwitchPreference[^>]*?android:key=\"" + Pattern.quote(key)
                                              + "\"[^>]*>", Pattern.DOTALL).matcher(prefs);
        assertTrue(key, found.find());
        return found.group();
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }
}
