#!/usr/bin/env python3
# KHANDAQ (DHT close list): whether the close list holds a node a send nodes names is looked up in the whole close
# list, not in the bucket of the node's key alone.
#
# is_pk_in_close_list tells ping_node_from_getnodes_ok whether the close list holds a key, so whether a send nodes that
# names it puts it in to_bootstrap, which the close list asks in the next round of do_dht. It looked in the bucket of
# the key alone. A node of the close list that comes back on its address with a new key keeps its entry, which takes
# the new key in place (client_or_ip_port_in_list) in the bucket of the key before. Where the new key belongs to
# another bucket, the lookup did not find it, so the close list asked the node again in the round right after
# each send nodes that named it, once a second where it was named that often, for as long as the node ran with that
# key; its answer changed nothing, as it finds the entry by its key and updates it where it is. Now the lookup takes
# the whole close list, as ping_add does, and the friends' part of the same function takes the whole list of a friend.
# The address of the family and its time are checked as before, so an entry gone bad is asked again as before, and only
# an entry whose key was switched in place is found where it was not.
#
# The desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore, both amalgamations) and the iOS copy
# (khandaq-ios/local_pod_repo/toxcore) carry the same change.
#
# Context-independent substring replace (robust to line drift), same convention as the other
# apply_khandaq_*.py scripts. A target that is missing or not unique fails the build, so an .so
# cannot ship without the change. Run during the native build against a freshly-cloned toxcore tree:
#   python3 apply_khandaq_dht_close_list.py toxcore
import os
import sys

MARKER = "KHANDAQ (DHT close list)"

ORIG_LOOKUP = ("static bool is_pk_in_close_list(const DHT *dht, const uint8_t *public_key, const IP_Port *ip_port)\n"
               "{\n"
               "    unsigned int index = bit_by_bit_cmp(public_key, dht->self_public_key);\n"
               "\n"
               "    if (index >= LCLIENT_LENGTH) {\n"
               "        index = LCLIENT_LENGTH - 1;\n"
               "    }\n"
               "\n"
               "    return is_pk_in_client_list(dht->close_clientlist + index * LCLIENT_NODES, LCLIENT_NODES, "
               "dht->cur_time, public_key,\n"
               "                                ip_port);\n"
               "}\n")

REPL_LOOKUP = ("static bool is_pk_in_close_list(const DHT *dht, const uint8_t *public_key, const IP_Port *ip_port)\n"
               "{\n"
               "    /* KHANDAQ (DHT close list): the whole close list, not the bucket of the key alone. A node that "
               "comes back on its\n"
               "     * address with a new key keeps its entry, which takes the new key in place "
               "(client_or_ip_port_in_list), in the\n"
               "     * bucket of the key before. Where the bucket of the new key is another one, the entry was not "
               "found there, so the\n"
               "     * close list asked the node again in the round right after each send nodes that named it, for "
               "as long as the\n"
               "     * node ran with that key, and its answer changed nothing. The address of the family and its time "
               "are checked as\n"
               "     * before, so an entry gone bad is not one the close list holds. */\n"
               "    return is_pk_in_client_list(dht->close_clientlist, LCLIENT_LIST, dht->cur_time, public_key, "
               "ip_port);\n"
               "}\n")

EDITS = (
    (ORIG_LOOKUP, REPL_LOOKUP),
)


def main(src_dir):
    path = os.path.join(src_dir, "DHT.c")
    src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

    if MARKER in src:
        print("apply_khandaq_dht_close_list: " + path + " already patched")
        return 0

    for orig, repl in EDITS:
        count = src.count(orig)
        if count != 1:
            sys.stderr.write("apply_khandaq_dht_close_list: expected exactly one target in " + path + ", found "
                             + str(count) + " -- toxcore may have changed; aborting so the build does not"
                             " ship a DHT whose close list asks a node back with a new key again after each send"
                             " nodes that names it.\n")
            return 1
        src = src.replace(orig, repl, 1)

    open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
    print("apply_khandaq_dht_close_list: patched " + path + " OK")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
