#!/usr/bin/env python3
"""Every copy of toxcore must keep, in a private group, what a member missed while it was away, and give it to the
member when it comes back within 15 minutes.

KHANDAQ (gc away texts, NETWORK.md rule 73). A member of a group sends a packet only to the members it holds then,
and keeps it for each of them until they acknowledge it. A confirmed member it heard nothing from for 58 s was
deleted with what it had not acknowledged (gcc_peer_cleanup()), and what was sent while it was away never went to it;
the clients make up for that only in a public group, from its history. Now, in a private group:
- at the timeout the place of the member's entry in the timeout list keeps what it had not acknowledged, chosen as a
  new handshake chooses it (keep_for_member_away(), keep_unsent_broadcasts());
- while the member is away, each packet of ours to the whole group of the kinds rule 73 names (texts and actions, an
  edit, a delete, a reaction, 02 50, 02 51, 02 68, 02 69, the map of a long text and the moderation) is added there
  (keep_for_members_away(), away_packet_kept()), up to 200 packets and 128 KiB a place and 2 MiB a Tox instance; the
  first packet that does not fit ends what the place takes;
- when the member connects again, all of it goes right after our peer info, in order and at least once
  (send_kept_for_member_away(), send_kept_on_confirm());
- a text that comes again with the first 8 bytes of its author's key and a message id handed on among the last 256
  is acknowledged and not handed on (away_text_seen());
- a ban in a 02 6F of the moderation from a founder or a moderator, or one we send as one, drops what the place of
  that key kept, read as the clients read it (away_read_bans());
- what is kept is freed when it is handed on, when its entry goes stale or is given to another member, when the group
  is no longer private, and with the group (do_gc_away(), away_free()).

Every client is a member of groups, so every client has to carry the change:
- desktop: buildscripts/toxcore/toxcore/group_common.h and group_chats.c, and both amalgamations;
- iOS: local_pod_repo/toxcore (group_common.h, group_chats.m);
- Android: patches/apply_khandaq_gc_away_texts.py, run by circle_scripts/deps.sh on the cloned toxcore for each of
  the 4 ABIs, after the gc join sync patch and before the build, and looked for by
  .github/workflows/android-native-so.yml; a library of Android has the change once its slices are built again by
  those steps and pinned;
- macOS builds toxcore once into a prefix it keeps, and rebuilds it only for a new version in
  scripts/build-macos-deps.sh: that version must name the change, or a Mac built on a kept prefix ships without it.

This check holds the text of the change in every copy and in the Android script, and the lines that make it work,
each where it acts; proves that the Android script turns the desktop's group_common.h and group_chats.c without the
change into exactly those files; keeps the Android wiring, the toxcore test in the desktop build
(auto_tests/group_away_texts_test.c) and the name of the change in the version the macOS build stamps its toxcore
with. Its self-test makes each check catch the mutant made for it, in the files as they are or, while the change is
not made in them, in the files with the change made, and holds that every check of a copy fails on the copy as
toxcore had it.

A built library is checked with --binary. A release build may drop toxcore's log lines, so no log text tells the
change; every copy holds a static text instead (kq_gc_away_texts_marker, BINARY_MARKER), which does nothing at run
time and is read where a member's timeout keeps what it had not acknowledged, so that no linker drops it
(--gc-sections, -dead_strip). A library built from a tree with the change holds it, and one built without it does
not. The files to give it: libtoxcore.2.dylib in Khandaq.app/Contents/Frameworks (macOS), libtoxcore.so.2 in lib/ of
the portable bundle and the .deb (Linux), libtoxcore.dll beside khandaq.exe (Windows), each slice of
libjni-c-toxcore.so (Android), and the executable of the app in the archive or the .ipa, which links toxcore in (iOS;
a Debug build puts it in Khandaq.debug.dylib).

    scripts/check-gc-away-texts.py
    scripts/check-gc-away-texts.py --self-test    # every check must catch the mutant made for it (CI)
    scripts/check-gc-away-texts.py --binary FILE...
"""
from __future__ import annotations

import ast
import re
import subprocess
import sys
import tempfile
from collections.abc import Callable
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

DESKTOP_DIR = "khandaq-desktop/buildscripts/toxcore/toxcore"
IOS_DIR = "khandaq-ios/local_pod_repo/toxcore/toxcore/toxcore"
AMALGAMATION_DIR = "khandaq-desktop/buildscripts/toxcore/amalgamation"

DESKTOP_HEADER = f"{DESKTOP_DIR}/group_common.h"
DESKTOP_FILE = f"{DESKTOP_DIR}/group_chats.c"
IOS_HEADER = f"{IOS_DIR}/group_common.h"
IOS_FILE = f"{IOS_DIR}/group_chats.m"
AMALGAMATION = f"{AMALGAMATION_DIR}/toxcore_amalgamation.c"
AMALGAMATION_NO_TOXAV = f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c"
COPIES = (
    ("desktop", (DESKTOP_HEADER, DESKTOP_FILE)),
    ("desktop amalgamation", (AMALGAMATION,)),
    ("desktop amalgamation (no toxav)", (AMALGAMATION_NO_TOXAV,)),
    ("iOS", (IOS_HEADER, IOS_FILE)),
)

# Android: the script that deps.sh runs on the toxcore it clones, for each ABI, after the gc join sync patch and
# before the build of the ABI (the commit hash it stamps); the native workflow counts its runs and looks for its text
# in group_common.h and group_chats.c of every patched tree.
SCRIPT = "khandaq-android-trifa/patches/apply_khandaq_gc_away_texts.py"
SCRIPT_MARKER = "KHANDAQ (gc away texts"
# The string constants of the script, by edit of EDITS: (toxcore's text, the text with the change).
SCRIPT_EDITS = tuple((f"ORIG_{name}", f"REPL_{name}") for name in (
    "CONN", "TYPES", "CHAT", "SESSION", "ALL_PEERS", "CHAT_ID", "SELF", "CONFIRM", "READERS", "SEEN", "SENT_PRIVATE",
    "RECEIVED_PRIVATE", "SENT", "RECEIVED", "AGAIN", "TIMEOUT", "CLEARED", "AWAY_GROUP", "DO_AWAY", "FREED", "MOST"))
ANDROID_DEPS = "khandaq-android-trifa/circle_scripts/deps.sh"
ANDROID_ABIS = 4
RUN = "python3 /root/work/patches/apply_khandaq_gc_away_texts.py toxcore || exit 1"
PREVIOUS_RUN = "python3 /root/work/patches/apply_khandaq_gc_join_sync.py toxcore || exit 1"
STAMP = "# ------ set c-toxcore git commit hash ------"
# The clone of toxcore that starts the steps of each ABI in deps.sh.
TOXCORE_CLONE = re.compile(r"^cd \$_s_;git clone \S+ c-toxcore$", re.MULTILINE)
NATIVE_WORKFLOW = ".github/workflows/android-native-so.yml"
NATIVE_WIRING = "grep -c apply_khandaq_gc_away_texts.py /root/work/circle_scripts/deps.sh"
NATIVE_LOOK = f"grep -q '{SCRIPT_MARKER}' \"$tree/$g\""
# The look and the files it goes over, together: the loop of another change names the same two files.
NATIVE_LOOP = ("            for g in toxcore/group_common.h toxcore/group_chats.c; do\n"
               f"              if {NATIVE_LOOK}; then\n")

# The text of the marker: in every copy once, and in every library built from one.
BINARY_MARKER = "khandaq-gc-away-texts-1"

MACOS_DEPS = "scripts/build-macos-deps.sh"
MACOS_STAMPS = ("gc-away-texts",)

TEST_DIR = "khandaq-desktop/buildscripts/toxcore/auto_tests"
TEST_LIST = f"{TEST_DIR}/CMakeLists.txt"
TEST = f"{TEST_DIR}/group_away_texts_test.c"
TEST_ENTRY = "auto_test(group_away_texts)"
TEST_COMMENT = ("# KHANDAQ (gc away texts): a member back in a private group within 15 minutes gets what it missed\n"
                "# there, once and in order, unless a ban named it meanwhile.\n")
# The entry of the list that the test's comes after.
TEST_ENTRY_BEFORE = "auto_test(ftv2_stale_accept)\n"

HEADER = "group_common.h"
CHATS = "group_chats.c"

# group_common.h: what a connection knows of the place of its peer.
CONN_AFTER = "    uint16_t    unsent_broadcasts_count;\n"
CONN_FIELDS = """
    /* KHANDAQ (gc away texts, NETWORK.md rule 73): how many of the packets that the place of the peer in the timeout
     * list keeps went on this connection, whether our peer info went on it, and whether a ban named the peer while we
     * held it. */
    uint16_t    away_sent;
    bool        away_info_sent;
    bool        away_banned;
"""

# group_common.h: the limits, the place of a member away, what an instance keeps and what a group keeps.
INSTANCE_LIMIT = "#define GC_AWAY_TEXTS_INSTANCE_BYTES (2 * 1024 * 1024)\n"
TYPES_AFTER = "} GC_TimedOutPeer;\n"
TYPES = """
/* KHANDAQ (gc away texts, NETWORK.md rule 73): what a private group keeps for a member it timed out, in the place of
 * the member's entry in the timeout list, until the member comes back: at most GC_AWAY_TEXTS_PLACE_PACKETS packets
 * and GC_AWAY_TEXTS_PLACE_BYTES bytes a place, and GC_AWAY_TEXTS_INSTANCE_BYTES bytes in the places of all the groups
 * of a Tox instance. A member of a private group remembers the last GC_AWAY_TEXTS_SEEN texts it handed on, each by
 * the first GC_AWAY_TEXTS_SEEN_KEY_SIZE bytes of its author's key and its message id. */
#define GC_AWAY_TEXTS_PLACE_PACKETS 200
#define GC_AWAY_TEXTS_PLACE_BYTES (128 * 1024)
""" + INSTANCE_LIMIT + """#define GC_AWAY_TEXTS_SEEN 256
#define GC_AWAY_TEXTS_SEEN_KEY_SIZE 8
#define GC_AWAY_TEXTS_SEEN_SIZE (GC_AWAY_TEXTS_SEEN_KEY_SIZE + GC_MESSAGE_PSEUDO_ID_SIZE)

/** KHANDAQ (gc away texts): what the place of a member in the timeout list keeps, oldest first. */
typedef struct GC_Away_Place {
    GC_Held_Broadcast *kept;
    uint16_t    count;
    uint32_t    bytes;
    bool        closed;  // takes nothing more: a packet did not fit, a ban named the member, or it was handed on
} GC_Away_Place;

/** KHANDAQ (gc away texts): the bytes the places of all the groups of a Tox instance keep, and the most they may. */
typedef struct GC_Away_Texts {
    uint32_t    used;
    uint32_t    most;  // GC_AWAY_TEXTS_INSTANCE_BYTES; a test may lower it
} GC_Away_Texts;

/** KHANDAQ (gc away texts): what a private group keeps for the members it timed out, by the index of their entries in
 * the timeout list, and the texts it handed on (do_gc_away()). */
typedef struct GC_Away {
    GC_Away_Texts *texts;  // the session's
    GC_Away_Place places[MAX_GC_SAVED_TIMEOUTS];
    uint8_t     seen[GC_AWAY_TEXTS_SEEN][GC_AWAY_TEXTS_SEEN_SIZE];
    uint16_t    seen_next;
    uint16_t    seen_count;
} GC_Away;
"""

CHAT_AFTER = "    bool        flag_exit;  // true if the group will be deleted after the next do_gc() iteration\n"
CHAT_FIELD = """
    /* KHANDAQ (gc away texts, NETWORK.md rule 73): what the group keeps for members away, while it is private. */
    GC_Away     *away;
"""

SESSION_AFTER = "    gc_rejected_cb *rejected;\n"
SESSION_FIELD = """
    /* KHANDAQ (gc away texts, NETWORK.md rule 73): what the groups of the Tox instance keep for members away. */
    GC_Away_Texts away_texts;
"""

# group_chats.c: a packet of ours to the whole group is kept for the members away.
ALL_PEERS = """/** @brief Sends a lossless packet of type and length to all confirmed peers. */
non_null()
static void send_gc_lossless_packet_all_peers(const GC_Chat *chat, const uint8_t *data, uint16_t length, uint8_t type)
{
    for (uint32_t i = 1; i < chat->numpeers; ++i) {
        GC_Connection *gconn = get_gc_connection(chat, i);

        assert(gconn != nullptr);

        if (gconn->confirmed) {
            send_lossless_group_packet(chat, gconn, data, length, type);
        }
    }
"""
KEEP_ADDED = "    keep_for_members_away(chat, data, length, type);\n"
LIMITS = ("    if (!place->closed && place->count < GC_AWAY_TEXTS_PLACE_PACKETS\n"
          "            && length <= GC_AWAY_TEXTS_PLACE_BYTES - place->bytes\n"
          "            && texts->used <= texts->most && length <= texts->most - texts->used) {\n")
# Worded otherwise than the list of the held broadcasts (unsent_packet_goes_again()), whose lines the self-test of
# check-gc-held-broadcasts.py finds by their text.
KINDS = """    switch ((data[sizeof(khandaq_magic)] << 8) | data[sizeof(khandaq_magic) + 1]) {
        case 0x0141:  // an edit
        case 0x0142:  // a delete
        case 0x0143:  // a reaction
        case 0x0250:  // a history key announce
        case 0x0251:  // the signature of a text
        case 0x0268:  // the end of a message (auto-delete)
        case 0x0269:  // the time a text was written
        case 0x026E:  // the map of a long text
        case 0x026F: {  // the moderation
            return true;
        }
"""
AWAY_HELPERS = """\
/** @brief KHANDAQ (gc away texts, NETWORK.md rule 73): what a private group keeps for members away and the texts it
 * handed on (do_gc_away()); null for a public group, which keeps nothing.
 */
non_null()
static GC_Away *away_of(const GC_Chat *chat)
{
    return is_public_chat(chat) ? nullptr : chat->away;
}

/** @brief KHANDAQ (gc away texts): frees what `place` keeps, and counts it off what the groups of the Tox instance
 * keep.
 */
non_null()
static void away_place_free(GC_Away *away, GC_Away_Place *place)
{
    for (uint16_t i = 0; i < place->count; ++i) {
        free(place->kept[i].data);
    }

    free(place->kept);
    away->texts->used -= place->bytes;
    place->kept = nullptr;
    place->count = 0;
    place->bytes = 0;
}

/** @brief KHANDAQ (gc away texts): the place of entry `idx` of the timeout list lets go of what it kept and takes
 * packets again: the entry is given to another member, or cleared.
 */
non_null()
static void away_place_clear(const GC_Chat *chat, size_t idx)
{
    if (chat->away != nullptr) {
        away_place_free(chat->away, &chat->away->places[idx]);
        chat->away->places[idx].closed = false;
    }
}

/** @brief KHANDAQ (gc away texts): the place that holds or takes packets for the member with the encryption public
 * key `key` while it is away, that of its entry in the timeout list; null if there is none.
 */
non_null()
static GC_Away_Place *away_place_of(const GC_Chat *chat, const uint8_t *key)
{
    GC_Away *away = away_of(chat);

    if (away == nullptr) {
        return nullptr;
    }

    for (size_t i = 0; i < MAX_GC_SAVED_TIMEOUTS; ++i) {
        const GC_TimedOutPeer *timeout = &chat->timeout_list[i];
        GC_Away_Place *place = &away->places[i];

        if (timeout->last_seen != 0 && (place->count > 0 || !place->closed)
                && memcmp(timeout->addr.public_key, key, ENC_PUBLIC_KEY_SIZE) == 0) {
            return place;
        }
    }

    return nullptr;
}

/** @brief KHANDAQ (gc away texts): adds the packet of `length` bytes at `data`, of type `packet_type`, to what
 * `place` keeps, which then owns `data`. The first packet that does not fit closes the place, so that the member
 * never gets a packet without the ones sent before it: past GC_AWAY_TEXTS_PLACE_PACKETS packets or
 * GC_AWAY_TEXTS_PLACE_BYTES bytes of the place, past what the groups of the Tox instance may keep, or with no memory.
 */
non_null()
static void away_keep(GC_Away *away, GC_Away_Place *place, uint8_t *data, uint16_t length, uint8_t packet_type)
{
    GC_Away_Texts *texts = away->texts;
    GC_Held_Broadcast *kept = nullptr;

""" + LIMITS + """\
        kept = (GC_Held_Broadcast *)realloc(place->kept, (place->count + 1) * sizeof(GC_Held_Broadcast));
    }

    if (kept == nullptr) {
        place->closed = true;
        free(data);
        return;
    }

    place->kept = kept;
    kept[place->count].data = data;
    kept[place->count].length = length;
    kept[place->count].packet_type = packet_type;
    ++place->count;
    place->bytes += length;
    texts->used += length;
}

/** @brief KHANDAQ (gc away texts): returns true if a packet of ours to the whole group, of type `packet_type` and
 * `length` bytes at `data`, is kept for the members away: a text or an action, and the custom packets of the Khandaq
 * clients that go with a text and that a member away never had. A file chunk and every other packet are not.
 */
non_null()
static bool away_packet_kept(uint8_t packet_type, const uint8_t *data, uint16_t length)
{
    if (length == 0) {
        return false;
    }

    if (packet_type == GP_BROADCAST) {
        // A broadcast starts with its type (make_gc_broadcast_header()).
        return data[0] == GM_PLAIN_MESSAGE || data[0] == GM_ACTION_MESSAGE;
    }

    static const uint8_t khandaq_magic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};

    if (packet_type != GP_CUSTOM_PACKET || length < sizeof(khandaq_magic) + 2
            || memcmp(data, khandaq_magic, sizeof(khandaq_magic)) != 0) {
        return false;
    }

    // The version, then the packet id: 0x0141 is packet 0x41 of version 1.
""" + KINDS + """
        default: {
            return false;
        }
    }
}

/** @brief KHANDAQ (gc away texts, NETWORK.md rule 73): keeps a packet of ours to the whole group (away_packet_kept())
 * for each member away from a private group: one in the timeout list that we do not hold confirmed, whose place still
 * takes packets. It goes to the member when it comes back (send_kept_for_member_away()).
 */
non_null()
static void keep_for_members_away(const GC_Chat *chat, const uint8_t *data, uint16_t length, uint8_t packet_type)
{
    GC_Away *away = away_of(chat);

    if (away == nullptr || !away_packet_kept(packet_type, data, length)) {
        return;
    }

    for (size_t i = 0; i < MAX_GC_SAVED_TIMEOUTS; ++i) {
        const GC_TimedOutPeer *timeout = &chat->timeout_list[i];
        GC_Away_Place *place = &away->places[i];

        if (timeout->last_seen == 0 || place->closed
                || get_peer_number_of_enc_pk(chat, timeout->addr.public_key, true) != -1) {
            continue;
        }

        uint8_t *copy = (uint8_t *)malloc(length);

        if (copy == nullptr) {
            place->closed = true;
            continue;
        }

        memcpy(copy, data, length);
        away_keep(away, place, copy, length, packet_type);
    }
}

"""
ALL_PEERS_KEEP = """
    // KHANDAQ (gc away texts): and keeps it for the members away from a private group.
""" + KEEP_ADDED

# group_chats.c: what was kept goes right after our peer info, and once we have confirmed the member it is let go of.
# The texts the Android script of the held broadcasts puts into group_chats.c stay whole (check-gc-held-broadcasts.py):
# send_kept_for_member_away() is declared before them, and defined and called after them.
GC_CHAT_ID = """void gc_get_chat_id(const GC_Chat *chat, uint8_t *dest)
{
    if (dest != nullptr) {
        memcpy(dest, get_chat_id(chat->chat_public_key), CHAT_ID_SIZE);
    }
}
"""
SEND_KEPT_DECLARED = """
/** @brief KHANDAQ (gc away texts): defined after send_self_to_peer(), which calls it. */
non_null()
static void send_kept_for_member_away(const GC_Chat *chat, GC_Connection *gconn);
"""
SEND_KEPT = """
/** @brief KHANDAQ (gc away texts, NETWORK.md rule 73): sends the peer of `gconn` what its place in the timeout list
 * kept while it was away, right after our peer info and what a new handshake kept (send_unsent_broadcasts()), in the
 * order it was sent: the peer has confirmed us when it comes to it, so it hands the texts on at once and in order.
 * What went on this connection before does not go again on it. A packet goes only while the send array has room for
 * all of it, and once one does not, the rest do not either. Once we have confirmed the peer, the place lets go of
 * what it kept; until then it keeps all of it, so that a connection that ends before sends it all on the next one.
 */
non_null()
static void send_kept_for_member_away(const GC_Chat *chat, GC_Connection *gconn)
{
    gconn->away_info_sent = true;
    GC_Away_Place *place = away_place_of(chat, get_enc_key(gconn->addr.public_key));

    if (place == nullptr) {
        return;
    }

    uint16_t sent = gconn->away_sent;

    while (sent < place->count && lossless_packet_slots(place->kept[sent].length) <= free_send_array_slots(gconn)
            && send_lossless_group_packet(chat, gconn, place->kept[sent].data, place->kept[sent].length,
                                          place->kept[sent].packet_type)) {
        ++sent;
    }

    if (sent < place->count) {
        LOGGER_WARNING(chat->log, "Sent %u of %u packets kept for a member away", sent, place->count);
    }

    gconn->away_sent = sent;

    if (gconn->confirmed) {
        away_place_free(chat->away, place);
        place->closed = true;
    }
}
"""
SELF_SENT = """    // KHANDAQ (gc held broadcasts): see send_unsent_broadcasts().
    if (ret) {
        send_unsent_broadcasts(chat, gconn);
    }
"""
SEND_KEPT_CALL = """    // KHANDAQ (gc away texts): see send_kept_for_member_away().
    if (ret) {
        send_kept_for_member_away(chat, gconn);
    }
"""
SELF_END = """
    return ret;
}
"""
INFO_REQUEST_DOC = "\n/** @brief Handles a peer info request packet.\n"

# group_chats.c: a member we are about to confirm gets what was kept before anything else we send it. The texts the
# Android script of the held broadcasts puts there stay whole: the call comes right before them.
ON_CONFIRM = """\
/** @brief KHANDAQ (gc away texts, NETWORK.md rule 73): called right before we confirm the peer of `gconn`, which then
 * gets what its place in the timeout list kept before anything else we send it: what was added since our peer info
 * went on this connection, or, if it has not gone yet, our peer info at once with all of it after it. Once our peer
 * info went, the place lets go of what it kept, as for a peer we have confirmed (send_kept_for_member_away()).
 */
non_null()
static void send_kept_on_confirm(const GC_Chat *chat, GC_Connection *gconn)
{
    GC_Away_Place *place = away_place_of(chat, get_enc_key(gconn->addr.public_key));

    if (place == nullptr) {
        return;
    }

    if (gconn->away_info_sent) {
        send_kept_for_member_away(chat, gconn);
    } else if (place->count > 0) {
        send_self_to_peer(chat, gconn);
    }

    if (gconn->away_info_sent || place->count == 0) {
        away_place_free(chat->away, place);
        place->closed = true;
    }
}
"""
INFO_TAKEN = """    free(peer_info);

"""
CONFIRMING = """    const bool was_confirmed = gconn->confirmed;
    gconn->confirmed = true;
"""
ON_CONFIRM_CALL = "        send_kept_on_confirm(chat, gconn);\n"
ON_CONFIRM_HOOK = """\
    // KHANDAQ (gc away texts): the peer is confirmed right below, and gets what was kept for it first; see
    // send_kept_on_confirm().
    if (!gconn->confirmed) {
""" + ON_CONFIRM_CALL + """    }

"""

# group_chats.c: a copy of a text handed on before is not handed on again; the bans of a 02 6F are read.
MESSAGE_DOC = "/** @brief Handles a message broadcast.\n"
VALID_BAN = ("        if (entry[0] != 0x01 || memcmp(key, zeros, sizeof(zeros)) == 0 || at == 0 || anchor[0] != 0x00\n"
             "                || memcmp(anchor + 1, zeros, sizeof(zeros)) != 0) {\n")
BANS_LENGTH = "    if (count > 18 || length != header_size + count * entry_size) {\n"
READERS = """\
/** @brief KHANDAQ (gc away texts, NETWORK.md rule 73): returns true if this private group handed on a text with the
 * message id at `data` from the author with the encryption public key `author_key` among its last
 * GC_AWAY_TEXTS_SEEN texts, and otherwise counts it among them. What is kept for a member away goes to it at least
 * once: a copy whose acknowledgement was lost comes again with the same id, and is acknowledged and not handed on.
 */
non_null()
static bool away_text_seen(const GC_Chat *chat, const uint8_t *author_key, const uint8_t *data)
{
    GC_Away *away = away_of(chat);

    if (away == nullptr) {
        return false;
    }

    uint8_t text[GC_AWAY_TEXTS_SEEN_SIZE];
    memcpy(text, author_key, GC_AWAY_TEXTS_SEEN_KEY_SIZE);
    memcpy(text + GC_AWAY_TEXTS_SEEN_KEY_SIZE, data, GC_MESSAGE_PSEUDO_ID_SIZE);

    for (uint16_t i = 0; i < away->seen_count; ++i) {
        if (memcmp(away->seen[i], text, sizeof(text)) == 0) {
            return true;
        }
    }

    memcpy(away->seen[away->seen_next], text, sizeof(text));
    away->seen_next = (away->seen_next + 1) % GC_AWAY_TEXTS_SEEN;

    if (away->seen_count < GC_AWAY_TEXTS_SEEN) {
        ++away->seen_count;
    }

    return false;
}

/** @brief KHANDAQ (gc away texts, NETWORK.md rule 73): reads the bans in a 02 6F of the moderation of the Khandaq
 * clients (GROUP-MODERATION.md rules 17 to 20) of `length` bytes at `data`, sent by a founder or a moderator, as the
 * clients read them: one whose length is not that of its count of entries is dropped, and an entry that is not a
 * whole ban (kind 01, a key and a time not 0, anchor kind 00 and an anchor of zeros) is passed over. The place of a
 * banned key in the timeout list lets go of what it kept and takes nothing more, and a banned member we hold keeps
 * nothing at its timeout. An unban brings nothing back.
 */
non_null()
static void away_read_bans(const GC_Chat *chat, const uint8_t *data, uint16_t length)
{
    static const uint8_t khandaq_magic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
    static const uint8_t zeros[ENC_PUBLIC_KEY_SIZE] = {0};
    // magic | 02 | 6F | flags u8 | n u8 | n entries, n up to 18; an entry is kind u8 | key (32) | at u64 |
    // anchor kind u8 | anchor (32).
    const uint16_t header_size = sizeof(khandaq_magic) + 4;
    const uint16_t entry_size = 1 + ENC_PUBLIC_KEY_SIZE + sizeof(uint64_t) + 1 + sizeof(zeros);
    GC_Away *away = away_of(chat);

    if (away == nullptr || length < header_size || memcmp(data, khandaq_magic, sizeof(khandaq_magic)) != 0
            || data[6] != 0x02 || data[7] != 0x6F) {
        return;
    }

    const uint8_t count = data[9];

""" + BANS_LENGTH + """        return;
    }

    for (uint8_t k = 0; k < count; ++k) {
        const uint8_t *entry = data + header_size + k * entry_size;
        const uint8_t *key = entry + 1;
        const uint8_t *anchor = key + ENC_PUBLIC_KEY_SIZE + sizeof(uint64_t);
        uint64_t at;
        net_unpack_u64(key + ENC_PUBLIC_KEY_SIZE, &at);

""" + VALID_BAN + """            continue;
        }

        for (size_t i = 0; i < MAX_GC_SAVED_TIMEOUTS; ++i) {
            if (chat->timeout_list[i].last_seen != 0
                    && memcmp(chat->timeout_list[i].addr.public_key, key, ENC_PUBLIC_KEY_SIZE) == 0) {
                away_place_free(away, &away->places[i]);
                away->places[i].closed = true;
            }
        }

        const int peer_number = get_peer_number_of_enc_pk(chat, key, false);
        GC_Connection *gconn = peer_number > 0 ? get_gc_connection(chat, peer_number) : nullptr;

        if (gconn != nullptr) {
            gconn->away_banned = true;
        }
    }
}

"""
MESSAGE_ID = """    uint32_t pseudo_msg_id;
    net_unpack_u32(data, &pseudo_msg_id);

"""
SEEN_CHECK = "    if (away_text_seen(chat, get_enc_key(peer->gconn.addr.public_key), data)) {\n"
SEEN = """    // KHANDAQ (gc away texts): see away_text_seen().
""" + SEEN_CHECK + """        return 0;
    }

"""
MESSAGE_CB = "    if (c->message != nullptr) {\n"

SEND_PRIVATE = """    if (lossless) {
        ret = send_lossless_group_packet(chat, gconn, message, length, GP_CUSTOM_PRIVATE_PACKET);
"""
READ_SENT_PRIVATE = """        if (gc_get_self_role(chat) <= GR_MODERATOR) {
            away_read_bans(chat, message, length);
"""
SENT_PRIVATE = """
        // KHANDAQ (gc away texts): see away_read_bans().
""" + READ_SENT_PRIVATE + """        }
"""
IGNORED = """    if (peer->ignore || peer->role >= GR_OBSERVER) {
        return 0;
    }

"""
READ_RECEIVED = """    if (peer->role <= GR_MODERATOR) {
        away_read_bans(chat, data, length);
"""
RECEIVED = """    // KHANDAQ (gc away texts): see away_read_bans().
""" + READ_RECEIVED + """    }

"""
PRIVATE_CB = "    if (c->custom_private_packet != nullptr) {\n"
CUSTOM_CB = "    if (c->custom_packet != nullptr) {\n"
SEND_ALL = """    if (lossless) {
        send_gc_lossless_packet_all_peers(chat, data, length, GP_CUSTOM_PACKET);
"""
READ_SENT = """        if (gc_get_self_role(chat) <= GR_MODERATOR) {
            away_read_bans(chat, data, length);
"""
SENT = """
        // KHANDAQ (gc away texts): see away_read_bans(); after the packet is kept for the members away, so that a
        // banned one lets go of it too.
""" + READ_SENT + """        }
"""

# group_chats.c: a connection that starts again gets all that the place keeps after our next peer info. The texts the
# Android script of the held broadcasts puts into handle_gc_handshake_request() stay whole: the reset comes once the
# request is taken, after them.
REQUEST_TAKEN = """    GC_Connection *gconn = get_gc_connection(chat, peer_number);

    if (gconn == nullptr) {
        LOGGER_DEBUG(chat->log, "Peer connection invalid");
        return -1;
    }

"""
REQUEST_IP_PORT = "    gcc_set_ip_port(gconn, ipp);\n"
RESET = "    gconn->away_sent = 0;\n"
AGAIN = """\
    // KHANDAQ (gc away texts): on a new connection of the peer, all that its place in the timeout list keeps goes
    // after our next peer info (send_kept_for_member_away()), what went on an old one too.
""" + RESET + """    gconn->away_info_sent = false;

"""

# group_chats.c: the timeout keeps what the member had not acknowledged.
MARKER_TEXT = f"    __attribute__((used)) static const char kq_gc_away_texts_marker[] = \"{BINARY_MARKER}\";\n"
MARKER_READ = "    (void)*(const volatile char *)kq_gc_away_texts_marker;\n"
BANNED = "    if (gconn->away_banned) {\n"
KEEP_AT_TIMEOUT = "    keep_for_member_away(chat, idx, gconn);\n"
CLEAR_GIVEN = "    away_place_clear(chat, idx);\n"
TIMEOUT_HEAD = "static void add_gc_peer_timeout_list(GC_Chat *chat, GC_Connection *gconn)\n"
TIMEOUT_LIST = """/** @brief Adds `gconn` to the group timeout list. */
non_null()
static void add_gc_peer_timeout_list(GC_Chat *chat, const GC_Connection *gconn)
{
    const size_t idx = chat->timeout_list_index;
    const uint64_t tm = mono_time_get(chat->mono_time);

    copy_gc_saved_peer(chat->rng, gconn, &chat->timeout_list[idx].addr);

    chat->timeout_list[idx].last_seen = tm;
    chat->timeout_list[idx].last_reconn_try = 0;
    chat->timeout_list_index = (idx + 1) % MAX_GC_SAVED_TIMEOUTS;
}

non_null(1, 2) nullable(3)
static void do_peer_delete(const GC_Session *c, GC_Chat *chat, void *userdata)
{
    for (uint32_t i = 1; i < chat->numpeers; ++i) {
        const GC_Connection *gconn = get_gc_connection(chat, i);
"""
TIMEOUT_KEEP = """\
/** @brief KHANDAQ (gc away texts, NETWORK.md rule 73): in a private group, the place of entry `idx` of the timeout
 * list, just given to the member of `gconn`, keeps what the member had not acknowledged, chosen as a new handshake
 * chooses it (keep_unsent_broadcasts()), oldest first, as far as it fits. What another entry of the same key kept is
 * let go of. A member a ban named while we held it keeps nothing, and its place takes nothing.
 */
non_null()
static void keep_for_member_away(GC_Chat *chat, size_t idx, GC_Connection *gconn)
{
    // KHANDAQ (gc away texts): the text does nothing at run time: scripts/check-gc-away-texts.py --binary tells a
    // library built with the change by it, and it is read so that no linker drops it.
""" + MARKER_TEXT + MARKER_READ + """
    GC_Away *away = away_of(chat);

    if (away == nullptr) {
        return;
    }

    for (size_t i = 0; i < MAX_GC_SAVED_TIMEOUTS; ++i) {
        if (i != idx && chat->timeout_list[i].last_seen != 0
                && memcmp(chat->timeout_list[i].addr.public_key, chat->timeout_list[idx].addr.public_key,
                          ENC_PUBLIC_KEY_SIZE) == 0) {
            away_place_free(away, &away->places[i]);
            away->places[i].closed = true;
        }
    }

    GC_Away_Place *place = &away->places[idx];

""" + BANNED + """        place->closed = true;
        return;
    }

    keep_unsent_broadcasts(chat->log, gconn);

    GC_Held_Broadcast *unsent = gconn->unsent_broadcasts;
    const uint16_t count = gconn->unsent_broadcasts_count;
    gconn->unsent_broadcasts = nullptr;
    gconn->unsent_broadcasts_count = 0;

    for (uint16_t i = 0; i < count; ++i) {
        away_keep(away, place, unsent[i].data, unsent[i].length, unsent[i].packet_type);
    }

    free(unsent);
}

/** @brief Adds `gconn` to the group timeout list. */
non_null()
""" + TIMEOUT_HEAD + """{
    const size_t idx = chat->timeout_list_index;
    const uint64_t tm = mono_time_get(chat->mono_time);

    // KHANDAQ (gc away texts): see keep_for_member_away().
""" + CLEAR_GIVEN + """
    copy_gc_saved_peer(chat->rng, gconn, &chat->timeout_list[idx].addr);

    chat->timeout_list[idx].last_seen = tm;
    chat->timeout_list[idx].last_reconn_try = 0;
    chat->timeout_list_index = (idx + 1) % MAX_GC_SAVED_TIMEOUTS;

""" + KEEP_AT_TIMEOUT + """}

non_null(1, 2) nullable(3)
static void do_peer_delete(const GC_Session *c, GC_Chat *chat, void *userdata)
{
    for (uint32_t i = 1; i < chat->numpeers; ++i) {
        GC_Connection *gconn = get_gc_connection(chat, i);
"""

# group_chats.c: an entry cleared lets go of what its place kept.
STALE = """        if (mono_time_is_timeout(chat->mono_time, timeout->last_seen, GC_TIMED_OUT_STALE_TIMEOUT)
                || get_peer_number_of_enc_pk(chat, timeout->addr.public_key, true) != -1) {
"""
CLEAR_STALE = "            away_place_clear(chat, i);\n"
CLEARED = """\
            // KHANDAQ (gc away texts): the member is back, and has what its place kept, or 15 minutes passed.
""" + CLEAR_STALE

# group_chats.c: a private group gets its places and table, which a group no longer private and a group gone free.
# The text the Android script of the deferred invite puts before do_gc() stays whole (check-gc-deferred-invite.py):
# they come after do_timed_out_reconn(), before it.
RECONN_END = """    chat->last_timed_out_reconn_try = curr_time;
}
"""
AWAY_GROUP = """
/** @brief KHANDAQ (gc away texts): frees what `chat` keeps for members away and the texts it handed on. */
non_null()
static void away_free(GC_Chat *chat)
{
    if (chat->away == nullptr) {
        return;
    }

    for (size_t i = 0; i < MAX_GC_SAVED_TIMEOUTS; ++i) {
        away_place_free(chat->away, &chat->away->places[i]);
    }

    free(chat->away);
    chat->away = nullptr;
}

/** @brief KHANDAQ (gc away texts, NETWORK.md rule 73): a private group gets what it keeps for members away and the
 * table of the texts it handed on; a group that is no longer private lets go of them.
 */
non_null()
static void do_gc_away(GC_Session *c, GC_Chat *chat)
{
    if (is_public_chat(chat)) {
        away_free(chat);
    } else if (chat->away == nullptr) {
        chat->away = (GC_Away *)calloc(1, sizeof(GC_Away));

        if (chat->away != nullptr) {
            chat->away->texts = &c->away_texts;
        }
    }
}
"""
CONNECTED = """        if (chat->connection_state == CS_CONNECTED) {
            do_gc_ping_and_key_rotation(chat);
            do_timed_out_reconn(chat);
        }
"""
DO_AWAY = "        do_gc_away(c, chat);  // KHANDAQ (gc away texts)\n"
CLEANUP = """    gcc_cleanup(chat);

    if (chat->group != nullptr) {
"""
FREED = """    // KHANDAQ (gc away texts): see do_gc_away().
    away_free(chat);

"""
NEW_SESSION_FIELDS = """    c->messenger = m;
    c->announces_list = m->group_announce;
"""
MOST = "    c->away_texts.most = GC_AWAY_TEXTS_INSTANCE_BYTES;  // KHANDAQ (gc away texts)\n"

# The edits of the change, the same in every copy: (file, what, the text toxcore had, the text with the change).
EDITS = (
    (HEADER, "what a connection knows of the place of its peer", CONN_AFTER, CONN_AFTER + CONN_FIELDS),
    (HEADER, "the limits and the places of members away", TYPES_AFTER, TYPES_AFTER + TYPES),
    (HEADER, "what a group keeps for members away", CHAT_AFTER, CHAT_AFTER + CHAT_FIELD),
    (HEADER, "what a Tox instance keeps for members away", SESSION_AFTER, SESSION_AFTER + SESSION_FIELD),
    (CHATS, "a packet of ours to the whole group is kept for the members away", ALL_PEERS,
     AWAY_HELPERS + ALL_PEERS + ALL_PEERS_KEEP),
    (CHATS, "what was kept goes after our peer info, by a function declared before", GC_CHAT_ID,
     GC_CHAT_ID + SEND_KEPT_DECLARED),
    (CHATS, "our peer info is followed by what was kept, and a member we confirm gets it first",
     SELF_SENT + SELF_END + INFO_REQUEST_DOC,
     SELF_SENT + "\n" + SEND_KEPT_CALL + SELF_END + SEND_KEPT + "\n" + ON_CONFIRM + INFO_REQUEST_DOC),
    (CHATS, "what was kept goes as the member is confirmed", INFO_TAKEN + CONFIRMING,
     INFO_TAKEN + ON_CONFIRM_HOOK + CONFIRMING),
    (CHATS, "texts handed on are known, and bans are read", MESSAGE_DOC, READERS + MESSAGE_DOC),
    (CHATS, "a copy of a text handed on before is not handed on", MESSAGE_ID + MESSAGE_CB,
     MESSAGE_ID + SEEN + MESSAGE_CB),
    (CHATS, "a 02 6F we send to one peer as a manager is read", SEND_PRIVATE, SEND_PRIVATE + SENT_PRIVATE),
    (CHATS, "a 02 6F from a manager to us alone is read", IGNORED + PRIVATE_CB, IGNORED + RECEIVED + PRIVATE_CB),
    (CHATS, "a 02 6F we send to the group as a manager is read", SEND_ALL, SEND_ALL + SENT),
    (CHATS, "a 02 6F from a manager to the group is read", IGNORED + CUSTOM_CB, IGNORED + RECEIVED + CUSTOM_CB),
    (CHATS, "a connection that starts again gets all that was kept", REQUEST_TAKEN + REQUEST_IP_PORT,
     REQUEST_TAKEN + AGAIN + REQUEST_IP_PORT),
    (CHATS, "the timeout keeps what the member had not acknowledged", TIMEOUT_LIST, TIMEOUT_KEEP),
    (CHATS, "an entry cleared lets go of what its place kept", STALE, STALE + CLEARED),
    (CHATS, "a private group gets its places, and lets go of them when it is public", RECONN_END,
     RECONN_END + AWAY_GROUP),
    (CHATS, "do_gc() gives a group its places or takes them", CONNECTED, CONNECTED + "\n" + DO_AWAY),
    (CHATS, "what was kept is freed with the group", CLEANUP, FREED + CLEANUP),
    (CHATS, "a Tox instance keeps at most GC_AWAY_TEXTS_INSTANCE_BYTES", NEW_SESSION_FIELDS, NEW_SESSION_FIELDS + MOST),
)

# The lines the change works by: (what, the text, how many times it is in every copy).
ESSENTIALS = (
    ("an instance keeps at most 2 MiB for members away", INSTANCE_LIMIT, 1),
    ("a place keeps at most 200 packets", "#define GC_AWAY_TEXTS_PLACE_PACKETS 200\n", 1),
    ("a place keeps at most 128 KiB", "#define GC_AWAY_TEXTS_PLACE_BYTES (128 * 1024)\n", 1),
    ("a member remembers the last 256 texts it handed on", "#define GC_AWAY_TEXTS_SEEN 256\n", 1),
    ("a packet of ours to the whole group is kept for the members away", KEEP_ADDED, 1),
    ("a place takes a packet only within its limits and those of the instance", LIMITS, 1),
    ("only texts, actions and the custom packets that go with a text are kept for the members away", KINDS, 1),
    ("what was kept goes after our peer info", SEND_KEPT_CALL, 1),
    ("a member just confirmed gets what was kept for it first", ON_CONFIRM_CALL, 1),
    ("a copy of a text handed on before is not handed on", SEEN_CHECK, 1),
    ("a 02 6F from a founder or a moderator is read, to the group or to us alone", READ_RECEIVED, 2),
    ("a 02 6F we send to the group as a founder or a moderator is read", READ_SENT, 1),
    ("a 02 6F we send to one peer as a founder or a moderator is read", READ_SENT_PRIVATE, 1),
    ("a 02 6F of a length other than its count of entries gives is not read", BANS_LENGTH, 1),
    ("only a whole ban drops what was kept", VALID_BAN, 1),
    ("a member a ban named while we held it keeps nothing", BANNED, 1),
    ("a connection that starts again gets all that was kept", RESET, 1),
    ("the timeout keeps what the member had not acknowledged", KEEP_AT_TIMEOUT, 1),
    ("an entry given to another member lets go of what its place kept", CLEAR_GIVEN, 1),
    ("an entry cleared lets go of what its place kept", CLEAR_STALE, 1),
    ("a private group gets its places, and a public one lets go of them", DO_AWAY, 1),
    ("what was kept is freed with the group", FREED, 1),
    ("an instance keeps at most GC_AWAY_TEXTS_INSTANCE_BYTES", MOST, 1),
    ("the text that tells a library built with the change (--binary)", MARKER_TEXT, 1),
    ("the marker is read, so that no linker drops it", MARKER_READ, 1),
)

SELF_HEAD = "static bool send_self_to_peer(const GC_Chat *chat, GC_Connection *gconn)\n"
INFO_HEAD = ("static int handle_gc_peer_info_response(const GC_Session *c, GC_Chat *chat, uint32_t peer_number,\n")
MESSAGE_HEAD = ("static int handle_gc_message(const GC_Session *c, const GC_Chat *chat, const GC_Peer *peer, "
                "const uint8_t *data,\n")
SEND_HEAD = "int gc_send_custom_packet(const GC_Chat *chat, bool lossless, const uint8_t *data, uint16_t length)\n"

# Where each acts: (what, function head, the text that comes first, the text after it).
ORDER = (
    ("what was kept goes after what a new handshake kept, which goes after our peer info", SELF_HEAD,
     "        send_unsent_broadcasts(chat, gconn);\n", "        send_kept_for_member_away(chat, gconn);\n"),
    ("a member gets what was kept once its peer info is taken", INFO_HEAD,
     "    if (peer_update(chat, peer_info, peer_number) == -1) {\n", ON_CONFIRM_CALL),
    ("a member gets what was kept before anything we send it once it is confirmed", INFO_HEAD, ON_CONFIRM_CALL,
     "    gconn->confirmed = true;\n"),
    ("a copy of a text is dropped before the client gets it", MESSAGE_HEAD, SEEN_CHECK, MESSAGE_CB),
    ("a 02 6F we send is read after it is kept for the members away", SEND_HEAD,
     "        send_gc_lossless_packet_all_peers(chat, data, length, GP_CUSTOM_PACKET);\n", READ_SENT),
    ("an entry lets go of what its place kept before it is given to another member", TIMEOUT_HEAD, CLEAR_GIVEN,
     "    copy_gc_saved_peer(chat->rng, gconn, &chat->timeout_list[idx].addr);\n"),
    ("the timeout keeps what the member had not acknowledged once its entry is made", TIMEOUT_HEAD,
     "    chat->timeout_list_index = (idx + 1) % MAX_GC_SAVED_TIMEOUTS;\n", KEEP_AT_TIMEOUT),
)

Read = Callable[[str], "str | None"]


def edits_of(rel: str) -> list[tuple[str, str, str, str]]:
    """The edits made in the file `rel`: those of its own file, or all of them in an amalgamation."""
    if rel.endswith(HEADER):
        return [edit for edit in EDITS if edit[0] == HEADER]
    if rel.endswith(("group_chats.c", "group_chats.m")):
        return [edit for edit in EDITS if edit[0] == CHATS]
    return list(EDITS)


def check_copy(label: str, text: str) -> list[str]:
    problems = []
    for what, line, times in ESSENTIALS:
        if text.count(line) != times:
            problems.append(f"{label}: {what}: expected {times} time(s), found {text.count(line)}")
    for file_name, what, original, changed in EDITS:
        if text.count(changed) != 1:
            problems.append(f"{label}: {what} ({file_name}) differs from the text of the change (found "
                            f"{text.count(changed)} copies of it)")
        if original in text.replace(changed, ""):
            problems.append(f"{label}: {what} ({file_name}): the text is still as toxcore had it")
    for what, head, first, later in ORDER:
        start = text.find(head)
        at = text.find(first, start) if start >= 0 else -1
        after = text.find(later, start) if start >= 0 else -1
        if not 0 <= start < at < after:
            problems.append(f"{label}: {what}: not so in the text")
    return problems


def checks_per_copy() -> int:
    return len(ESSENTIALS) + 2 * len(EDITS) + len(ORDER)


def check_copies(read: Read) -> list[str]:
    problems: list[str] = []
    for label, rels in COPIES:
        texts = [read(rel) for rel in rels]
        missing = [rel for rel, text in zip(rels, texts) if text is None]
        if missing:
            problems += [f"{label}: {rel} is missing" for rel in missing]
            continue
        problems += check_copy(label, "".join(text or "" for text in texts))
    return problems


def macos_versions(deps: str) -> list[str]:
    return re.findall(r'"toxcore ([^" ]+)"', deps)


def script_constants(text: str, names: tuple[str, ...]) -> dict[str, str]:
    """The string constants `names` of the Android script, read without running it; one it lacks is left out."""
    found: dict[str, str] = {}
    try:
        body = ast.parse(text).body
    except SyntaxError:
        return found
    for node in body:
        if (isinstance(node, ast.Assign) and len(node.targets) == 1 and isinstance(node.targets[0], ast.Name)
                and node.targets[0].id in names):
            try:
                value = ast.literal_eval(node.value)
            except ValueError:
                continue
            if isinstance(value, str):
                found[node.targets[0].id] = value
    return found


def check_android(read: Read) -> list[str]:
    """The Android script makes the text of each edit as the copies have it; deps.sh runs it once for every ABI,
    after the gc join sync patch and before the build; the native workflow counts it and looks for its text in
    group_common.h and group_chats.c of every patched tree."""
    problems = []
    script = read(SCRIPT)
    if script is None:
        problems.append(f"Android: {SCRIPT} is missing")
    else:
        constants = script_constants(script, tuple(name for pair in SCRIPT_EDITS for name in pair))
        for (_file_name, what, original, changed), (orig_name, repl_name) in zip(EDITS, SCRIPT_EDITS):
            if constants.get(orig_name) != original or constants.get(repl_name) != changed:
                problems.append(f"Android: {what}: {SCRIPT} makes another text than the copies ({orig_name}, "
                                f"{repl_name})")
    android_deps = read(ANDROID_DEPS)
    if android_deps is None:
        problems.append(f"Android: {ANDROID_DEPS} is missing")
    else:
        sites = android_deps.count(RUN)
        if sites != ANDROID_ABIS:
            problems.append(f"Android: {ANDROID_DEPS} runs the gc away texts patch at {sites} site(s), expected one "
                            f"per ABI ({ANDROID_ABIS})")
        # The steps of an ABI start where it clones toxcore and end where the next one does: the run goes once in
        # each, after the gc join sync patch of the same ABI, as the desktop files were made, and before its build,
        # so that the slices of a build carry the change.
        starts = [found.start() for found in TOXCORE_CLONE.finditer(android_deps)]
        if len(starts) != ANDROID_ABIS:
            problems.append(f"Android: {ANDROID_DEPS} clones toxcore {len(starts)} time(s), expected one per ABI "
                            f"({ANDROID_ABIS})")
        for k, start in enumerate(starts):
            steps = android_deps[start:starts[k + 1] if k + 1 < len(starts) else len(android_deps)]
            runs, previous = steps.count(RUN), steps.count(PREVIOUS_RUN)
            if runs != 1 or previous != 1 or STAMP not in steps:
                problems.append(f"Android: ABI {k + 1} of {ANDROID_DEPS} runs the gc away texts patch {runs} "
                                f"time(s) and the gc join sync patch {previous} time(s), expected once each, before "
                                "the commit hash of its toxcore is stamped")
            elif steps.index(RUN) < steps.index(PREVIOUS_RUN):
                problems.append(f"Android: ABI {k + 1} of {ANDROID_DEPS} runs the gc away texts patch before its gc "
                                "join sync patch")
            elif steps.index(STAMP) < steps.index(RUN):
                problems.append(f"Android: ABI {k + 1} of {ANDROID_DEPS} runs the gc away texts patch after the "
                                "toxcore of the ABI is stamped and built")
    workflow = read(NATIVE_WORKFLOW) or ""
    if NATIVE_WIRING not in workflow or NATIVE_LOOP not in workflow:
        problems.append(f"Android: {NATIVE_WORKFLOW} does not count the gc away texts patch in deps.sh and look for "
                        "it in group_common.h and group_chats.c of the patched trees")
    return problems


def check_android_script() -> list[str]:
    """The Android script, run as deps.sh runs it, turns the desktop's group_common.h and group_chats.c without the
    change into them."""
    desktop: dict[str, str] = {}
    with tempfile.TemporaryDirectory() as tmp:
        tree = Path(tmp) / "toxcore"
        tree.mkdir()
        for rel in (DESKTOP_HEADER, DESKTOP_FILE):
            name = rel.rsplit("/", 1)[1]
            desktop[name] = (ROOT / rel).read_text(encoding="utf-8")
            original = desktop[name]
            for _file_name, _what, toxcore_text, changed in reversed(edits_of(rel)):
                original = original.replace(changed, toxcore_text)
            if SCRIPT_MARKER in original:
                return [f"Android: cannot take the change out of the desktop {name} to compare"]
            (tree / name).write_text(original, encoding="utf-8")
        result = subprocess.run([sys.executable, "-I", str(ROOT / SCRIPT), str(tree)], capture_output=True,
                                text=True, check=False)
        if result.returncode != 0:
            return [f"Android: {SCRIPT} failed on the desktop {HEADER} and {CHATS} without the change: "
                    f"{result.stderr.strip()}"]
        return [f"Android: {SCRIPT} does not produce the desktop {name}, so a member back in a private group on "
                "Android would miss what was sent while it was away, or get it otherwise"
                for name, text in desktop.items() if (tree / name).read_text(encoding="utf-8") != text]


def check_macos_stamp(read: Read) -> list[str]:
    """The version the macOS build stamps its toxcore with names the change, so a kept prefix is rebuilt."""
    deps = read(MACOS_DEPS)
    if deps is None:
        return [f"macOS: {MACOS_DEPS} is missing"]
    versions = macos_versions(deps)
    if len(versions) != 1:
        return [f"macOS: {MACOS_DEPS} names toxcore {len(versions)} time(s), expected once"]
    return [f"macOS: the toxcore version in {MACOS_DEPS} ({versions[0]}) does not name {stamp}, so a Mac built on a "
            "kept prefix keeps its old toxcore" for stamp in MACOS_STAMPS if stamp not in versions[0].split("+")]


def test_listed(tests: str | None) -> bool:
    return TEST_ENTRY in [line.strip() for line in (tests or "").splitlines()]


def check_tests(read: Read) -> list[str]:
    problems = []
    if read(TEST) is None:
        problems.append(f"toxcore test: {TEST} is missing")
    if not test_listed(read(TEST_LIST)):
        problems.append(f"toxcore test: {TEST_LIST} does not build and run {TEST_ENTRY}")
    return problems


def read_from(root: Path) -> Read:
    def read(rel: str) -> str | None:
        path = root / rel
        return path.read_text(encoding="utf-8", errors="replace") if path.is_file() else None
    return read


def problems_of(read: Read) -> list[str]:
    return check_copies(read) + check_android(read) + check_macos_stamp(read) + check_tests(read)


def overlay(read: Read, texts: dict[str, str | None]) -> Read:
    return lambda rel: texts[rel] if rel in texts else read(rel)


def with_change(read: Read) -> Read:
    """The files with the change made where it is not: the text of each edit in every file of a copy that has
    toxcore's text once, the name of the change in the macOS version, the test's entry in the build list, and the
    Android script, its runs and the lines of the native workflow."""
    texts: dict[str, str | None] = {}
    for _label, rels in COPIES:
        for rel in rels:
            text = read(rel)
            if text is None:
                continue
            for _file_name, _what, original, changed in edits_of(rel):
                if changed not in text and text.count(original) == 1:
                    text = text.replace(original, changed)
            texts[rel] = text
    deps = read(MACOS_DEPS)
    if deps is not None and len(macos_versions(deps)) == 1:
        version = macos_versions(deps)[0]
        missing = [stamp for stamp in MACOS_STAMPS if stamp not in version.split("+")]
        if missing:
            texts[MACOS_DEPS] = deps.replace(f'"toxcore {version}"', f'"toxcore {version}+{"+".join(missing)}"')
    tests = read(TEST_LIST)
    if tests is not None and not test_listed(tests):
        texts[TEST_LIST] = tests.replace(TEST_ENTRY_BEFORE, TEST_ENTRY_BEFORE + TEST_COMMENT + TEST_ENTRY + "\n", 1)
    if read(SCRIPT) is None:
        # The string constants of the script are all its checks read of it.
        texts[SCRIPT] = "".join(f"{name} = {value!r}\n" for (_file_name, _what, original, changed), names in
                                zip(EDITS, SCRIPT_EDITS) for name, value in zip(names, (original, changed)))
    android_deps = read(ANDROID_DEPS)
    if android_deps is not None and RUN not in android_deps:
        lines = android_deps.splitlines(keepends=True)
        texts[ANDROID_DEPS] = "".join(line + (f'cd "$_s_"/c-toxcore && {RUN} ; cd "$_s_"\n'
                                              if PREVIOUS_RUN in line else "") for line in lines)
    workflow = read(NATIVE_WORKFLOW)
    if workflow is not None and (NATIVE_WIRING not in workflow or NATIVE_LOOP not in workflow):
        texts[NATIVE_WORKFLOW] = workflow + f"          {NATIVE_WIRING}\n" + NATIVE_LOOP
    return overlay(read, texts)


def without_change(read: Read) -> Read:
    """The copies as toxcore had them: the text of each edit taken back, the last one first."""
    texts: dict[str, str | None] = {}
    for _label, rels in COPIES:
        for rel in rels:
            text = read(rel)
            if text is not None:
                for _file_name, _what, original, changed in reversed(edits_of(rel)):
                    text = text.replace(changed, original)
            texts[rel] = text
    return overlay(read, texts)


def check_binaries(paths: list[str]) -> int:
    """Whether each built library or executable holds the text of the marker, that is, was built with the change."""
    marker = BINARY_MARKER.encode("ascii")
    missing = 0
    for name in paths:
        path = Path(name)
        if not path.is_file():
            print(f"  - {name}: no such file")
            missing += 1
            continue
        if path.read_bytes().count(marker):
            print(f"WITH the change: {name}")
        else:
            print(f"WITHOUT the change: {name}")
            missing += 1
    if missing:
        print(f"{missing} of {len(paths)} file(s) were not built with the gc away texts change")
        return 1
    print(f"gc away texts: all {len(paths)} file(s) were built with the change")
    return 0


def self_test() -> int:
    """Each check must catch the mutant made for it, the files with the change must pass, and every check of a copy
    must fail on the copy as toxcore had it."""
    base = with_change(read_from(ROOT))
    problems = problems_of(base)
    if problems:
        print("FAIL: check-gc-away-texts.py self-test: the files with the change do not pass:", file=sys.stderr)
        for problem in problems:
            print(f"  - {problem}", file=sys.stderr)
        return 1

    def mutant(rel: str, old: str, new: str, occurrences: int = 1) -> Read:
        """`rel` with the first of the `occurrences` of `old` in it replaced by `new`."""
        original = base(rel)
        if original is None or original.count(old) != occurrences:
            raise AssertionError(f"self-test: `{old.strip()}` is not {occurrences} time(s) in {rel}")
        return overlay(base, {rel: original.replace(old, new, 1)})

    def doubled_run() -> Read:
        """deps.sh whose first ABI runs the gc away texts patch twice and whose second does not run it."""
        original = base(ANDROID_DEPS) or ""
        first = original.index(RUN)
        second = original.index(RUN, first + len(RUN))
        return overlay(base, {ANDROID_DEPS: original[:first] + RUN + " ; " + original[first:second] + "true"
                              + original[second + len(RUN):]})

    def run_moved_to(anchor: str, after: bool) -> Read:
        """deps.sh with its first gc away texts run moved right before (or after) the first `anchor`."""
        original = (base(ANDROID_DEPS) or "").replace(RUN, "true", 1)
        at = original.index(anchor) + (len(anchor) if after else 0)
        return overlay(base, {ANDROID_DEPS: original[:at] + ("\n" + RUN + "\n" if after else RUN + " ; ")
                              + original[at:]})

    send_after_unsent = SELF_SENT + "\n" + SEND_KEPT_CALL
    confirm_then_send = ON_CONFIRM_HOOK + CONFIRMING
    mutants = (
        ("iOS keeps nothing for the members away", mutant(IOS_FILE, KEEP_ADDED, ""), "iOS:"),
        ("the desktop sends what was kept before what a new handshake kept",
         mutant(DESKTOP_FILE, send_after_unsent, SEND_KEPT_CALL + "\n" + SELF_SENT), "desktop:"),
        ("the amalgamation sends a member what was kept once it is confirmed, after what else it may be sent",
         mutant(AMALGAMATION, confirm_then_send, CONFIRMING + "\n" + ON_CONFIRM_HOOK.rstrip("\n") + "\n"),
         "desktop amalgamation:"),
        ("the amalgamation without toxav hands on a copy of a text again",
         mutant(AMALGAMATION_NO_TOXAV, SEEN, ""), "desktop amalgamation (no toxav):"),
        ("iOS reads a 02 6F from any member",
         mutant(IOS_FILE, READ_RECEIVED, READ_RECEIVED.replace("peer->role <= GR_MODERATOR", "true"), 2), "iOS:"),
        ("the desktop does not read the marker, so a linker may drop it", mutant(DESKTOP_FILE, MARKER_READ, ""),
         "desktop:"),
        ("iOS names another marker", mutant(IOS_FILE, f"\"{BINARY_MARKER}\";", "\"khandaq-gc-away-texts\";"),
         "iOS:"),
        ("the desktop keeps no reaction for the members away",
         mutant(DESKTOP_FILE, "        case 0x0143:  // a reaction\n", ""), "desktop:"),
        ("the amalgamation keeps a file chunk for the members away",
         mutant(AMALGAMATION, "        case 0x0141:  // an edit\n",
                "        case 0x0113:  // a file chunk\n        case 0x0141:  // an edit\n"), "desktop amalgamation:"),
        ("the desktop keeps past what the instance may",
         mutant(DESKTOP_FILE, "\n            && texts->used <= texts->most && length <= texts->most - texts->used) {\n",
                ") {\n"), "desktop:"),
        ("the desktop header lets an instance keep 4 MiB",
         mutant(DESKTOP_HEADER, INSTANCE_LIMIT, INSTANCE_LIMIT.replace("(2 *", "(4 *")), "desktop:"),
        ("the amalgamation without toxav reads a 02 6F of any length",
         mutant(AMALGAMATION_NO_TOXAV, BANS_LENGTH, "    if (count > 18) {\n"), "desktop amalgamation (no toxav):"),
        ("iOS takes a ban with an anchor", mutant(IOS_FILE, VALID_BAN, VALID_BAN.replace(" || anchor[0] != 0x00", "")),
         "iOS:"),
        ("the amalgamation keeps what a member banned while we held it had not acknowledged",
         mutant(AMALGAMATION, BANNED, "    if (false) {\n"), "desktop amalgamation:"),
        ("iOS sends a connection that starts again only what it had not sent on it", mutant(IOS_FILE, AGAIN, ""),
         "iOS:"),
        ("the desktop keeps what was kept after the group is gone", mutant(DESKTOP_FILE, FREED, ""), "desktop:"),
        ("the amalgamation keeps the place of an entry cleared", mutant(AMALGAMATION, CLEARED, ""),
         "desktop amalgamation:"),
        ("the amalgamation without toxav gives an entry to another member with what its place kept",
         mutant(AMALGAMATION_NO_TOXAV, CLEAR_GIVEN, ""), "desktop amalgamation (no toxav):"),
        ("iOS keeps nothing at the timeout of a member",
         mutant(IOS_FILE, KEEP_AT_TIMEOUT + "}\n", "}\n"), "iOS:"),
        ("iOS words the change otherwise",
         mutant(IOS_FILE, "// banned one lets go of it too.", "// banned one drops it too."), "iOS:"),
        ("the desktop keeps a packet for the members away twice",
         mutant(DESKTOP_FILE, ALL_PEERS_KEEP, ALL_PEERS_KEEP + KEEP_ADDED), "desktop:"),
        ("the macOS build keeps a toxcore without the change",
         mutant(MACOS_DEPS, f"+{MACOS_STAMPS[0]}", ""), "macOS:"),
        ("the desktop build drops the test", mutant(TEST_LIST, TEST_ENTRY + "\n", ""), "toxcore test:"),
        ("the test is missing", overlay(base, {TEST: None}), "toxcore test:"),
        ("the Android script keeps a file chunk for the members away, and no reaction",
         mutant(SCRIPT, "case 0x0143:  // a reaction", "case 0x0113:  // a file chunk"), "Android:"),
        ("the Android script lets a place keep 400 packets",
         mutant(SCRIPT, "GC_AWAY_TEXTS_PLACE_PACKETS 200", "GC_AWAY_TEXTS_PLACE_PACKETS 400"), "Android:"),
        ("the Android script reads a 02 6F from any member", mutant(SCRIPT, "peer->role <= GR_MODERATOR", "true", 2),
         "Android:"),
        ("the Android script is missing", overlay(base, {SCRIPT: None}), "Android:"),
        ("Android does not run the patch for one ABI", mutant(ANDROID_DEPS, RUN, "true", ANDROID_ABIS), "Android:"),
        ("Android runs the patch twice for one ABI and not for another", doubled_run(), "Android:"),
        ("Android runs the patch before the gc join sync patch", run_moved_to(PREVIOUS_RUN, False), "Android:"),
        ("Android runs the patch after the toxcore of an ABI is built", run_moved_to(STAMP, True), "Android:"),
        ("an ABI of Android has no gc join sync patch", mutant(ANDROID_DEPS, PREVIOUS_RUN, "true", ANDROID_ABIS),
         "Android:"),
        ("the native workflow does not count the patch in deps.sh", mutant(NATIVE_WORKFLOW, NATIVE_WIRING, "true"),
         "Android:"),
        ("the native workflow does not look for the change in the patched trees",
         mutant(NATIVE_WORKFLOW, NATIVE_LOOK, "true"), "Android:"),
        ("the native workflow looks in group_chats.c alone, with no loop over the two files",
         mutant(NATIVE_WORKFLOW, NATIVE_LOOP,
                f"            if grep -q '{SCRIPT_MARKER}' \"$tree/toxcore/group_chats.c\"; then\n"), "Android:"),
        ("the native workflow leaves group_common.h out of the files it looks in",
         mutant(NATIVE_WORKFLOW, NATIVE_LOOP, NATIVE_LOOP.replace("toxcore/group_common.h ", "")), "Android:"),
    )
    failed = []
    if len(SCRIPT_EDITS) != len(EDITS):
        failed.append(f"the Android script is read by {len(SCRIPT_EDITS)} pairs of constants for {len(EDITS)} edits")
    for name, mutant_read, expected in mutants:
        found = problems_of(mutant_read)
        if not any(problem.startswith(expected) for problem in found):
            failed.append(f"{name}: not caught (got {found or 'no problem'})")

    # Every check of every copy fails on the copy as toxcore had it.
    unchanged = without_change(base)
    for label, rels in COPIES:
        found = check_copy(label, "".join(unchanged(rel) or "" for rel in rels))
        if len(found) != checks_per_copy():
            failed.append(f"{label} as toxcore had it fails {len(found)} of the {checks_per_copy()} checks of a "
                          "copy")

    # --binary: a file with the text passes, one without it and a missing one do not.
    with tempfile.TemporaryDirectory() as tmp:
        built = Path(tmp) / "with"
        built.write_bytes(b"\0ELF\0" + BINARY_MARKER.encode("ascii") + b"\0")
        old = Path(tmp) / "without"
        old.write_bytes(b"\0ELF\0" + BINARY_MARKER[:-1].encode("ascii") + b"\0")
        with open(Path(tmp) / "out", "w", encoding="utf-8") as out:
            saved, sys.stdout = sys.stdout, out
            try:
                results = (check_binaries([str(built)]), check_binaries([str(built), str(old)]),
                           check_binaries([str(Path(tmp) / "none")]))
            finally:
                sys.stdout = saved
        if results != (0, 1, 1):
            failed.append(f"--binary: a file with the text, one without it and a missing one gave {results}, "
                          "expected (0, 1, 1)")

    if failed:
        print("FAIL: check-gc-away-texts.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-gc-away-texts.py self-test, {len(mutants)} mutants caught, each of the {checks_per_copy()} "
          f"checks of a copy fails on the {len(COPIES)} copies as toxcore had them, --binary tells a file without "
          "the change")
    return 0


def main() -> int:
    read = read_from(ROOT)
    problems = problems_of(read)
    desktop = "".join(read(rel) or "" for rel in (DESKTOP_HEADER, DESKTOP_FILE))
    if not check_copy("desktop", desktop) and read(SCRIPT) is not None:
        problems += check_android_script()
    if problems:
        print("A copy of toxcore can lose, in a private group, what a member missed while it was away:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"gc away texts: {len(COPIES)} toxcore copies keep, in a private group, what a member missed while it was "
          "away and give it to the member when it comes back, in the same text; the Android script makes the same "
          f"text and deps.sh runs it for the {ANDROID_ABIS} ABIs after the gc join sync patch, the toxcore test is "
          f"in, and macOS rebuilds a kept toxcore ({'+'.join(MACOS_STAMPS)})")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:2] == ["--binary"] and sys.argv[2:]:
        sys.exit(check_binaries(sys.argv[2:]))
    if sys.argv[1:]:
        print("usage: check-gc-away-texts.py [--self-test | --binary FILE...]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
