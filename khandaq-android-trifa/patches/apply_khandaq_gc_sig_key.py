#!/usr/bin/env python3
# KHANDAQ (gc sig key): a peer whose encryption key in a group is not that of its signature key is not taken into the
# group.
#
# A group member has two keys: an encryption key, which every packet of its connection is encrypted with, and a
# signature key. create_extended_keypair() derives the encryption key from the signature key, in every client of
# c-toxcore. A peer's signature key comes in its handshake (handle_gc_handshake_request(),
# handle_gc_handshake_response(), set_sig_pk()).
#
# A copy of toxcore takes a handshake now only when the encryption key of its peer is the one its signature key gives
# (validate_sig_pk(), as TokTok c-toxcore has it since 76b9029950). A request is dropped before its peer is added or
# its connection touched, and a response before its peer is looked up. The group writes at most one line a minute
# about the handshakes it dropped so, with their number since the line before (note_sig_key_mismatch()), so that a
# peer that keeps trying does not fill the log. Nothing changes on the wire, and a client with keys of its own is
# taken as before. A static text with no effect at run time (kq_gc_sig_key_marker, read where a dropped handshake is
# counted, so that no linker drops it) lets scripts/check-gc-sig-key.py --binary tell each slice of
# libjni-c-toxcore.so built with the change.
#
# The desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore, both amalgamations) and the iOS copy
# (khandaq-ios/local_pod_repo/toxcore) carry the same text; scripts/check-gc-sig-key.py holds them together, and
# khandaq-desktop/buildscripts/toxcore/auto_tests/group_sig_key_test.c runs it.
#
# Context-independent substring replace (robust to line drift), same convention as the other
# apply_khandaq_*.py scripts. A target that is missing or not unique fails the build, so an .so
# cannot ship without the change. Run during the native build against a freshly-cloned toxcore tree,
# after apply_khandaq_bounded_reads.py (and so after apply_khandaq_gc_held_broadcasts.py, whose declaration
# of handshake_request_is_current() the count goes before):
#   python3 apply_khandaq_gc_sig_key.py toxcore
import os
import sys

MARKER = "KHANDAQ (gc sig key)"

# --- crypto_core.h: whether a signature key gives an encryption key ---
ORIG_DECL = "non_null() const uint8_t *get_chat_id(const uint8_t *key);\n"

REPL_DECL = ("non_null() const uint8_t *get_chat_id(const uint8_t *key);\n"
             "\n"
             "/**\n"
             " * @brief Verifies that `sig_pk` corresponds to `enc_pk`.\n"
             " *\n"
             " * Note: This function assumes that `enc_pk` was generated via `create_extended_keypair()`.\n"
             " *\n"
             " * KHANDAQ (gc sig key): as TokTok c-toxcore has it since 76b9029950. A group takes a handshake only "
             "when\n"
             " * it holds for the keys of its peer.\n"
             " *\n"
             " * @param enc_pk The public encryption key that we want to validate the signature key against.\n"
             " * @param sig_pk The public signature key that we want to validate.\n"
             " *\n"
             " * @retval true on success.\n"
             " */\n"
             "non_null()\n"
             "bool validate_sig_pk(const uint8_t *enc_pk, const uint8_t *sig_pk);\n")

# --- crypto_core.c: ... as TokTok c-toxcore has it ---
ORIG_DEF = ("const uint8_t *get_chat_id(const uint8_t *key)\n"
            "{\n"
            "    return key + ENC_PUBLIC_KEY_SIZE;\n"
            "}\n")

REPL_DEF = ("const uint8_t *get_chat_id(const uint8_t *key)\n"
            "{\n"
            "    return key + ENC_PUBLIC_KEY_SIZE;\n"
            "}\n"
            "\n"
            "// KHANDAQ (gc sig key): as TokTok c-toxcore has it since 76b9029950.\n"
            "bool validate_sig_pk(const uint8_t *enc_pk, const uint8_t *sig_pk)\n"
            "{\n"
            "#ifdef VANILLA_NACL\n"
            "    return false;\n"
            "#else\n"
            "    uint8_t expected_enc_pk[ENC_PUBLIC_KEY_SIZE];\n"
            "\n"
            "    if (crypto_sign_ed25519_pk_to_curve25519(expected_enc_pk, sig_pk) != 0) {\n"
            "        return false;\n"
            "    }\n"
            "\n"
            "    return memcmp(expected_enc_pk, enc_pk, ENC_PUBLIC_KEY_SIZE) == 0;\n"
            "#endif\n"
            "}\n")

# --- group_common.h: what a group counts of the handshakes it drops so, and when it last wrote about them ---
ORIG_FIELDS = ("    uint8_t     connection_O_metre;\n"
               "    uint64_t    connection_cooldown_timer;\n"
               "    bool        block_handshakes;\n")

REPL_FIELDS = ("    uint8_t     connection_O_metre;\n"
               "    uint64_t    connection_cooldown_timer;\n"
               "    bool        block_handshakes;\n"
               "\n"
               "    /* KHANDAQ (gc sig key): the handshakes dropped since the last line about them in the log, "
               "because the\n"
               "     * encryption key of their peer is not that of their signature key, and when that line was "
               "written. */\n"
               "    uint32_t    sig_key_mismatches;\n"
               "    uint64_t    last_sig_key_mismatch_log;\n")

# --- group_chats.c: the count and its line, before the declaration the held broadcasts patch put there ---
ORIG_HELPER = ("// KHANDAQ (gc held broadcasts, inbox #78): defined below, next to keep_unsent_broadcasts().\n"
               "non_null() static bool handshake_request_is_current(const GC_Connection *gconn, const uint8_t "
               "*sender_session_pk);\n")

REPL_HELPER = ("/* KHANDAQ (gc sig key): a group takes a handshake request or response only when the encryption "
               "key of its sender\n"
               " * is the one its signature key gives (validate_sig_pk()), as TokTok c-toxcore does since "
               "76b9029950. Our own keys\n"
               " * come from create_extended_keypair(), which derives the encryption key from the signature key, "
               "as in every client\n"
               " * of c-toxcore. A handshake whose keys do not match is dropped before its peer is added or its "
               "connection touched,\n"
               " * and the group writes at most one line a minute about such handshakes, with their number since "
               "the line before.\n"
               " */\n"
               "#define GC_SIG_KEY_MISMATCH_LOG_INTERVAL 60\n"
               "\n"
               "/** @brief Counts a handshake dropped because the encryption key of its peer is not that of the "
               "signature key it\n"
               " * carries, and logs the number dropped since the last such line, at most once every\n"
               " * GC_SIG_KEY_MISMATCH_LOG_INTERVAL seconds for the group.\n"
               " */\n"
               "non_null()\n"
               "static void note_sig_key_mismatch(GC_Chat *chat)\n"
               "{\n"
               "    // A text with no effect at run time, by which scripts/check-gc-sig-key.py --binary tells a "
               "library built with\n"
               "    // the change; read here, so that no linker drops it.\n"
               "    __attribute__((used)) static const char kq_gc_sig_key_marker[] = \"khandaq-gc-sig-key-1\";\n"
               "    (void)*(const volatile char *)kq_gc_sig_key_marker;\n"
               "\n"
               "    if (chat->sig_key_mismatches < UINT32_MAX) {\n"
               "        ++chat->sig_key_mismatches;\n"
               "    }\n"
               "\n"
               "    if (chat->last_sig_key_mismatch_log != 0\n"
               "            && !mono_time_is_timeout(chat->mono_time, chat->last_sig_key_mismatch_log,\n"
               "                                     GC_SIG_KEY_MISMATCH_LOG_INTERVAL)) {\n"
               "        return;\n"
               "    }\n"
               "\n"
               "    LOGGER_WARNING(chat->log, \"group %d: %u handshake(s) dropped since the last such line: a peer "
               "whose \"\n"
               "                   \"encryption key is not that of its signature key is not taken into the "
               "group\",\n"
               "                   chat->group_number, chat->sig_key_mismatches);\n"
               "    chat->sig_key_mismatches = 0;\n"
               "    chat->last_sig_key_mismatch_log = mono_time_get(chat->mono_time);\n"
               "}\n"
               "\n"
               "// KHANDAQ (gc held broadcasts, inbox #78): defined below, next to keep_unsent_broadcasts().\n"
               "non_null() static bool handshake_request_is_current(const GC_Connection *gconn, const uint8_t "
               "*sender_session_pk);\n")

# --- group_chats.c: the response, which counts what it drops, takes a group it may change ---
ORIG_RESPONSE_HEAD = ("static int handle_gc_handshake_response(const GC_Chat *chat, const uint8_t *sender_pk, "
                      "const uint8_t *data,\n"
                      "                                        uint16_t length)\n")

REPL_RESPONSE_HEAD = ("static int handle_gc_handshake_response(GC_Chat *chat, const uint8_t *sender_pk, const "
                      "uint8_t *data,\n"
                      "                                        uint16_t length)\n")

# --- group_chats.c: a response, before its peer is looked up ---
ORIG_RESPONSE = ("        LOGGER_FATAL(chat->log, \"Invalid handshake response size (%u)\", length);\n"
                 "        return -1;\n"
                 "    }\n"
                 "\n"
                 "    const int peer_number = get_peer_number_of_enc_pk(chat, sender_pk, false);\n")

REPL_RESPONSE = ("        LOGGER_FATAL(chat->log, \"Invalid handshake response size (%u)\", length);\n"
                 "        return -1;\n"
                 "    }\n"
                 "\n"
                 "    // KHANDAQ (gc sig key): before the peer is looked up, so that every response dropped for "
                 "its keys is counted.\n"
                 "    if (!validate_sig_pk(sender_pk, data + ENC_PUBLIC_KEY_SIZE)) {\n"
                 "        note_sig_key_mismatch(chat);\n"
                 "        return -1;\n"
                 "    }\n"
                 "\n"
                 "    const int peer_number = get_peer_number_of_enc_pk(chat, sender_pk, false);\n")

# --- group_chats.c: a request, before its peer is added or its connection touched ---
ORIG_REQUEST = ("    ++chat->connection_O_metre;\n"
                "\n"
                "    const uint8_t *public_sig_key = data + ENC_PUBLIC_KEY_SIZE;\n")

REPL_REQUEST = ("    ++chat->connection_O_metre;\n"
                "\n"
                "    const uint8_t *public_sig_key = data + ENC_PUBLIC_KEY_SIZE;\n"
                "\n"
                "    // KHANDAQ (gc sig key): before the peer is added or its connection touched, and counted in "
                "the metre above as\n"
                "    // any request.\n"
                "    if (!validate_sig_pk(sender_pk, public_sig_key)) {\n"
                "        note_sig_key_mismatch(chat);\n"
                "        return -1;\n"
                "    }\n")

PATCHES = (
    ("crypto_core.h", ((ORIG_DECL, REPL_DECL),)),
    ("crypto_core.c", ((ORIG_DEF, REPL_DEF),)),
    ("group_common.h", ((ORIG_FIELDS, REPL_FIELDS),)),
    ("group_chats.c", ((ORIG_HELPER, REPL_HELPER), (ORIG_RESPONSE_HEAD, REPL_RESPONSE_HEAD),
                       (ORIG_RESPONSE, REPL_RESPONSE), (ORIG_REQUEST, REPL_REQUEST))),
)


def main(src_dir):
    for name, edits in PATCHES:
        path = os.path.join(src_dir, name)
        src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

        if MARKER in src:
            print("apply_khandaq_gc_sig_key: " + path + " already patched")
            continue

        for orig, repl in edits:
            count = src.count(orig)
            if count != 1:
                sys.stderr.write("apply_khandaq_gc_sig_key: expected exactly one target in " + path + ", found "
                                 + str(count) + " -- toxcore may have changed; aborting so the build does not ship"
                                 " groups that take a peer whose encryption key is not that of its signature key.\n")
                return 1
            src = src.replace(orig, repl, 1)

        open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
        print("apply_khandaq_gc_sig_key: patched " + path + " OK")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
