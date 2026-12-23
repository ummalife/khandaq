package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 54 and 61): the list of the person's own nodes and Only my nodes as
 * the device keeps them.
 */
public class OwnBootstrapNodesStoreTest
{
    private static final String KEY_A = String.format("%064X", 0xA1);
    private static final String KEY_B = String.format("%064X", 0xB2);

    @Test
    public void only_my_nodes_holds_only_while_the_list_holds_a_node()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        // Nothing turns it on without a node.
        OwnBootstrapNodesStore.setOnlyMine(prefs, true);
        assertFalse(OwnBootstrapNodesStore.onlyMine(prefs));
        assertEquals(Boolean.FALSE, prefs.values.get(OwnBootstrapNodesStore.ONLY_MINE));
        // A switch stored on with no list, by an older build or by hand, is not in effect.
        prefs.values.put(OwnBootstrapNodesStore.ONLY_MINE, true);
        assertFalse(OwnBootstrapNodesStore.onlyMine(prefs));

        OwnBootstrapNodesStore.save(prefs, Collections.singletonList(node("192.0.2.7", 33445, KEY_A, 0)), false);
        assertFalse(OwnBootstrapNodesStore.onlyMine(prefs));
        OwnBootstrapNodesStore.setOnlyMine(prefs, true);
        assertTrue(OwnBootstrapNodesStore.onlyMine(prefs));
        // The last node goes, and the switch with it.
        OwnBootstrapNodesStore.save(prefs, Collections.<OwnBootstrapNodes.Node>emptyList(), true);
        assertFalse(OwnBootstrapNodesStore.onlyMine(prefs));
        assertEquals(Boolean.FALSE, prefs.values.get(OwnBootstrapNodesStore.ONLY_MINE));
        assertTrue(OwnBootstrapNodesStore.nodes(prefs).isEmpty());
    }

    @Test
    public void deleting_the_last_node_asks_its_own_question_and_turns_only_my_nodes_off()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        final List<OwnBootstrapNodes.Node> two = Arrays.asList(node("192.0.2.7", 33445, KEY_A, 0),
                                                               node("192.0.2.8", 443, KEY_B, 0));
        OwnBootstrapNodesStore.save(prefs, two, true);
        final OwnBootstrapNodes.Deleted first = OwnBootstrapNodes.delete(OwnBootstrapNodesStore.nodes(prefs),
                                                                         OwnBootstrapNodesStore.onlyMine(prefs), 0);
        assertEquals(OwnBootstrapNodes.Question.DELETE, first.asks);
        OwnBootstrapNodesStore.save(prefs, first.list, first.onlyMine);
        assertTrue(OwnBootstrapNodesStore.onlyMine(prefs));
        assertEquals(Collections.singletonList(two.get(1)), OwnBootstrapNodesStore.nodes(prefs));
        final OwnBootstrapNodes.Deleted last = OwnBootstrapNodes.delete(OwnBootstrapNodesStore.nodes(prefs),
                                                                        OwnBootstrapNodesStore.onlyMine(prefs), 0);
        assertEquals(OwnBootstrapNodes.Question.DELETE_LAST, last.asks);
        OwnBootstrapNodesStore.save(prefs, last.list, last.onlyMine);
        assertFalse(OwnBootstrapNodesStore.onlyMine(prefs));
        assertTrue(OwnBootstrapNodesStore.nodes(prefs).isEmpty());
    }

    @Test
    public void restore_turns_only_my_nodes_off_and_keeps_the_list()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        final List<OwnBootstrapNodes.Node> one = Collections.singletonList(node("192.0.2.7", 33445, KEY_A, 3389));
        OwnBootstrapNodesStore.save(prefs, one, true);
        NetworkDefaults.restore(prefs.edit()).apply();
        assertFalse(OwnBootstrapNodesStore.onlyMine(prefs));
        assertEquals(one, OwnBootstrapNodesStore.nodes(prefs));
    }

    @Test
    public void the_old_keys_move_into_the_list_every_start_and_go()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        assertFalse(OwnBootstrapNodesStore.moveOldKeys(prefs));
        assertEquals(0, prefs.commits);

        // One node: the same address and key, the UDP port its port and the relay's its TCP port.
        putOld(prefs, OwnBootstrapNodes.OLD_UDP_KEYS, "192.0.2.7", "33445", KEY_A.toLowerCase());
        putOld(prefs, OwnBootstrapNodes.OLD_TCP_KEYS, "192.0.2.7", "3389", KEY_A);
        assertTrue(OwnBootstrapNodesStore.moveOldKeys(prefs));
        assertEquals(Collections.singletonList(node("192.0.2.7", 33445, KEY_A, 3389)),
                     OwnBootstrapNodesStore.nodes(prefs));
        for (final String key : OwnBootstrapNodes.OLD_UDP_KEYS)
        {
            assertFalse(key, prefs.contains(key));
        }
        for (final String key : OwnBootstrapNodes.OLD_TCP_KEYS)
        {
            assertFalse(key, prefs.contains(key));
        }
        // The next start finds none and changes nothing.
        final int commits = prefs.commits;
        assertFalse(OwnBootstrapNodesStore.moveOldKeys(prefs));
        assertEquals(commits, prefs.commits);

        // A kit writes them again before a start: they join the list, a node already in it once.
        putOld(prefs, OwnBootstrapNodes.OLD_UDP_KEYS, "192.0.2.7", "33445", KEY_A);
        putOld(prefs, OwnBootstrapNodes.OLD_TCP_KEYS, "192.0.2.8", "443", KEY_B);
        assertTrue(OwnBootstrapNodesStore.moveOldKeys(prefs));
        assertEquals(Arrays.asList(node("192.0.2.7", 33445, KEY_A, 3389), node("192.0.2.8", 443, KEY_B, 0)),
                     OwnBootstrapNodesStore.nodes(prefs));
        // Only my nodes is not turned on by the move.
        assertFalse(OwnBootstrapNodesStore.onlyMine(prefs));
    }

    @Test
    public void an_old_key_of_another_type_reads_as_empty_and_still_goes()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        prefs.values.put(OwnBootstrapNodes.OLD_UDP_KEYS[0], 7);
        assertTrue(OwnBootstrapNodesStore.moveOldKeys(prefs));
        assertTrue(OwnBootstrapNodesStore.nodes(prefs).isEmpty());
        assertFalse(prefs.contains(OwnBootstrapNodes.OLD_UDP_KEYS[0]));
    }

    @Test
    public void a_list_that_cannot_be_read_is_no_list()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        prefs.values.put(OwnBootstrapNodesStore.NODES, "{not a list");
        prefs.values.put(OwnBootstrapNodesStore.ONLY_MINE, true);
        assertTrue(OwnBootstrapNodesStore.nodes(prefs).isEmpty());
        assertFalse(OwnBootstrapNodesStore.onlyMine(prefs));
    }

    private static OwnBootstrapNodes.Node node(final String address, final int port, final String key,
                                               final int tcpPort)
    {
        return new OwnBootstrapNodes.Node(address, OwnBootstrapNodes.Kind.IPV4, port, key, tcpPort);
    }

    private static void putOld(final MemoryPreferences prefs, final String[] keys, final String address,
                               final String port, final String key)
    {
        prefs.values.put(keys[0], address);
        prefs.values.put(keys[1], port);
        prefs.values.put(keys[2], key);
    }
}
