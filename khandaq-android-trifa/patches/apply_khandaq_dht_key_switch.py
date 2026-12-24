#!/usr/bin/env python3
# KHANDAQ (DHT key switch): a node of the DHT's lists whose address comes again under a new key keeps that address.
#
# The change of TokTok c-toxcore b66b8ded (PR #2938, merged 2026-01-01) in client_or_ip_port_in_list, and only that
# part of it. When a packet comes with a key that no entry of a list has, from the address of an entry, the entry takes
# the new key. It set the time of the packet in the address it was found by, then let that same address go, where the
# comment says the other one: the entry held the new key with no address of that family, and the other family's
# address of the old key. A node of the LAN that starts again on the same port does this, as a DHT takes a new key at
# each start. The entry never had its address again: update_client puts no address of the LAN in place of one that is
# not, and an empty one is not. And ping_add, which finds no good address of that key in the close list, queued a ping
# to it at each of its requests (a get nodes or a ping), and ping_iterate sent one every 2 s for as long as they came.
# Now the entry keeps the address it was found by, with the time of the packet, and the address of the other family is
# let go.
#
# The desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore, both amalgamations) and the iOS copy
# (khandaq-ios/local_pod_repo/toxcore) carry the same change; the guard of update_client is not touched.
#
# Context-independent substring replace (robust to line drift), same convention as the other
# apply_khandaq_*.py scripts. A target that is missing or not unique fails the build, so an .so
# cannot ship without the change. Run during the native build against a freshly-cloned toxcore tree:
#   python3 apply_khandaq_dht_key_switch.py toxcore
import os
import sys

MARKER = "KHANDAQ (DHT key switch)"

ORIG_SWITCH = ("    LOGGER_DEBUG(log, \"coipil[%u]: switching public_key (ipv%d)\", index, ip_version);\n"
               "\n"
               "    /* kill the other address, if it was set */\n"
               "    const IPPTsPng empty_ipptspng = {{{{0}}}};\n"
               "    *assoc = empty_ipptspng;\n"
               "    return true;\n"
               "}\n")

REPL_SWITCH = ("    LOGGER_DEBUG(log, \"coipil[%u]: switching public_key (ipv%d)\", index, ip_version);\n"
               "\n"
               "    /* KHANDAQ (DHT key switch): as TokTok c-toxcore b66b8ded (PR #2938). The entry keeps the address "
               "it was found by,\n"
               "     * with the time just set, and lets the address of the other family go. Before, it let go the "
               "address it was found\n"
               "     * by, and a node of the LAN back with a new key never had that address again: update_client puts "
               "no address of\n"
               "     * the LAN in place of one that is not, and an empty one is not. So each request of that node "
               "queued a ping to it,\n"
               "     * sent every 2 s. */\n"
               "    /* kill the other address, if it was set.\n"
               "     * We just updated `assoc` (which is either assoc4 or assoc6) with the new public_key.\n"
               "     * If there was an association for the other IP version, it's now invalid for this new identity.\n"
               "     */\n"
               "    if (ip_version == 4) {\n"
               "        const IPPTsPng empty_ipptspng = {{{{0}}}};\n"
               "        list[index].assoc6 = empty_ipptspng;\n"
               "    } else {\n"
               "        const IPPTsPng empty_ipptspng = {{{{0}}}};\n"
               "        list[index].assoc4 = empty_ipptspng;\n"
               "    }\n"
               "\n"
               "    return true;\n"
               "}\n")

EDITS = (
    (ORIG_SWITCH, REPL_SWITCH),
)


def main(src_dir):
    path = os.path.join(src_dir, "DHT.c")
    src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

    if MARKER in src:
        print("apply_khandaq_dht_key_switch: " + path + " already patched")
        return 0

    for orig, repl in EDITS:
        count = src.count(orig)
        if count != 1:
            sys.stderr.write("apply_khandaq_dht_key_switch: expected exactly one target in " + path + ", found "
                             + str(count) + " -- toxcore may have changed; aborting so the build does not"
                             " ship a DHT that lets go the address of a node back with a new key and pings it"
                             " every 2 s.\n")
            return 1
        src = src.replace(orig, repl, 1)

    open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
    print("apply_khandaq_dht_key_switch: patched " + path + " OK")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
