package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 18, A8; docs/DESIGN-spaces.md 3.1): the second space's settings behave as Android's SharedPreferences
 * (the values at once, the listeners told, commit written before it returns, a value of another type refused), and
 * every change reaches the space's own store, so nothing of them is left only in memory or in a plain file.
 */
public class SpacePreferencesTest
{
    /** A store in memory: what a database would hold, file by file, and every write it was asked for. */
    static final class MemoryStore implements SpacePreferences.Store
    {
        final Map<String, Map<String, Object>> files = new HashMap<>();
        final List<String> writes = new ArrayList<>();
        int loads = 0;

        @Override
        public synchronized Map<String, Object> load(final String file)
        {
            loads++;
            final Map<String, Object> kept = files.get(file);
            return kept != null ? new HashMap<>(kept) : new HashMap<>();
        }

        @Override
        public synchronized void write(final String file, final boolean clear, final Map<String, Object> changes)
        {
            final Map<String, Object> kept = files.computeIfAbsent(file, f -> new HashMap<>());
            if (clear)
            {
                kept.clear();
            }
            for (final Map.Entry<String, Object> change : changes.entrySet())
            {
                if (change.getValue() == null)
                {
                    kept.remove(change.getKey());
                }
                else
                {
                    kept.put(change.getKey(), change.getValue());
                }
            }
            writes.add(file + (clear ? " clear " : " ") + new LinkedHashMap<>(changes).keySet());
        }
    }

    private static final SpacePreferences.Poster AT_ONCE = Runnable::run;

    private static SpacePreferences prefs(final MemoryStore store)
    {
        return new SpacePreferences("org.khandaq.messenger_preferences", store, AT_ONCE);
    }

    @Test
    public void every_type_is_kept_and_read_back_from_the_store()
    {
        final MemoryStore store = new MemoryStore();
        final Set<String> set = new HashSet<>(Arrays.asList("a", "b:c", "12:x"));
        assertTrue(prefs(store).edit().putString("s", "text").putInt("i", 7).putLong("l", 1L << 40).putFloat("f", 1.5f)
                                .putBoolean("b", true).putStringSet("set", set).commit());
        // A new object reads only what the store holds.
        final SharedPreferences again = prefs(store);
        assertEquals("text", again.getString("s", null));
        assertEquals(7, again.getInt("i", 0));
        assertEquals(1L << 40, again.getLong("l", 0));
        assertEquals(1.5f, again.getFloat("f", 0f), 0f);
        assertTrue(again.getBoolean("b", false));
        assertEquals(set, again.getStringSet("set", null));
        assertEquals(6, again.getAll().size());
        assertTrue(again.contains("s"));
        assertFalse(again.contains("none"));
        assertEquals("default", again.getString("none", "default"));
        assertEquals(3, again.getInt("none", 3));
    }

    @Test
    public void apply_is_seen_at_once_and_written_in_order()
    {
        final MemoryStore store = new MemoryStore();
        final SpacePreferences p = prefs(store);
        p.edit().putInt("n", 1).apply();
        assertEquals(1, p.getInt("n", 0));
        p.edit().putInt("n", 2).apply();
        p.edit().remove("n").putString("m", "x").apply();
        assertFalse(p.contains("n"));
        SpacePreferences.flush();
        assertEquals(Arrays.asList("org.khandaq.messenger_preferences [n]", "org.khandaq.messenger_preferences [n]",
                                   "org.khandaq.messenger_preferences [n, m]"), store.writes);
        final SharedPreferences again = prefs(store);
        assertFalse(again.contains("n"));
        assertEquals("x", again.getString("m", null));
    }

    @Test
    public void clear_takes_every_value_before_the_edit_puts_its_own()
    {
        final MemoryStore store = new MemoryStore();
        final SpacePreferences p = prefs(store);
        p.edit().putInt("a", 1).putInt("b", 2).commit();
        assertTrue(p.edit().putInt("c", 3).clear().commit());
        assertEquals(1, p.getAll().size());
        assertEquals(3, prefs(store).getInt("c", 0));
        assertFalse(prefs(store).contains("a"));
    }

    @Test
    public void listeners_hear_each_key_an_edit_changed_and_a_clear()
    {
        final SpacePreferences p = prefs(new MemoryStore());
        p.edit().putInt("same", 1).commit();
        final List<String> heard = new ArrayList<>();
        final SharedPreferences.OnSharedPreferenceChangeListener listener = (prefs, key) -> heard.add(String.valueOf(key));
        p.registerOnSharedPreferenceChangeListener(listener);
        p.edit().putInt("same", 1).putInt("a", 1).putString("b", "x").remove("absent").commit();
        // Android tells the keys that changed, the last one first; a value put again unchanged is no change.
        assertEquals(Arrays.asList("b", "a"), heard);
        heard.clear();
        p.edit().clear().commit();
        assertEquals(Arrays.asList("null"), heard);
        p.unregisterOnSharedPreferenceChangeListener(listener);
        heard.clear();
        p.edit().putInt("c", 1).commit();
        assertTrue(heard.isEmpty());
    }

    @Test
    public void a_value_read_as_another_type_is_refused_as_android_refuses_it()
    {
        final SpacePreferences p = prefs(new MemoryStore());
        p.edit().putString("k", "text").commit();
        try
        {
            p.getInt("k", 0);
            fail("a string read as an int");
        }
        catch (ClassCastException expected)
        {
            // as SharedPreferencesImpl
        }
    }

    @Test
    public void the_store_is_read_once_per_object()
    {
        final MemoryStore store = new MemoryStore();
        final SpacePreferences p = prefs(store);
        p.getInt("a", 0);
        p.getString("b", null);
        p.edit().putInt("a", 1).commit();
        assertEquals(1, store.loads);
    }

    @Test
    public void a_store_that_cannot_be_read_gives_no_values()
    {
        final SpacePreferences p = new SpacePreferences("f", new SpacePreferences.Store()
        {
            @Override
            public Map<String, Object> load(final String file) throws Exception
            {
                throw new Exception("locked");
            }

            @Override
            public void write(final String file, final boolean clear, final Map<String, Object> changes)
                    throws Exception
            {
                throw new Exception("locked");
            }
        }, AT_ONCE);
        assertNull(p.getString("a", null));
        assertFalse("a write the store refused", p.edit().putInt("a", 1).commit());
    }

    @Test
    public void values_survive_their_text_in_the_database()
    {
        for (final Object value : new Object[]{"", "text with: colons 3:x", Integer.MIN_VALUE, Long.MAX_VALUE, -0.25f,
                                              Float.NaN, true, false, new HashSet<String>(),
                                              new HashSet<>(Arrays.asList("", "1:", "::", "\u0627\u0644\u0639"))})
        {
            final int type = SpaceSettingsDb.type(value);
            assertEquals(String.valueOf(value), value, SpaceSettingsDb.decode(type, SpaceSettingsDb.encode(value)));
        }
        assertNull(SpaceSettingsDb.decode(99, "x"));
        assertNull(SpaceSettingsDb.decode(SpaceSettingsDb.TYPE_INT, "x"));
        assertNull(SpaceSettingsDb.decode(SpaceSettingsDb.TYPE_STRING_SET, "5:ab"));
    }
}
