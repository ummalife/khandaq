package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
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
 * KHANDAQ (task 19C, NET-06): Settings > Network > Restore default network settings, as on iOS and the desktop: a
 * row in the danger style under the switches asks first, then Use UDP, Use IPv6, Find contacts on the local network
 * (NET-03, NET-04), Tor, the own proxy with its address and Direct connections only go back to the values of a new
 * profile, which the switches show at once.
 */
public class SettingsNetworkRestoreTest
{
    @Test
    public void network_has_the_restore_row_and_asks_first()
    {
        final String tab = java("SettingsTabFragment.java");
        final String rows = body(tab, "private void addNetworkRows(final Context context)");
        assertTrue(rows, rows.contains("new AirSettingRow(context, getString(R.string.air_settings_restore_network), "
                                       + "false) .danger();"));
        assertTrue(rows, rows.contains("restore.setOnClickListener(v -> askRestoreNetwork(context));"));
        assertTrue(rows, rows.contains("AirScreenKit.addSection(sectionBottom, null, null, "
                                       + "AirScreenKit.plateOf(context, restore));"));
        final String ask = body(tab, "private void askRestoreNetwork(final Context context)");
        assertTrue(ask, ask.contains("getString(R.string.air_settings_restore_network_verb), true, () ->"));
        assertTrue(ask, ask.contains(
                "NetworkDefaults.restore(PreferenceManager.getDefaultSharedPreferences(context).edit()) .apply();"));
        assertTrue(ask, ask.contains("openSection(SettingsSection.NETWORK);"));
    }

    @Test
    public void the_values_are_those_of_a_new_profile()
    {
        final RecordingEditor editor = new RecordingEditor();
        NetworkDefaults.restore(editor);
        final String preferences = read("src/main/res/xml/pref_general.xml");
        for (final String key : new String[]{"udp_enabled", "ipv6_enabled", "local_discovery_enabled", "orbot_enabled",
                                             "force_udp_only", "own_proxy_enabled", "own_proxy_host", "own_proxy_port"})
        {
            assertTrue(key, editor.values.containsKey(key));
            assertEquals(key, defaultOf(preferences, key), String.valueOf(editor.values.get(key)));
        }
        // KHANDAQ (task 45, docs/NETWORK.md rule 54): Only my nodes goes off, and the list of the person's own nodes
        // stays: it is no value of a new profile to go back to.
        assertEquals(Boolean.FALSE, editor.values.get(OwnBootstrapNodesStore.ONLY_MINE));
        assertFalse(editor.values.containsKey(OwnBootstrapNodesStore.NODES));
        assertEquals(9, editor.values.size());
    }

    @Test
    public void the_words_speak_all_four_languages()
    {
        for (final String folder : LANGUAGES)
        {
            for (final String name : new String[]{"air_settings_restore_network",
                                                  "air_settings_restore_network_question",
                                                  "air_settings_restore_network_note",
                                                  "air_settings_restore_network_verb", "air_settings_network_restored"})
            {
                final String words = string(folder, name);
                assertNotNull(folder + " " + name, words);
                assertFalse(folder + " " + name, words.trim().isEmpty());
            }
        }
        assertEquals("Restore default network settings", string("values", "air_settings_restore_network"));
    }

    /** The android:defaultValue of the preference {@code key} in pref_general.xml. */
    private static String defaultOf(final String preferences, final String key)
    {
        final Matcher found = Pattern.compile("android:defaultValue=\"([^\"]*)\"[^>]*?android:key=\"" + key + "\"",
                                              Pattern.DOTALL).matcher(preferences);
        assertTrue(key + " has no default", found.find());
        return found.group(1);
    }

    /** An editor that keeps what is put into it. */
    private static final class RecordingEditor implements SharedPreferences.Editor
    {
        final Map<String, Object> values = new HashMap<>();

        @Override
        public SharedPreferences.Editor putString(final String key, final String value)
        {
            values.put(key, value);
            return this;
        }

        @Override
        public SharedPreferences.Editor putStringSet(final String key, final Set<String> value)
        {
            values.put(key, value);
            return this;
        }

        @Override
        public SharedPreferences.Editor putInt(final String key, final int value)
        {
            values.put(key, value);
            return this;
        }

        @Override
        public SharedPreferences.Editor putLong(final String key, final long value)
        {
            values.put(key, value);
            return this;
        }

        @Override
        public SharedPreferences.Editor putFloat(final String key, final float value)
        {
            values.put(key, value);
            return this;
        }

        @Override
        public SharedPreferences.Editor putBoolean(final String key, final boolean value)
        {
            values.put(key, value);
            return this;
        }

        @Override
        public SharedPreferences.Editor remove(final String key)
        {
            values.remove(key);
            return this;
        }

        @Override
        public SharedPreferences.Editor clear()
        {
            values.clear();
            return this;
        }

        @Override
        public boolean commit()
        {
            return true;
        }

        @Override
        public void apply()
        {
        }
    }
}
