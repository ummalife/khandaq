#!/usr/bin/env python3
# KHANDAQ (onion self): a node does not announce itself to its own DHT node, and is no hop of its own paths.
#
# A response to an announce request lists the nodes closest to the key that its node knows, up to four, and our own
# DHT node may be among them. client_ping_nodes() asked every node so listed that its list did not hold yet, our own
# included: the request went out over a path of three nodes and came back to us, we answered it, and our answer put
# our own node into the announce list and among the path nodes, so that later requests and hops of our own paths went
# to ourselves as well. Now:
# - client_ping_nodes() skips our own DHT node, by its key, for the announce list: the other nodes close to our key
#   hold our announce;
# - onion_add_path_node() does not take our own DHT node once it holds a path node, so no path of ours goes through
#   it, and no announce of ours goes to it from the path nodes. A node whose only node is itself, as a relay alone
#   whose clients reach it over TCP only, still takes itself as its first path node: with no path node, a node never
#   goes online.
# A search for a friend may still ask our own node, and our node answers it: in a network of two nodes, only our
# node holds the friend's announce, and the friend's DHT key comes to us from it alone. Every other node is asked
# as before, and nothing changes on the wire. A static text with no effect at run time (kq_onion_self_marker, read
# where our own node is skipped, so that no linker drops it) lets scripts/check-onion-self.py --binary tell each
# slice of libjni-c-toxcore.so built with the change.
#
# A save made by an earlier build may hold this node among its path nodes, under the DHT key of the run that saved
# it; the DHT key is new at every start, so this node cannot read what is sent there, and the load needs no check of
# its own.
#
# The desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore, both amalgamations) and the iOS copy
# (khandaq-ios/local_pod_repo/toxcore) carry the same text; scripts/check-onion-self.py holds them together, and
# khandaq-desktop/buildscripts/toxcore/auto_tests/onion_self_test.c runs it.
#
# Context-independent substring replace (robust to line drift), same convention as the other
# apply_khandaq_*.py scripts. A target that is missing or not unique fails the build, so an .so
# cannot ship without the change. Run during the native build against a freshly-cloned toxcore tree,
# after apply_khandaq_gc_sig_key.py:
#   python3 apply_khandaq_onion_self.py toxcore
import os
import sys

MARKER = "KHANDAQ (onion self)"

# --- onion_client.c: our own DHT node is a path node only while no path node is held ---
ORIG_PATH = ("static int onion_add_path_node(Onion_Client *onion_c, const IP_Port *ip_port, const uint8_t "
             "*public_key)\n"
             "{\n"
             "    if (!net_family_is_ipv4(ip_port->ip.family) && !net_family_is_ipv6(ip_port->ip.family)) {\n"
             "        return -1;\n"
             "    }\n"
             "\n"
             "    for (unsigned int i = 0; i < MAX_PATH_NODES; ++i) {\n")

REPL_PATH = ("static int onion_add_path_node(Onion_Client *onion_c, const IP_Port *ip_port, const uint8_t "
             "*public_key)\n"
             "{\n"
             "    if (!net_family_is_ipv4(ip_port->ip.family) && !net_family_is_ipv6(ip_port->ip.family)) {\n"
             "        return -1;\n"
             "    }\n"
             "\n"
             "    /* KHANDAQ (onion self): our own DHT node, which a search of ours for a friend may ask and hear "
             "from, is a node\n"
             "     * of our paths only while we hold no path node yet: so we are no hop of a path of our own, and "
             "send no announce\n"
             "     * to ourselves through the path nodes, while a node whose only node is itself, as a relay alone "
             "with clients\n"
             "     * over TCP only, still takes itself and goes online. */\n"
             "    if (onion_c->path_nodes_index != 0 && pk_equal(public_key, "
             "dht_get_self_public_key(onion_c->dht))) {\n"
             "        return -1;\n"
             "    }\n"
             "\n"
             "    for (unsigned int i = 0; i < MAX_PATH_NODES; ++i) {\n")

# --- onion_client.c: the announce list asks a node a response lists only when it is not our own DHT node ---
ORIG_PING = ("    const bool lan_ips_accepted = ip_is_lan(&source->ip);\n"
             "\n"
             "    for (uint32_t i = 0; i < num_nodes; ++i) {\n"
             "        if (!lan_ips_accepted) {\n")

REPL_PING = ("    const bool lan_ips_accepted = ip_is_lan(&source->ip);\n"
             "\n"
             "    for (uint32_t i = 0; i < num_nodes; ++i) {\n"
             "        /* KHANDAQ (onion self): a response may list our own DHT node. We do not announce ourselves "
             "to it: the other\n"
             "         * nodes close to our key hold our announce, and our answer would make us a node of our own "
             "announce list. A\n"
             "         * search for a friend may still ask it: in a network of two nodes, our node alone holds the "
             "friend's\n"
             "         * announce. */\n"
             "        if (num == 0 && pk_equal(nodes[i].public_key, dht_get_self_public_key(onion_c->dht))) {\n"
             "            // A text with no effect at run time, by which scripts/check-onion-self.py --binary "
             "tells a library built\n"
             "            // with the change; read here, so that no linker drops it.\n"
             "            __attribute__((used)) static const char kq_onion_self_marker[] = "
             "\"khandaq-onion-self-1\";\n"
             "            (void)*(const volatile char *)kq_onion_self_marker;\n"
             "            continue;\n"
             "        }\n"
             "\n"
             "        if (!lan_ips_accepted) {\n")

PATCHES = (
    ("onion_client.c", ((ORIG_PATH, REPL_PATH), (ORIG_PING, REPL_PING))),
)


def main(src_dir):
    for name, edits in PATCHES:
        path = os.path.join(src_dir, name)
        src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

        if MARKER in src:
            print("apply_khandaq_onion_self: " + path + " already patched")
            continue

        for orig, repl in edits:
            count = src.count(orig)
            if count != 1:
                sys.stderr.write("apply_khandaq_onion_self: expected exactly one target in " + path + ", found "
                                 + str(count) + " -- toxcore may have changed; aborting so the build does not ship"
                                 " a node that announces itself to its own DHT node.\n")
                return 1
            src = src.replace(orig, repl, 1)

        open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
        print("apply_khandaq_onion_self: patched " + path + " OK")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
