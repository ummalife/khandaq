#!/usr/bin/env python3
# KHANDAQ (task 48, bounded reads; docs/NETWORK.md rule 63): a list or the save read in one call, sized and written
# under one lock.
#
# toxcore's thread safety is on in every client (tox_options_default), and each tox_* call takes the instance's lock
# on its own. A list is read in two calls, its size (tox_group_peer_count, tox_group_get_number_groups,
# tox_self_get_friend_list_size, tox_conference_get_chatlist_size, tox_get_savedata_size) and then the list itself,
# and each takes the lock alone: between the two the tox thread's tox_iterate, or another thread's call, may add a
# member the group confirmed, a group, a friend or a conference, or nodes and saved peers to the save, and the second
# call then writes all it has into a buffer the first one sized, past its end. tox_get_savedata even sizes the buffer
# it clears under a lock of its own, before the one it writes under. Five calls of tox.h read each of them in one
# call, for the Android JNI (jni-c-toxcore/tox_reads.h):
# - tox_khandaq_group_get_peerlist_bounded() as tox_group_get_peerlist();
# - tox_khandaq_group_get_grouplist_bounded() as tox_group_get_grouplist();
# - tox_khandaq_self_get_friend_list_bounded() as tox_self_get_friend_list();
# - tox_khandaq_conference_get_chatlist_bounded() as tox_conference_get_chatlist();
# - tox_khandaq_get_savedata_bounded() as tox_get_savedata().
# Each counts and writes under one lock, writes only into room enough for all of it and leaves the buffer as it was
# otherwise, and returns how much there is either way, so that the caller asks again with room for that. Nothing
# changes on the wire or in the save, and the calls of upstream stay as they are. Only the Android JNI calls them so
# far: the desktop reads each pair under the lock its tox_iterate runs under (coreLoopLock). Every copy of toxcore
# carries them as this script writes them, the desktop's tox.c and tox.h, both of its amalgamations and the iOS tox.m
# and tox.h (scripts/check-bounded-reads.py).
#
# Context-independent substring replace (robust to line drift), same convention as the other apply_khandaq_*.py
# scripts. A target that is missing or not unique fails the build, so an .so cannot ship JNI that calls what its
# toxcore lacks. Run during the native build against a freshly-cloned toxcore tree, after apply_khandaq_dht_save.py:
#   python3 apply_khandaq_bounded_reads.py toxcore
import os
import sys

MARKER = "KHANDAQ (task 48, bounded reads"

# --- tox.h: the save, beside tox_get_savedata ---
ORIG_H_SAVEDATA = "void tox_get_savedata(const Tox *tox, uint8_t *savedata);\n"

REPL_H_SAVEDATA = ("void tox_get_savedata(const Tox *tox, uint8_t *savedata);\n"
                   "\n"
                   "/**\n"
                   " * KHANDAQ (task 48, bounded reads; docs/NETWORK.md rule 63). Stores the save as\n"
                   " * tox_get_savedata does, sized and written under one lock of the instance: a state that grows\n"
                   " * between the size and the write is never written past the end of savedata.\n"
                   " *\n"
                   " * @param savedata Room for capacity bytes; NULL only with capacity 0.\n"
                   " * @return The size of the save, which is written only when it is at most capacity; otherwise\n"
                   " *   savedata is not touched.\n"
                   " */\n"
                   "size_t tox_khandaq_get_savedata_bounded(const Tox *tox, uint8_t *savedata, size_t capacity);\n")

# --- tox.h: the friends, beside tox_self_get_friend_list ---
ORIG_H_FRIENDS = "void tox_self_get_friend_list(const Tox *tox, uint32_t *friend_list);\n"

REPL_H_FRIENDS = ("void tox_self_get_friend_list(const Tox *tox, uint32_t *friend_list);\n"
                  "\n"
                  "/**\n"
                  " * KHANDAQ (task 48, bounded reads). The friend numbers as tox_self_get_friend_list writes them,\n"
                  " * counted and written under one lock of the instance.\n"
                  " *\n"
                  " * @param friend_list Room for capacity friend numbers; NULL only with capacity 0.\n"
                  " * @return How many friends there are; their numbers are written only when that is at most\n"
                  " *   capacity, otherwise friend_list is not touched.\n"
                  " */\n"
                  "size_t tox_khandaq_self_get_friend_list_bounded(const Tox *tox, uint32_t *friend_list, "
                  "size_t capacity);\n")

# --- tox.h: the members of a group, beside tox_group_get_peerlist ---
ORIG_H_PEERS = ("void tox_group_get_peerlist(const Tox *tox, uint32_t group_number, uint32_t *peerlist, "
                "Tox_Err_Group_Peer_Query *error);\n")

REPL_H_PEERS = ("void tox_group_get_peerlist(const Tox *tox, uint32_t group_number, uint32_t *peerlist, "
                "Tox_Err_Group_Peer_Query *error);\n"
                "\n"
                "/**\n"
                " * KHANDAQ (task 48, bounded reads). The peer ids as tox_group_get_peerlist writes them, the members\n"
                " * the group confirmed, counted and written under one lock of the instance.\n"
                " *\n"
                " * @param peerlist Room for capacity peer ids; NULL only with capacity 0.\n"
                " * @return How many there are; their ids are written only when that is at most capacity, otherwise\n"
                " *   peerlist is not touched. 0 when the group is not found, as the error says.\n"
                " */\n"
                "uint32_t tox_khandaq_group_get_peerlist_bounded(const Tox *tox, uint32_t group_number, "
                "uint32_t *peerlist,\n"
                "        uint32_t capacity, Tox_Err_Group_Peer_Query *error);\n")

# --- tox.h: the groups, beside tox_group_get_grouplist ---
ORIG_H_GROUPS = "void tox_group_get_grouplist(const Tox *tox, uint32_t *grouplist);\n"

REPL_H_GROUPS = ("void tox_group_get_grouplist(const Tox *tox, uint32_t *grouplist);\n"
                 "\n"
                 "/**\n"
                 " * KHANDAQ (task 48, bounded reads). The group numbers as tox_group_get_grouplist writes them,\n"
                 " * counted and written under one lock of the instance.\n"
                 " *\n"
                 " * @param grouplist Room for capacity group numbers; NULL only with capacity 0.\n"
                 " * @return How many groups there are; their numbers are written only when that is at most capacity,\n"
                 " *   otherwise grouplist is not touched.\n"
                 " */\n"
                 "uint32_t tox_khandaq_group_get_grouplist_bounded(const Tox *tox, uint32_t *grouplist, "
                 "uint32_t capacity);\n")

# --- tox.h: the conferences, beside tox_conference_get_chatlist ---
ORIG_H_CONFERENCES = "void tox_conference_get_chatlist(const Tox *tox, uint32_t *chatlist);\n"

REPL_H_CONFERENCES = ("void tox_conference_get_chatlist(const Tox *tox, uint32_t *chatlist);\n"
                      "\n"
                      "/**\n"
                      " * KHANDAQ (task 48, bounded reads). The conference numbers as tox_conference_get_chatlist\n"
                      " * writes them, counted and written under one lock of the instance.\n"
                      " *\n"
                      " * @param chatlist Room for capacity conference numbers; NULL only with capacity 0.\n"
                      " * @return How many conferences there are; their numbers are written only when that is at most\n"
                      " *   capacity, otherwise chatlist is not touched.\n"
                      " */\n"
                      "size_t tox_khandaq_conference_get_chatlist_bounded(const Tox *tox, uint32_t *chatlist, "
                      "size_t capacity);\n")

# --- tox.c: the save, after tox_get_savedata, sized as tox_get_savedata_size sizes it ---
ORIG_C_SAVEDATA = ("    end_save(savedata);\n"
                   "\n"
                   "    tox_unlock(tox);\n"
                   "}\n")

REPL_C_SAVEDATA = ("    end_save(savedata);\n"
                   "\n"
                   "    tox_unlock(tox);\n"
                   "}\n"
                   "\n"
                   "size_t tox_khandaq_get_savedata_bounded(const Tox *tox, uint8_t *savedata, size_t capacity)\n"
                   "{\n"
                   "    assert(tox != nullptr);\n"
                   "    // KHANDAQ (task 48, bounded reads): the size of tox_get_savedata_size and the write of\n"
                   "    // tox_get_savedata under one lock; the lock is not recursive, so neither of them is called\n"
                   "    // here.\n"
                   "    tox_lock(tox);\n"
                   "    const size_t size = 2 * sizeof(uint32_t)\n"
                   "                        + messenger_size(tox->m)\n"
                   "                        + conferences_size(tox->m->conferences_object)\n"
                   "                        + end_size();\n"
                   "\n"
                   "    if (savedata != nullptr && size <= capacity) {\n"
                   "        memset(savedata, 0, size);\n"
                   "        uint8_t *data = savedata;\n"
                   "        const uint32_t size32 = sizeof(uint32_t);\n"
                   "\n"
                   "        // write cookie\n"
                   "        memset(data, 0, size32);\n"
                   "        data += size32;\n"
                   "        host_to_lendian_bytes32(data, STATE_COOKIE_GLOBAL);\n"
                   "        data += size32;\n"
                   "\n"
                   "        data = messenger_save(tox->m, data);\n"
                   "        data = conferences_save(tox->m->conferences_object, data);\n"
                   "        end_save(data);\n"
                   "    }\n"
                   "\n"
                   "    tox_unlock(tox);\n"
                   "    return size;\n"
                   "}\n")

# --- tox.c: the friends, after tox_self_get_friend_list ---
ORIG_C_FRIENDS = ("        copy_friendlist(tox->m, friend_list, count_friendlist(tox->m));\n"
                  "        tox_unlock(tox);\n"
                  "    }\n"
                  "}\n")

REPL_C_FRIENDS = ("        copy_friendlist(tox->m, friend_list, count_friendlist(tox->m));\n"
                  "        tox_unlock(tox);\n"
                  "    }\n"
                  "}\n"
                  "\n"
                  "size_t tox_khandaq_self_get_friend_list_bounded(const Tox *tox, uint32_t *friend_list, "
                  "size_t capacity)\n"
                  "{\n"
                  "    assert(tox != nullptr);\n"
                  "    // KHANDAQ (task 48, bounded reads): counted and written under one lock.\n"
                  "    tox_lock(tox);\n"
                  "    const uint32_t count = count_friendlist(tox->m);\n"
                  "\n"
                  "    if (friend_list != nullptr && count <= capacity) {\n"
                  "        copy_friendlist(tox->m, friend_list, count);\n"
                  "    }\n"
                  "\n"
                  "    tox_unlock(tox);\n"
                  "    return count;\n"
                  "}\n")

# --- tox.c: the members of a group, after tox_group_get_peerlist ---
ORIG_C_PEERS = ("    copy_peerlist(chat, peerlist);\n"
                "    tox_unlock(tox);\n"
                "\n"
                "    SET_ERROR_PARAMETER(error, TOX_ERR_GROUP_PEER_QUERY_OK);\n"
                "    return;\n"
                "}\n")

REPL_C_PEERS = ("    copy_peerlist(chat, peerlist);\n"
                "    tox_unlock(tox);\n"
                "\n"
                "    SET_ERROR_PARAMETER(error, TOX_ERR_GROUP_PEER_QUERY_OK);\n"
                "    return;\n"
                "}\n"
                "\n"
                "uint32_t tox_khandaq_group_get_peerlist_bounded(const Tox *tox, uint32_t group_number, "
                "uint32_t *peerlist,\n"
                "        uint32_t capacity, Tox_Err_Group_Peer_Query *error)\n"
                "{\n"
                "    assert(tox != nullptr);\n"
                "    // KHANDAQ (task 48, bounded reads): counted and written under one lock; get_group_peercount and\n"
                "    // copy_peerlist take the same members, those the group confirmed.\n"
                "    tox_lock(tox);\n"
                "    const GC_Chat *chat = gc_get_group(tox->m->group_handler, group_number);\n"
                "\n"
                "    if (chat == nullptr) {\n"
                "        SET_ERROR_PARAMETER(error, TOX_ERR_GROUP_PEER_QUERY_GROUP_NOT_FOUND);\n"
                "        tox_unlock(tox);\n"
                "        return 0;\n"
                "    }\n"
                "\n"
                "    const uint32_t count = get_group_peercount(chat);\n"
                "\n"
                "    if (peerlist != nullptr && count <= capacity) {\n"
                "        copy_peerlist(chat, peerlist);\n"
                "    }\n"
                "\n"
                "    tox_unlock(tox);\n"
                "\n"
                "    SET_ERROR_PARAMETER(error, TOX_ERR_GROUP_PEER_QUERY_OK);\n"
                "    return count;\n"
                "}\n")

# --- tox.c: the groups, after tox_group_get_grouplist ---
ORIG_C_GROUPS = ("    copy_grouplist(tox->m->group_handler, grouplist, list_size);\n"
                 "    tox_unlock(tox);\n"
                 "}\n")

REPL_C_GROUPS = ("    copy_grouplist(tox->m->group_handler, grouplist, list_size);\n"
                 "    tox_unlock(tox);\n"
                 "}\n"
                 "\n"
                 "uint32_t tox_khandaq_group_get_grouplist_bounded(const Tox *tox, uint32_t *grouplist, "
                 "uint32_t capacity)\n"
                 "{\n"
                 "    assert(tox != nullptr);\n"
                 "    // KHANDAQ (task 48, bounded reads): counted and written under one lock.\n"
                 "    tox_lock(tox);\n"
                 "    const uint32_t count = gc_count_groups(tox->m->group_handler);\n"
                 "\n"
                 "    if (grouplist != nullptr && count <= capacity) {\n"
                 "        copy_grouplist(tox->m->group_handler, grouplist, count);\n"
                 "    }\n"
                 "\n"
                 "    tox_unlock(tox);\n"
                 "    return count;\n"
                 "}\n")

# --- tox.c: the conferences, after tox_conference_get_chatlist ---
ORIG_C_CONFERENCES = ("    copy_chatlist(tox->m->conferences_object, chatlist, list_size);\n"
                      "    tox_unlock(tox);\n"
                      "}\n")

REPL_C_CONFERENCES = ("    copy_chatlist(tox->m->conferences_object, chatlist, list_size);\n"
                      "    tox_unlock(tox);\n"
                      "}\n"
                      "\n"
                      "size_t tox_khandaq_conference_get_chatlist_bounded(const Tox *tox, uint32_t *chatlist, "
                      "size_t capacity)\n"
                      "{\n"
                      "    assert(tox != nullptr);\n"
                      "    // KHANDAQ (task 48, bounded reads): counted and written under one lock.\n"
                      "    tox_lock(tox);\n"
                      "    const uint32_t count = count_chatlist(tox->m->conferences_object);\n"
                      "\n"
                      "    if (chatlist != nullptr && count <= capacity) {\n"
                      "        copy_chatlist(tox->m->conferences_object, chatlist, count);\n"
                      "    }\n"
                      "\n"
                      "    tox_unlock(tox);\n"
                      "    return count;\n"
                      "}\n")

PATCHES = (
    ("tox.h", ((ORIG_H_SAVEDATA, REPL_H_SAVEDATA), (ORIG_H_FRIENDS, REPL_H_FRIENDS), (ORIG_H_PEERS, REPL_H_PEERS),
               (ORIG_H_GROUPS, REPL_H_GROUPS), (ORIG_H_CONFERENCES, REPL_H_CONFERENCES),)),
    ("tox.c", ((ORIG_C_SAVEDATA, REPL_C_SAVEDATA), (ORIG_C_FRIENDS, REPL_C_FRIENDS), (ORIG_C_PEERS, REPL_C_PEERS),
               (ORIG_C_GROUPS, REPL_C_GROUPS), (ORIG_C_CONFERENCES, REPL_C_CONFERENCES),)),
)


def main(src_dir):
    for name, edits in PATCHES:
        path = os.path.join(src_dir, name)
        src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

        if MARKER in src:
            print("apply_khandaq_bounded_reads: " + path + " already patched")
            continue

        for orig, repl in edits:
            count = src.count(orig)
            if count != 1:
                sys.stderr.write("apply_khandaq_bounded_reads: expected exactly one target in " + path + ", found "
                                 + str(count) + " -- toxcore may have changed; aborting so the build does not ship a"
                                 " JNI library that calls what its toxcore lacks.\n")
                return 1
            src = src.replace(orig, repl, 1)

        open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
        print("apply_khandaq_bounded_reads: patched " + path + " OK")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
