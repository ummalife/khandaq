package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

import java.util.List;

/**
 * KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 54, 59 and 61): the person's own bootstrap nodes and Only my nodes,
 * kept in the device's preferences with the other network settings: in no profile backup and in no backup of the
 * system, and gone with Erase everything. A pass reads them each time (a node added or changed is used from the next
 * pass); create_tox takes Only my nodes as the run starts (rule 55).
 */
final class OwnBootstrapNodesStore
{
    /** The list, as {@link OwnBootstrapNodes#toJson} writes it. */
    static final String NODES = "own_bootstrap_nodes";
    /** Only my nodes as the switch stands; in effect only while the list holds a node ({@link #onlyMine}). */
    static final String ONLY_MINE = "own_bootstrap_only_mine";

    private static final Object LOCK = new Object();

    private OwnBootstrapNodesStore()
    {
    }

    /** The list; empty when there is none or it cannot be read. */
    static List<OwnBootstrapNodes.Node> nodes(final SharedPreferences settings)
    {
        return OwnBootstrapNodes.fromJson(settings.getString(NODES, null));
    }

    /** Only my nodes in effect: on, and the list holds a node (rule 54). */
    static boolean onlyMine(final SharedPreferences settings)
    {
        return settings.getBoolean(ONLY_MINE, false) && !nodes(settings).isEmpty();
    }

    /** Keeps the list and the switch; the switch goes off with the last node. */
    static void save(final SharedPreferences settings, final List<OwnBootstrapNodes.Node> nodes,
                     final boolean onlyMine)
    {
        synchronized (LOCK)
        {
            settings.edit()
                    .putString(NODES, OwnBootstrapNodes.toJson(nodes))
                    .putBoolean(ONLY_MINE, onlyMine && !nodes.isEmpty())
                    .apply();
        }
    }

    /** The switch alone; nothing turns it on without a node. */
    static void setOnlyMine(final SharedPreferences settings, final boolean onlyMine)
    {
        synchronized (LOCK)
        {
            settings.edit().putBoolean(ONLY_MINE, onlyMine && !nodes(settings).isEmpty()).apply();
        }
    }

    /** Restore default network settings: Only my nodes off, the list kept (rule 54). */
    static SharedPreferences.Editor restore(final SharedPreferences.Editor editor)
    {
        return editor.putBoolean(ONLY_MINE, false);
    }

    /**
     * Rule 61: the node and the relay the debug builds kept move into the list, and their keys go; every start, as the
     * kits of the walks write them before one. True when any of the six keys was there.
     */
    static boolean moveOldKeys(final SharedPreferences settings)
    {
        synchronized (LOCK)
        {
            boolean found = false;
            for (final String key : OwnBootstrapNodes.OLD_UDP_KEYS)
            {
                found |= settings.contains(key);
            }
            for (final String key : OwnBootstrapNodes.OLD_TCP_KEYS)
            {
                found |= settings.contains(key);
            }
            if (!found)
            {
                return false;
            }
            final List<OwnBootstrapNodes.Node> moved = OwnBootstrapNodes.migrate(nodes(settings),
                                                                                 oldFields(settings, true),
                                                                                 oldFields(settings, false));
            final SharedPreferences.Editor editor = settings.edit().putString(NODES, OwnBootstrapNodes.toJson(moved));
            for (final String key : OwnBootstrapNodes.OLD_UDP_KEYS)
            {
                editor.remove(key);
            }
            for (final String key : OwnBootstrapNodes.OLD_TCP_KEYS)
            {
                editor.remove(key);
            }
            // Before any pass and before create_tox reads the switch: commit, not apply.
            editor.commit();
            return true;
        }
    }

    /** {address, port, key} of the old UDP node or relay, as stored; an absent key reads as empty. */
    private static String[] oldFields(final SharedPreferences settings, final boolean udp)
    {
        final String[] keys = udp ? OwnBootstrapNodes.OLD_UDP_KEYS : OwnBootstrapNodes.OLD_TCP_KEYS;
        final String[] out = new String[keys.length];
        for (int i = 0; i < keys.length; i++)
        {
            String value;
            try
            {
                value = settings.getString(keys[i], "");
            }
            catch (ClassCastException notText)
            {
                value = "";
            }
            out[i] = value == null ? "" : value;
        }
        return out;
    }
}
