/*
 * Unit test of the pure helpers in community_common.h: everything the founder decides without a
 * Tox instance -- pairing codes, key prefixes, command parsing, the /peers listing, limits, topics,
 * msgV3 framing and reply chunking. Then what the founder reads of toxcore past tox.h
 * (community_toxcore.h), on Tox instances of its own with no network, and on a mesh of its own on
 * 127.0.0.1 with the founder's keeper (community_keeper.h). build.sh runs it after every build.
 *
 * Exit status 0 only when every check passed.
 */

#define _GNU_SOURCE

#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <time.h>

#include "community_common.h"
#include "community_keeper.h"
#include "community_toxcore.h"
#include "toxcore/crypto_core.h"

static unsigned g_pass, g_fail;

static void check(bool ok, const char *what)
{
    if (ok) {
        g_pass++;
    } else {
        g_fail++;
        fprintf(stderr, "FAIL  %s\n", what);
    }
}

static void fill_key(uint8_t *key, uint8_t first, uint8_t rest)
{
    key[0] = first;
    memset(key + 1, rest, KEY_SIZE - 1);
}

static void test_hex(void)
{
    uint8_t bin[4] = {0x00, 0x9F, 0xA0, 0xFF};
    char hex[9];
    bin_to_hex(bin, sizeof bin, hex);
    check(strcmp(hex, "009FA0FF") == 0, "bin_to_hex writes upper case");

    uint8_t back[4];
    check(hex_to_bin("009fa0FF", back, sizeof back) && memcmp(back, bin, sizeof bin) == 0, "hex_to_bin, any case");
    check(!hex_to_bin("009fa0F", back, sizeof back), "hex_to_bin stops at a short string");
    check(!hex_to_bin("009fa0FG", back, sizeof back), "hex_to_bin rejects a non-hex digit");
    check(hex_to_bin("00112233trailing", back, sizeof back), "hex_to_bin ignores what follows");

    uint8_t key[KEY_SIZE];
    fill_key(key, 0xAB, 0xCD);
    char tag[KEY_TAG_LEN + 1];
    key_tag(key, tag);
    check(strcmp(tag, "ABCDCDCD") == 0, "key_tag is the first 8 hex digits");

    uint8_t be[4];
    put_u32_be(be, 0x01020304u);
    check(be[0] == 1 && be[3] == 4 && get_u32_be(be) == 0x01020304u, "u32 big endian round trip");
}

static void test_utf8(void)
{
    const char *s = "a\xC3\xA9z"; /* a, e-acute (2 bytes), z */
    check(utf8_cut(s, 4, 10) == 4, "utf8_cut keeps a short string");
    check(utf8_cut(s, 4, 3) == 3, "utf8_cut after a whole character");
    check(utf8_cut(s, 4, 2) == 1, "utf8_cut does not split a character");
    check(utf8_cut(s, 4, 0) == 0, "utf8_cut to nothing");

    char out[8];
    size_t off = 0;
    buf_append(out, sizeof out, &off, "%s", "abc");
    buf_append(out, sizeof out, &off, "%d", 12345);
    check(off == 7 && strcmp(out, "abc1234") == 0, "buf_append stops at the capacity");
    buf_append(out, sizeof out, &off, "x");
    check(off == 7 && strcmp(out, "abc1234") == 0, "buf_append on a full buffer is a no-op");
}

static void test_msgv3(void)
{
    uint8_t id[MSGV3_ID_LEN];
    for (size_t i = 0; i < sizeof id; i++) {
        id[i] = (uint8_t)(i * 7 + 1);
    }
    uint8_t buf[TOX_MAX_MESSAGE_LENGTH];
    const size_t len = msgv3_frame(buf, sizeof buf, "/stats", 6, id, 0x5F000001u);
    check(len == 6 + MSGV3_SUFFIX_LEN, "msgv3_frame length");

    Msgv3 m;
    msgv3_parse(buf, len, &m);
    check(m.v3 && m.text_len == 6 && memcmp(m.text, "/stats", 6) == 0, "msgv3_parse text");
    check(memcmp(m.id, id, sizeof id) == 0 && m.ts == 0x5F000001u, "msgv3_parse id and time");

    msgv3_parse((const uint8_t *)"plain", 5, &m);
    check(!m.v3 && m.text_len == 5, "msgv3_parse of a legacy message");

    char big[MSGV3_MAX_TEXT + 1];
    memset(big, 'x', sizeof big);
    check(msgv3_frame(buf, sizeof buf, big, MSGV3_MAX_TEXT, id, 1) == TOX_MAX_MESSAGE_LENGTH,
          "msgv3_frame fills one message exactly");
    check(msgv3_frame(buf, sizeof buf, big, MSGV3_MAX_TEXT + 1, id, 1) == 0, "msgv3_frame refuses too long a text");
    check(msgv3_frame(buf, sizeof buf, "", 0, id, 1) == 0, "msgv3_frame refuses an empty text");

    uint8_t ack[1 + MSGV3_SUFFIX_LEN];
    const size_t ack_len = msgv3_ack_frame(ack, id, 42);
    msgv3_parse(ack, ack_len, &m);
    check(ack[0] == '_' && m.v3 && m.text_len == 1 && memcmp(m.id, id, sizeof id) == 0 && m.ts == 42,
          "msgv3_ack_frame carries the id and time");
}

static void test_prefixes(void)
{
    Member members[4];
    memset(members, 0, sizeof members);
    fill_key(members[0].key, 0xA1, 0x11);
    fill_key(members[1].key, 0xA2, 0x22);
    fill_key(members[2].key, 0xB3, 0x33);
    fill_key(members[3].key, 0xC4, 0x44);
    size_t first = 99;
    size_t matches = 99;

    check(match_member_prefix("b3", members, 4, &first, &matches) == PREFIX_ONE && first == 2 && matches == 1,
          "a unique prefix, lower case");
    check(match_member_prefix("A22", members, 4, &first, &matches) == PREFIX_ONE && first == 1,
          "an odd number of digits");
    check(match_member_prefix("a", members, 4, &first, &matches) == PREFIX_AMBIGUOUS && matches == 2,
          "a shared prefix is ambiguous");
    check(match_member_prefix("d", members, 4, &first, &matches) == PREFIX_NONE && matches == 0, "no match");
    check(match_member_prefix("", members, 4, &first, &matches) == PREFIX_INVALID, "an empty prefix");
    check(match_member_prefix("xyz", members, 4, &first, &matches) == PREFIX_INVALID, "a non-hex prefix");
    check(match_member_prefix("a1 b", members, 4, &first, &matches) == PREFIX_INVALID, "a prefix with a space");
    check(match_member_prefix("a1", members, 0, &first, &matches) == PREFIX_NONE, "nobody online");

    char full[KEY_HEX_LEN + 2];
    bin_to_hex(members[3].key, KEY_SIZE, full);
    check(match_member_prefix(full, members, 4, &first, &matches) == PREFIX_ONE && first == 3, "a whole key");
    strcat(full, "4");
    check(match_member_prefix(full, members, 4, &first, &matches) == PREFIX_INVALID, "65 digits");
}

static void test_pairing_code(void)
{
    uint8_t bytes[PAIRING_CODE_LEN];
    for (size_t i = 0; i < sizeof bytes; i++) {
        bytes[i] = (uint8_t)(i * 37 + 200);
    }
    char code[PAIRING_CODE_LEN + 1];
    pairing_code_from_random(bytes, code);
    bool in_alphabet = strlen(code) == PAIRING_CODE_LEN;
    for (size_t i = 0; i < PAIRING_CODE_LEN; i++) {
        in_alphabet = in_alphabet && strchr(CROCKFORD_ALPHABET, code[i]) != NULL;
    }
    check(in_alphabet, "a generated code uses the Crockford alphabet");
    check(sizeof CROCKFORD_ALPHABET - 1 == 32 && !strpbrk(CROCKFORD_ALPHABET, "ILOU"), "the alphabet has 32 letters");

    char stored[] = "  7k9m-qrst  \n";
    check(!pairing_code_normalize(stored), "a dash is not part of a code");
    char stored2[] = "  7k9mqrstvw \n";
    check(pairing_code_normalize(stored2) && strcmp(stored2, "7K9MQRSTVW") == 0, "a stored code is normalized");
    char stored3[] = "7K9MQRSTV";
    check(!pairing_code_normalize(stored3), "nine characters are not a code");
    char stored4[] = "7K9MQRSTVWX";
    check(!pairing_code_normalize(stored4), "eleven characters are not a code");
    char stored5[] = "7K9MQRSTVU";
    check(!pairing_code_normalize(stored5), "U is not in the alphabet");
    char stored6[] = "off";
    check(!pairing_code_normalize(stored6), "\"off\" is not a code");
    char stored7[] = "o1ilqrstvw";
    check(pairing_code_normalize(stored7) && strcmp(stored7, "0111QRSTVW") == 0, "O reads as 0, I and L as 1");

    const char *canonical = "0111QRSTVW";
    check(pairing_code_matches((const uint8_t *)"0111QRSTVW", 10, canonical), "the exact code matches");
    check(pairing_code_matches((const uint8_t *)"oIlLqrstvw", 10, canonical), "case and look-alikes match");
    check(pairing_code_matches((const uint8_t *)" 0111QRSTVW\n\0\0", 14, canonical), "white space and NULs");
    check(!pairing_code_matches((const uint8_t *)"0111QRSTVX", 10, canonical), "one wrong character");
    check(!pairing_code_matches((const uint8_t *)"0111QRSTV", 9, canonical), "one character short");
    check(!pairing_code_matches((const uint8_t *)"0111QRSTVWW", 11, canonical), "one character too many");
    check(!pairing_code_matches((const uint8_t *)"0111 QRSTVW", 11, canonical), "a space inside");
    check(!pairing_code_matches((const uint8_t *)"", 0, canonical), "an empty message");
    check(!pairing_code_matches((const uint8_t *)"0111QRSTVW", 10, "short"), "a bad stored code matches nothing");
}

static void test_limit_and_topic(void)
{
    uint16_t v = 0;
    check(parse_peer_limit("250", &v) && v == 250, "limit 250");
    check(parse_peer_limit("10", &v) && v == 10, "limit 10");
    check(parse_peer_limit("1000", &v) && v == 1000, "limit 1000");
    check(parse_peer_limit("0300", &v) && v == 300, "limit with a leading zero");
    v = 7;
    check(!parse_peer_limit("9", &v) && v == 7, "limit 9 is too low and leaves the value alone");
    check(!parse_peer_limit("1001", &v), "limit 1001 is too high");
    check(!parse_peer_limit("00010", &v), "five digits");
    check(!parse_peer_limit("abc", &v), "not a number");
    check(!parse_peer_limit("", &v), "empty");
    check(!parse_peer_limit("+10", &v), "a sign");
    check(!parse_peer_limit("10 0", &v), "a space");
    check(!parse_peer_limit("-5", &v), "negative");

    char out[64];
    check(sanitize_topic("  Hello\r\nworld\t!  ", out, sizeof out) == 14 && strcmp(out, "Hello  world !") == 0,
          "line breaks and tabs become spaces, ends trimmed");
    check(sanitize_topic("a\x01\x7f" "b", out, sizeof out) == 2 && strcmp(out, "ab") == 0, "control characters dropped");
    check(sanitize_topic(" \n ", out, sizeof out) == 0, "white space only is empty");
    const char *cyrillic = "\xD0\xA2\xD0\xB5\xD0\xBC\xD0\xB0"; /* four Cyrillic letters, UTF-8 */
    check(sanitize_topic(cyrillic, out, sizeof out) == 8 && strcmp(out, cyrillic) == 0, "UTF-8 is kept");
    check(strlen(COMMUNITY_DEFAULT_TOPIC) <= TOX_GROUP_MAX_TOPIC_LENGTH && !strchr(COMMUNITY_DEFAULT_TOPIC, '\n'),
          "the default topic is one line that fits");

    char up[32];
    format_uptime(0, up, sizeof up);
    check(strcmp(up, "0d 00h 00m") == 0, "uptime zero");
    format_uptime((uint64_t)((2 * 86400 + 3 * 3600 + 4 * 60 + 59) * 1000ull), up, sizeof up);
    check(strcmp(up, "2d 03h 04m") == 0, "uptime days, hours, minutes");
}

static void test_chunks(void)
{
    check(next_chunk("short", 5, 10) == 5, "a short reply is one part");
    const char *lines = "aaaa\nbbbb\ncccc";
    check(next_chunk(lines, 14, 12) == 10, "cut after the last line end that fits");
    check(next_chunk("abcdefghij", 10, 4) == 4, "a long line is cut where it must");
    const char *wide = "\xC3\xA9\xC3\xA9\xC3\xA9"; /* three 2-byte characters */
    check(next_chunk(wide, 6, 3) == 2, "a long line is not cut inside a character");

    /* A reply sent in parts loses nothing. */
    char text[4000];
    size_t off = 0;
    for (int i = 0; i < 100; i++) {
        buf_append(text, sizeof text, &off, "line %03d of the reply\n", i);
    }
    size_t total = 0;
    size_t parts = 0;
    for (size_t left = off; left > 0;) {
        const size_t n = next_chunk(text + total, left, MSGV3_MAX_TEXT);
        check(n > 0 && n <= MSGV3_MAX_TEXT, "each part fits in one message");
        total += n;
        left -= n;
        parts++;
    }
    check(total == off && parts >= 2, "parts add up to the whole reply");
}

static void test_peers(void)
{
    char out[8192];
    check(format_peers(NULL, 0, out, sizeof out) > 0 && strcmp(out, "nobody is online in the group") == 0,
          "/peers with nobody online");

    Member one[1];
    memset(one, 0, sizeof one);
    fill_key(one[0].key, 0x12, 0x34);
    one[0].role = TOX_GROUP_ROLE_USER;
    snprintf(one[0].nick, sizeof one[0].nick, "%s", "Aisha");
    format_peers(one, 1, out, sizeof out);
    check(strcmp(out, "1 member online:\n1234343434343434 user Aisha") == 0, "/peers with one member, a tag of 16");

    Member three[3];
    memset(three, 0, sizeof three);
    fill_key(three[0].key, 0x30, 0x00);
    three[0].role = TOX_GROUP_ROLE_OBSERVER;
    fill_key(three[1].key, 0x20, 0x00);
    three[1].role = TOX_GROUP_ROLE_USER;
    fill_key(three[2].key, 0x10, 0x00);
    three[2].role = TOX_GROUP_ROLE_MODERATOR;
    format_peers(three, 3, out, sizeof out);
    check(strcmp(out, "3 members online:\n1000000000000000 moderator -\n2000000000000000 user -\n"
                      "3000000000000000 observer -") == 0,
          "/peers sorted by role, empty nicks shown as -");

    Member *many = calloc(45, sizeof *many);
    if (!many) {
        check(false, "memory");
        return;
    }
    for (int i = 0; i < 45; i++) {
        fill_key(many[i].key, (uint8_t)i, 0x55);
        many[i].role = TOX_GROUP_ROLE_USER;
        snprintf(many[i].nick, sizeof many[i].nick, "m%d", i);
    }
    format_peers(many, 45, out, sizeof out);
    unsigned lines = 0;
    for (const char *p = out; *p; p++) {
        lines += *p == '\n';
    }
    const char *header = "45 members online, the first 40:\n";
    check(strncmp(out, header, strlen(header)) == 0, "/peers header when cut");
    check(lines == 41 && strstr(out, "\n+5 more") != NULL, "/peers shows 40 members and how many more");
    free(many);

    char nick[MEMBER_NICK_MAX + 1];
    member_nick_clean((const uint8_t *)"Ab\ncd\x1b", 6, nick);
    check(strcmp(nick, "Abcd") == 0, "nick: control characters dropped");
    member_nick_clean((const uint8_t *)"\x01\x02", 2, nick);
    check(strcmp(nick, "-") == 0, "nick: nothing left is shown as -");
    uint8_t long_nick[60];
    for (size_t i = 0; i < sizeof long_nick; i += 2) {
        long_nick[i] = 0xD0;
        long_nick[i + 1] = 0xAF;
    }
    member_nick_clean(long_nick, sizeof long_nick, nick);
    check(strlen(nick) == 32, "nick: cut to 32 bytes on a character boundary");

    check(strcmp(role_name(TOX_GROUP_ROLE_FOUNDER), "founder") == 0 &&
              strcmp(role_name(TOX_GROUP_ROLE_OBSERVER), "observer") == 0,
          "role names");
}

static void test_commands(void)
{
    char cmd[16];
    char *arg = NULL;
    char t1[] = "  /Mute  1a2b  \n";
    check(split_command(t1, cmd, sizeof cmd, &arg) && strcmp(cmd, "mute") == 0 && strcmp(arg, "1a2b") == 0,
          "command word lower-cased, argument trimmed");
    char t2[] = "/topic  Hello world  ";
    check(split_command(t2, cmd, sizeof cmd, &arg) && strcmp(cmd, "topic") == 0 && strcmp(arg, "Hello world") == 0,
          "an argument with spaces");
    char t3[] = "/stats";
    check(split_command(t3, cmd, sizeof cmd, &arg) && strcmp(cmd, "stats") == 0 && *arg == '\0', "no argument");
    char t4[] = "hello";
    check(!split_command(t4, cmd, sizeof cmd, &arg), "plain text is not a command");
    char t5[] = "/averyveryverylongcommand x";
    check(split_command(t5, cmd, sizeof cmd, &arg) && cmd[0] == '\0', "too long a command word comes back empty");
    char t6[] = "/";
    check(split_command(t6, cmd, sizeof cmd, &arg) && cmd[0] == '\0', "a lone slash");

    check(strcmp(reply_body("[KQ|v1|abc]quoted text[KQ/end]/peers"), "/peers") == 0, "swipe-reply answer");
    check(strcmp(reply_body("/peers"), "/peers") == 0, "no wrapper");
    check(strcmp(reply_body("[KQ|v1 no end"), "[KQ|v1 no end") == 0, "a broken wrapper is left alone");
}

/* community_toxcore.h: toxcore makes a member's key from their signature key, and the founder the same way. */
static void test_toxcore_keys(void)
{
    bool same = true;
    for (int i = 0; i < 16; i++) {
        uint8_t pk[EXT_PUBLIC_KEY_SIZE];
        uint8_t sk[EXT_SECRET_KEY_SIZE];
        uint8_t key[KEY_SIZE];
        same = same && create_extended_keypair(pk, sk) && key_of_signature_key(get_sig_pk(pk), key) &&
               memcmp(key, get_enc_key(pk), KEY_SIZE) == 0;
        sodium_memzero(sk, sizeof sk);
    }
    check(same, "toxcore: the key of each of 16 pairs of create_extended_keypair is made from its signature key");
    uint8_t zero[KEY_SIZE];
    memset(zero, 0, sizeof zero);
    uint8_t key[KEY_SIZE];
    check(!key_of_signature_key(zero, key), "toxcore: a signature key of 32 zero bytes gives no key");
}

/* A Tox instance with no network: no UDP, no LAN discovery, no TCP port; from a save when one is given. */
static Tox *offline_tox(const uint8_t *save, size_t save_len)
{
    struct Tox_Options *opts = tox_options_new(NULL);
    if (!opts) {
        return NULL;
    }
    tox_options_set_udp_enabled(opts, false);
    tox_options_set_local_discovery_enabled(opts, false);
    tox_options_set_ipv6_enabled(opts, false);
    tox_options_set_tcp_port(opts, 0);
    if (save) {
        tox_options_set_savedata_type(opts, TOX_SAVEDATA_TYPE_TOX_SAVE);
        tox_options_set_savedata_data(opts, save, save_len);
    }
    Tox *tox = tox_new(opts, NULL);
    tox_options_free(opts);
    return tox;
}

/* community_toxcore.h on toxcore's own list of the moderators of a group: three moderators and an entry of 32
 * zero bytes put in it, then the save loaded on a new instance. */
static void test_toxcore_moderators(void)
{
    Tox *tox = offline_tox(NULL, 0);
    check(tox != NULL, "toxcore: a Tox instance with no network");
    if (!tox) {
        return;
    }
    Tox_Err_Group_New gerr;
    const uint32_t group = tox_group_new(tox, TOX_GROUP_PRIVACY_STATE_PUBLIC, (const uint8_t *)"test", 4,
                                         (const uint8_t *)"founder", 7, &gerr);
    GC_Chat *chat = gerr == TOX_ERR_GROUP_NEW_OK ? gc_get_group(tox->m->group_handler, (int)group) : NULL;
    check(chat != NULL, "toxcore: a group of its own");
    if (!chat) {
        tox_kill(tox);
        return;
    }
    uint8_t pk[3][EXT_PUBLIC_KEY_SIZE];
    uint8_t sk[EXT_SECRET_KEY_SIZE];
    bool added = true;
    for (int i = 0; i < 3; i++) {
        added = added && create_extended_keypair(pk[i], sk) &&
                mod_list_add_entry(&chat->moderation, get_sig_pk(pk[i]));
        if (i == 1) {
            uint8_t zero[KEY_SIZE];
            memset(zero, 0, sizeof zero);
            added = added && mod_list_add_entry(&chat->moderation, zero);
        }
    }
    sodium_memzero(sk, sizeof sk);
    const size_t save_len = tox_get_savedata_size(tox);
    uint8_t *save = malloc(save_len);
    if (save) {
        tox_get_savedata(tox, save);
    }
    tox_kill(tox);
    Tox *back = save ? offline_tox(save, save_len) : NULL;
    free(save);
    check(added && back != NULL && tox_group_get_number_groups(back) == 1, "toxcore: the save of the group loaded");
    if (!back) {
        return;
    }
    uint8_t keys[4][KEY_SIZE];
    size_t left_out = 99;
    size_t n = toxcore_moderators(back, group, keys, 4, &left_out);
    check(n == 3 && left_out == 1 && memcmp(keys[0], get_enc_key(pk[0]), KEY_SIZE) == 0 &&
              memcmp(keys[1], get_enc_key(pk[1]), KEY_SIZE) == 0 && memcmp(keys[2], get_enc_key(pk[2]), KEY_SIZE) == 0,
          "toxcore: the moderators of the save are their keys in their order, the entry that gives none left out");
    n = toxcore_moderators(back, group, keys, 2, &left_out);
    check(n == 2 && left_out == 2 && memcmp(keys[1], get_enc_key(pk[1]), KEY_SIZE) == 0,
          "toxcore: past cap, the entries are left out");
    n = toxcore_moderators(back, group + 1, keys, 4, &left_out);
    check(n == 0 && left_out == 0, "toxcore: a group that toxcore does not hold gives none");
    tox_kill(back);
}

/* community_toxcore.h: toxcore's list of moderators made into keys for the role of a peer, made again only when
 * the list changes, its count the same or not. */
static void test_toxcore_held_moderators(void)
{
    Tox *tox = offline_tox(NULL, 0);
    Tox_Err_Group_New gerr = TOX_ERR_GROUP_NEW_INIT;
    const uint32_t group = tox ? tox_group_new(tox, TOX_GROUP_PRIVACY_STATE_PUBLIC, (const uint8_t *)"test", 4,
                                               (const uint8_t *)"founder", 7, &gerr)
                               : UINT32_MAX;
    GC_Chat *chat = gerr == TOX_ERR_GROUP_NEW_OK ? gc_get_group(tox->m->group_handler, (int)group) : NULL;
    check(chat != NULL, "toxcore: a group of its own, for the moderators it holds");
    if (!chat) {
        if (tox) {
            tox_kill(tox);
        }
        return;
    }
    static Toxcore_Moderators held;
    memset(&held, 0, sizeof held);
    uint8_t pk[3][EXT_PUBLIC_KEY_SIZE];
    uint8_t sk[EXT_SECRET_KEY_SIZE];
    bool made = true;
    for (int i = 0; i < 3; i++) {
        made = made && create_extended_keypair(pk[i], sk);
    }
    sodium_memzero(sk, sizeof sk);
    check(made && !toxcore_holds_moderator(&held, tox, group, get_enc_key(pk[0])) && held.makes == 1,
          "toxcore: a list of no moderators holds no key, made into keys once");
    const bool added = mod_list_add_entry(&chat->moderation, get_sig_pk(pk[0])) &&
                       mod_list_add_entry(&chat->moderation, get_sig_pk(pk[1]));
    check(added && toxcore_holds_moderator(&held, tox, group, get_enc_key(pk[0])) &&
              toxcore_holds_moderator(&held, tox, group, get_enc_key(pk[1])) &&
              !toxcore_holds_moderator(&held, tox, group, get_enc_key(pk[2])) && held.makes == 2,
          "toxcore: two moderators put on the list are held by their keys, and a third key is not, made once more");
    check(!toxcore_holds_moderator(&held, tox, group, get_sig_pk(pk[0])) && held.makes == 2,
          "toxcore: the signature key of a moderator is not the key held for them");
    const bool swapped = mod_list_remove_entry(&chat->moderation, get_sig_pk(pk[1])) &&
                         mod_list_add_entry(&chat->moderation, get_sig_pk(pk[2]));
    check(swapped && !toxcore_holds_moderator(&held, tox, group, get_enc_key(pk[1])) &&
              toxcore_holds_moderator(&held, tox, group, get_enc_key(pk[2])) && held.makes == 3,
          "toxcore: a moderator taken off and another put on, the count the same, makes the keys once more");
    uint8_t zero[KEY_SIZE];
    memset(zero, 0, sizeof zero);
    check(mod_list_add_entry(&chat->moderation, zero) && !toxcore_holds_moderator(&held, tox, group, zero) &&
              toxcore_holds_moderator(&held, tox, group, get_enc_key(pk[0])) && held.makes == 4,
          "toxcore: an entry that gives no key holds none, and the others still are");
    check(!toxcore_holds_moderator(&held, tox, group + 1, get_enc_key(pk[0])),
          "toxcore: a group that toxcore does not hold holds no moderator");
    tox_kill(tox);
}

/* community_toxcore.h: the lines about the peers that toxcore gives as moderators while its list does not hold their
 * key, at most one an hour about a key and about at most TOXCORE_TOLD_KEYS keys, with how many were not due. */
static void test_toxcore_told(void)
{
    static Toxcore_Moderators held;
    memset(&held, 0, sizeof held);
    uint8_t x[KEY_SIZE];
    uint8_t y[KEY_SIZE];
    uint8_t z[KEY_SIZE];
    fill_key(x, 0x51, 0x01);
    fill_key(y, 0x52, 0x02);
    fill_key(z, 0x53, 0x03);
    const uint64_t t0 = UINT64_C(5000000);
    unsigned not_told = 99;
    check(toxcore_tell_due(&held, x, t0, &not_told) && not_told == 0, "toxcore: the first line about a key is due");
    check(!toxcore_tell_due(&held, x, t0 + 60000, &not_told), "toxcore: a line about the same key in the hour is not");
    check(toxcore_tell_due(&held, y, t0 + 120000, &not_told) && not_told == 1,
          "toxcore: a line about another key is due, and says that one was not");
    check(toxcore_tell_due(&held, x, t0 + TOXCORE_TOLD_MS, &not_told) && not_told == 0,
          "toxcore: a line about the first key is due an hour after the last about it");
    bool all = true;
    for (int i = 2; i < TOXCORE_TOLD_KEYS; i++) {
        uint8_t k[KEY_SIZE];
        fill_key(k, 0x60, (uint8_t)i);
        all = all && toxcore_tell_due(&held, k, t0 + TOXCORE_TOLD_MS + 1000, &not_told);
    }
    check(all && !toxcore_tell_due(&held, z, t0 + TOXCORE_TOLD_MS + 2000, &not_told),
          "toxcore: with lines about TOXCORE_TOLD_KEYS keys in the hour, a line about one more is not due");
    check(toxcore_tell_due(&held, z, t0 + 120000 + TOXCORE_TOLD_MS, &not_told) && not_told == 1,
          "toxcore: once the oldest of them is an hour old, it is, and says that one was not");
}

/* ---- community_toxcore.h with the keeper, on a mesh of its own on 127.0.0.1 (rule 54) ------------------------ */

#define MESH_NODES     6
#define MESH_PORT_FROM 35100
#define MESH_PORT_TO   35199
#define MESH_LINES     32
/* A join that the founder does not list in MESH_JOIN_MS is left and asked again, at most MESH_JOIN_TRIES times in
 * all: now and then the joiner and the founder never list each other after the invite was accepted. C's join is
 * asked at most MESH_C_TRIES times: a toxcore that takes a group peer only with the encryption key of its signature
 * key never lists C. */
#define MESH_JOIN_MS    15000
#define MESH_JOIN_TRIES 4
#define MESH_C_TRIES    2

typedef struct {
    bool got;
    uint32_t friend_number;
    uint8_t data[4096];
    size_t len;
} Mesh_Invite;

/* The founder A with the keeper, as khandaq_community.c runs it; B, whom it makes a moderator; D, a member; and C,
 * who joins with B's signature key put in its own state of the group and a key of its own. A toxcore that takes a
 * group peer only with the encryption key of its signature key does not take C. D stands for such a peer with any
 * toxcore, by its role changed to moderator in A's toxcore (mesh_set_role_on_a), only in this test. */
typedef struct {
    Tox *all[MESH_NODES + 4];
    size_t count;
    Tox *a, *b, *c, *d;
    uint32_t group_a, group_b, group_c, group_d;
    uint32_t peer_b, peer_c, peer_d; /* on A */
    Mesh_Invite invite_b, invite_c, invite_d;
    unsigned packets_b, packets_c, packets_d; /* the custom packets of B, C and D on A */
    Keeper keeper;
    bool keeper_on;
    Toxcore_Moderators moderators;
    char lines[MESH_LINES][KEEPER_LOG_LINE];
    size_t line_count;
    unsigned joins_again; /* joins left and asked again (MESH_JOIN_TRIES) */
} Mesh;

static Mesh g_mesh;

static uint64_t mesh_now_ms(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000u + (uint64_t)ts.tv_nsec / 1000000u;
}

static Tox *mesh_tox(void)
{
    struct Tox_Options *opts = tox_options_new(NULL);
    if (!opts) {
        return NULL;
    }
    tox_options_set_ipv6_enabled(opts, false);
    tox_options_set_udp_enabled(opts, true);
    tox_options_set_local_discovery_enabled(opts, false);
    tox_options_set_start_port(opts, MESH_PORT_FROM);
    tox_options_set_end_port(opts, MESH_PORT_TO);
    tox_options_set_tcp_port(opts, 0);
    Tox *tox = tox_new(opts, NULL);
    tox_options_free(opts);
    return tox;
}

/* The keeper's calls on A, as khandaq_community.c makes them; the peer's role by toxcore_peer. */
static int mesh_self_role(void *ctx)
{
    Tox_Err_Group_Self_Query err;
    const Tox_Group_Role role = tox_group_self_get_role(g_mesh.a, g_mesh.group_a, &err);
    return err == TOX_ERR_GROUP_SELF_QUERY_OK ? (int)role : MOD_ROLE_NONE;
}

static bool mesh_self_key(void *ctx, uint8_t key[KEY_SIZE])
{
    Tox_Err_Group_Self_Query err;
    return tox_group_self_get_public_key(g_mesh.a, g_mesh.group_a, key, &err) && err == TOX_ERR_GROUP_SELF_QUERY_OK;
}

static bool mesh_peer(void *ctx, uint32_t peer_id, uint8_t key[KEY_SIZE], int *role)
{
    bool unheld;
    return toxcore_peer(&g_mesh.moderators, g_mesh.a, g_mesh.group_a, peer_id, key, role, &unheld);
}

static bool mesh_find(void *ctx, const uint8_t key[KEY_SIZE], uint32_t *peer_id, int *role)
{
    Tox_Err_Group_Peer_Query err;
    const uint32_t n = tox_group_peer_count(g_mesh.a, g_mesh.group_a, &err);
    uint32_t ids[16];
    if (err != TOX_ERR_GROUP_PEER_QUERY_OK || n == 0 || n > 16) {
        return false;
    }
    tox_group_get_peerlist(g_mesh.a, g_mesh.group_a, ids, &err);
    if (err != TOX_ERR_GROUP_PEER_QUERY_OK) {
        return false;
    }
    const uint32_t self_id = tox_group_self_get_peer_id(g_mesh.a, g_mesh.group_a, NULL);
    for (uint32_t i = 0; i < n; i++) {
        uint8_t k[KEY_SIZE];
        int r;
        if (ids[i] != self_id && mesh_peer(ctx, ids[i], k, &r) && memcmp(k, key, KEY_SIZE) == 0) {
            *peer_id = ids[i];
            *role = r;
            return true;
        }
    }
    return false;
}

static size_t mesh_saved_moderators(void *ctx, uint8_t (*keys)[KEY_SIZE], size_t cap, size_t *left_out)
{
    return toxcore_moderators(g_mesh.a, g_mesh.group_a, keys, cap, left_out);
}

static bool mesh_send_private(void *ctx, uint32_t peer_id, const uint8_t *data, size_t len)
{
    return tox_group_send_custom_private_packet(g_mesh.a, g_mesh.group_a, peer_id, true, data, len, NULL);
}

static bool mesh_send_group(void *ctx, const uint8_t *data, size_t len)
{
    return tox_group_send_custom_packet(g_mesh.a, g_mesh.group_a, true, data, len, NULL);
}

static bool mesh_connected(void *ctx)
{
    return tox_group_is_connected(g_mesh.a, g_mesh.group_a, NULL);
}

static bool mesh_admin_of(void *ctx, const uint8_t key[KEY_SIZE], uint8_t admin[KEY_SIZE],
                          char name[MEMBER_NICK_MAX + 1])
{
    return false;
}

static Keeper_Kick mesh_kick(void *ctx, uint32_t peer_id)
{
    Tox_Err_Group_Mod_Kick_Peer err;
    if (!tox_group_mod_kick_peer(g_mesh.a, g_mesh.group_a, peer_id, &err)) {
        return err == TOX_ERR_GROUP_MOD_KICK_PEER_FAIL_SEND ? KEEPER_KICK_NOT_SENT : KEEPER_KICK_REFUSED;
    }
    return KEEPER_KICK_DONE;
}

static void mesh_keep_muted(void *ctx, const uint8_t key[KEY_SIZE])
{
}

static uint64_t mesh_unix_now(void *ctx)
{
    return (uint64_t)time(NULL);
}

static uint64_t mesh_mono_ms(void *ctx)
{
    return mesh_now_ms();
}

static uint32_t mesh_random(void *ctx, uint32_t bound)
{
    return randombytes_uniform(bound);
}

static int mesh_read(void *ctx, const char *file, uint8_t **data, size_t *len)
{
    *data = NULL;
    *len = 0;
    return KEEPER_READ_MISSING;
}

static bool mesh_write(void *ctx, const char *file, const uint8_t *data, size_t len, int *error)
{
    return true;
}

static void mesh_log(void *ctx, const char *line)
{
    snprintf(g_mesh.lines[g_mesh.line_count % MESH_LINES], KEEPER_LOG_LINE, "%s", line);
    g_mesh.line_count++;
}

static const Keeper_Ops g_mesh_ops = {
    .self_role = mesh_self_role,
    .self_key = mesh_self_key,
    .peer = mesh_peer,
    .find = mesh_find,
    .saved_moderators = mesh_saved_moderators,
    .send_private = mesh_send_private,
    .send_group = mesh_send_group,
    .connected = mesh_connected,
    .admin_of = mesh_admin_of,
    .kick = mesh_kick,
    .keep_muted = mesh_keep_muted,
    .unix_now = mesh_unix_now,
    .mono_ms = mesh_mono_ms,
    .random = mesh_random,
    .read = mesh_read,
    .write = mesh_write,
    .log = mesh_log,
};

static void mesh_on_packet(Tox *tox, uint32_t group_number, uint32_t peer_id, const uint8_t *data, size_t length,
                           void *user_data)
{
    if (tox != g_mesh.a || group_number != g_mesh.group_a || !g_mesh.keeper_on) {
        return;
    }
    g_mesh.packets_b += peer_id == g_mesh.peer_b;
    g_mesh.packets_c += peer_id == g_mesh.peer_c;
    g_mesh.packets_d += peer_id == g_mesh.peer_d;
    keeper_packet(&g_mesh.keeper, peer_id, data, length);
}

static void mesh_on_join(Tox *tox, uint32_t group_number, uint32_t peer_id, void *user_data)
{
    if (tox == g_mesh.a && group_number == g_mesh.group_a && g_mesh.keeper_on) {
        keeper_peer_joined(&g_mesh.keeper, peer_id);
    }
}

static void mesh_on_invite(Tox *tox, uint32_t friend_number, const uint8_t *data, size_t length,
                           const uint8_t *group_name, size_t group_name_length, void *user_data)
{
    Mesh_Invite *invite = tox == g_mesh.b ? &g_mesh.invite_b : tox == g_mesh.c ? &g_mesh.invite_c : &g_mesh.invite_d;
    if (length <= sizeof invite->data) {
        memcpy(invite->data, data, length);
        invite->len = length;
        invite->friend_number = friend_number;
        invite->got = true;
    }
}

/* Every instance iterated, and the keeper's clock, for ms. */
static void mesh_run_ms(unsigned ms)
{
    const uint64_t until = mesh_now_ms() + ms;
    while (mesh_now_ms() < until) {
        for (size_t i = 0; i < g_mesh.count; i++) {
            tox_iterate(g_mesh.all[i], NULL);
        }
        if (g_mesh.keeper_on) {
            keeper_tick(&g_mesh.keeper);
        }
        const struct timespec pause = {0, 5 * 1000 * 1000};
        nanosleep(&pause, NULL);
    }
}

static bool mesh_friends_online(void)
{
    for (uint32_t i = 0; i < 3; i++) {
        if (tox_friend_get_connection_status(g_mesh.a, i, NULL) == TOX_CONNECTION_NONE) {
            return false;
        }
    }
    return true;
}

/* The peer id on A of the peer whose own key in the group this is, or UINT32_MAX. */
static uint32_t mesh_peer_of(const uint8_t key[KEY_SIZE])
{
    uint32_t peer_id;
    int role;
    return mesh_find(NULL, key, &peer_id, &role) ? peer_id : UINT32_MAX;
}

/* t accepts A's invite, sent to A's contact friend_number; then A lists them, or UINT32_MAX. Before they go,
 * change runs on t's new state of the group. A join that A does not list in MESH_JOIN_MS is left and asked
 * again, at most tries times in all. */
static uint32_t mesh_join(Tox *t, uint32_t friend_number, Mesh_Invite *invite, const char *nick, uint32_t *group,
                          void (*change)(void), int tries)
{
    for (int tried = 0; tried < tries; tried++) {
        if (tried > 0) {
            tox_group_leave(t, *group, NULL, 0, NULL);
            g_mesh.joins_again++;
        }
        invite->got = false;
        tox_group_invite_friend(g_mesh.a, g_mesh.group_a, friend_number, NULL);
        for (int i = 0; i < 100 && !invite->got; i++) {
            mesh_run_ms(100);
        }
        if (!invite->got) {
            return UINT32_MAX;
        }
        Tox_Err_Group_Invite_Accept err;
        *group = tox_group_invite_accept(t, invite->friend_number, invite->data, invite->len, (const uint8_t *)nick,
                                         strlen(nick), NULL, 0, &err);
        if (err != TOX_ERR_GROUP_INVITE_ACCEPT_OK) {
            return UINT32_MAX;
        }
        if (change) {
            change();
        }
        uint8_t key[KEY_SIZE];
        tox_group_self_get_public_key(t, *group, key, NULL);
        for (unsigned waited = 0; waited < MESH_JOIN_MS; waited += 100) {
            mesh_run_ms(100);
            const uint32_t peer_id = mesh_peer_of(key);
            if (peer_id != UINT32_MAX) {
                return peer_id;
            }
        }
    }
    return UINT32_MAX;
}

/* C shows B's signature key, with the key of its own: in its own key of the group and in its own peer. */
static void mesh_show_signature_key_of_b(void)
{
    const GC_Chat *of_b = gc_get_group(g_mesh.b->m->group_handler, (int)g_mesh.group_b);
    GC_Chat *of_c = gc_get_group(g_mesh.c->m->group_handler, (int)g_mesh.group_c);
    if (of_b && of_c) {
        memcpy(of_c->self_public_key + ENC_PUBLIC_KEY_SIZE, of_b->self_public_key + ENC_PUBLIC_KEY_SIZE,
               SIG_PUBLIC_KEY_SIZE);
        memcpy(of_c->group[0].gconn.addr.public_key + ENC_PUBLIC_KEY_SIZE,
               of_b->self_public_key + ENC_PUBLIC_KEY_SIZE, SIG_PUBLIC_KEY_SIZE);
    }
}

/* The role of the peer of this key in A's own record of them in toxcore, which tox_group_peer_get_role gives, set to
 * role: in this test alone, never in the founder. toxcore sends nothing for it, and works the roles of its peers out
 * again only at a change of a role or of its lists of moderators and sanctions, or at the info of a peer. */
static bool mesh_set_role_on_a(const uint8_t key[KEY_SIZE], Group_Role role)
{
    GC_Chat *chat = gc_get_group(g_mesh.a->m->group_handler, (int)g_mesh.group_a);
    const int peer_number = chat != NULL ? get_peer_number_of_enc_pk(chat, key, true) : -1;
    if (peer_number <= 0) {
        return false; /* 0 is A itself */
    }
    chat->group[peer_number].role = role;
    return true;
}

/* Whether toxcore on A lists A itself and the peers of these two keys alone. */
static bool mesh_lists_alone(const uint8_t key_1[KEY_SIZE], const uint8_t key_2[KEY_SIZE])
{
    Tox_Err_Group_Peer_Query err;
    const uint32_t n = tox_group_peer_count(g_mesh.a, g_mesh.group_a, &err);
    uint32_t ids[16];
    if (err != TOX_ERR_GROUP_PEER_QUERY_OK || n > 16) {
        return false;
    }
    tox_group_get_peerlist(g_mesh.a, g_mesh.group_a, ids, &err);
    if (err != TOX_ERR_GROUP_PEER_QUERY_OK) {
        return false;
    }
    const uint32_t self_id = tox_group_self_get_peer_id(g_mesh.a, g_mesh.group_a, NULL);
    unsigned others = 0;
    unsigned known = 0;
    for (uint32_t i = 0; i < n; i++) {
        if (ids[i] == self_id) {
            continue;
        }
        uint8_t k[KEY_SIZE];
        others++;
        known += tox_group_peer_get_public_key(g_mesh.a, g_mesh.group_a, ids[i], k, NULL) &&
                 (memcmp(k, key_1, KEY_SIZE) == 0 || memcmp(k, key_2, KEY_SIZE) == 0);
    }
    return others == 2 && known == 2;
}

/* The founder's members as toxcore_members lists them: for /peers, or with itself for its commands. */
static Member *mesh_members(bool include_self, size_t *count)
{
    return toxcore_members(&g_mesh.moderators, g_mesh.a, g_mesh.group_a, include_self, count);
}

/* The role of the member of key among members, or -1 for none. */
static int mesh_role_among(const Member *members, size_t count, const uint8_t key[KEY_SIZE])
{
    for (size_t i = 0; i < count; i++) {
        if (memcmp(members[i].key, key, KEY_SIZE) == 0) {
            return (int)members[i].role;
        }
    }
    return -1;
}

/* Whether the founder's /peers reply now has the line of the member of key with role. */
static bool mesh_peers_show(const uint8_t key[KEY_SIZE], const char *role)
{
    size_t count = 0;
    Member *members = mesh_members(false, &count);
    char reply[128 + PEERS_MAX_LINES * (SHOWN_TAG_LEN + 12 + MEMBER_NICK_MAX + 2)];
    format_peers(members, count, reply, sizeof reply);
    free(members);
    char tag[SHOWN_TAG_LEN + 1];
    key_shown_tag(key, tag);
    char line[SHOWN_TAG_LEN + 16];
    snprintf(line, sizeof line, "\n%s %s ", tag, role);
    return strstr(reply, line) != NULL;
}

/* A ban of key, sent by t to the group as a manager's device sends it (rule 22). */
static bool mesh_send_ban(Tox *t, uint32_t group, const uint8_t key[KEY_SIZE])
{
    Mod_Entry ban;
    mod_entry_make(&ban, MOD_BAN, key, (uint64_t)time(NULL), MOD_ANCHOR_NONE, NULL);
    uint8_t packet[MOD_ENTRIES_PACKET_MAX];
    const size_t n = mod_entries_packet(packet, MOD_FLAG_CHANGE, &ban, 1);
    return tox_group_send_custom_packet(t, group, true, packet, n, NULL);
}

static void mesh_end(unsigned failed_before)
{
    if (g_mesh.joins_again > 0) {
        fprintf(stderr, "      mesh: %u join(s) left and asked again\n", g_mesh.joins_again);
    }
    if (g_fail > failed_before) {
        const size_t from = g_mesh.line_count > MESH_LINES ? g_mesh.line_count - MESH_LINES : 0;
        for (size_t i = from; i < g_mesh.line_count; i++) {
            fprintf(stderr, "      keeper: %s\n", g_mesh.lines[i % MESH_LINES]);
        }
    }
    for (size_t i = 0; i < g_mesh.count; i++) {
        tox_kill(g_mesh.all[i]);
    }
    g_mesh.count = 0;
}

/* C, whom toxcore on A took with B's signature key: toxcore gives C as a moderator, and the founder takes C for a
 * member, in /peers too, takes no ban of D from C and keeps no key of C as a moderator's. */
static void mesh_check_c(const uint8_t key_b[KEY_SIZE], const uint8_t key_d[KEY_SIZE])
{
    mesh_run_ms(3000);
    uint8_t key_c[KEY_SIZE];
    tox_group_self_get_public_key(g_mesh.c, g_mesh.group_c, key_c, NULL);
    check(tox_group_peer_get_role(g_mesh.a, g_mesh.group_a, g_mesh.peer_b, NULL) == TOX_GROUP_ROLE_MODERATOR &&
              tox_group_peer_get_role(g_mesh.a, g_mesh.group_a, g_mesh.peer_c, NULL) == TOX_GROUP_ROLE_MODERATOR &&
              memcmp(key_b, key_c, KEY_SIZE) != 0,
          "mesh: toxcore on the founder gives B as a moderator, and C, with B's signature key and a key of its own");

    uint8_t key[KEY_SIZE];
    int role = MOD_ROLE_NONE;
    bool unheld = true;
    check(toxcore_peer(&g_mesh.moderators, g_mesh.a, g_mesh.group_a, g_mesh.peer_b, key, &role, &unheld) &&
              role == MOD_ROLE_MODERATOR && !unheld,
          "toxcore: the founder takes B for a moderator");
    check(toxcore_peer(&g_mesh.moderators, g_mesh.a, g_mesh.group_a, g_mesh.peer_c, key, &role, &unheld) &&
              role == MOD_ROLE_USER && unheld,
          "toxcore: the founder takes C for a member, whom toxcore gives as a moderator");
    check(mesh_peers_show(key_b, "moderator") && mesh_peers_show(key_c, "user"),
          "mesh: /peers on the founder gives B as a moderator and C as a member");

    const bool sent_c = mesh_send_ban(g_mesh.c, g_mesh.group_c, key_d);
    for (int i = 0; i < 200 && g_mesh.packets_c == 0; i++) {
        mesh_run_ms(100);
    }
    mesh_run_ms(1000);
    check(sent_c && g_mesh.packets_c > 0, "mesh: the founder got C's packet with a ban of D");
    check(!mod_store_banned(&g_mesh.keeper.store, key_d), "mesh: the founder took no ban of D from C");
    check(!keeper_is_moderator(&g_mesh.keeper, key_c), "mesh: the founder keeps no key of C as a moderator's");
}

/* D stands for a peer whom toxcore on A gives as a moderator while its list of moderators does not hold their key,
 * by its role changed to moderator in A's toxcore; the list holds B's signature key alone. The founder takes D for
 * a member, in /peers and in its members for the commands too, takes no ban from D and keeps no key of D as a
 * moderator's. Then D's role on A is a member's again. */
static void mesh_check_d(const uint8_t key_b[KEY_SIZE], const uint8_t key_d[KEY_SIZE])
{
    const bool changed = mesh_set_role_on_a(key_d, GR_MODERATOR);
    check(changed &&
              tox_group_peer_get_role(g_mesh.a, g_mesh.group_a, g_mesh.peer_d, NULL) == TOX_GROUP_ROLE_MODERATOR &&
              tox_group_peer_get_role(g_mesh.a, g_mesh.group_a, g_mesh.peer_b, NULL) == TOX_GROUP_ROLE_MODERATOR,
          "mesh: with D's role changed to moderator in the founder's toxcore, it gives B and D as moderators");

    uint8_t key[KEY_SIZE];
    int role = MOD_ROLE_NONE;
    bool unheld = true;
    const bool b_taken = toxcore_peer(&g_mesh.moderators, g_mesh.a, g_mesh.group_a, g_mesh.peer_b, key, &role,
                                      &unheld) &&
                         role == MOD_ROLE_MODERATOR && !unheld;
    check(b_taken &&
              toxcore_peer(&g_mesh.moderators, g_mesh.a, g_mesh.group_a, g_mesh.peer_d, key, &role, &unheld) &&
              role == MOD_ROLE_USER && unheld,
          "toxcore: the founder takes B for a moderator, and D for a member, whom toxcore gives as a moderator");
    check(mesh_peers_show(key_b, "moderator") && mesh_peers_show(key_d, "user"),
          "mesh: /peers on the founder gives B as a moderator and D as a member");
    size_t count = 0;
    Member *members = mesh_members(true, &count);
    bool self_founder = false;
    for (size_t i = 0; i < count; i++) {
        self_founder = self_founder || (members[i].is_self && members[i].role == TOX_GROUP_ROLE_FOUNDER);
    }
    const int role_d = mesh_role_among(members, count, key_d);
    free(members);
    check(role_d == (int)TOX_GROUP_ROLE_USER && self_founder,
          "mesh: the founder's members for its commands give D as a member, and itself as the founder");

    uint8_t nobody[KEY_SIZE]; /* the key of no member */
    fill_key(nobody, 0x5A, 0xA5);
    const bool sent_d = mesh_send_ban(g_mesh.d, g_mesh.group_d, nobody);
    for (int i = 0; i < 200 && g_mesh.packets_d == 0; i++) {
        mesh_run_ms(100);
    }
    mesh_run_ms(1000);
    check(sent_d && g_mesh.packets_d > 0 &&
              tox_group_peer_get_role(g_mesh.a, g_mesh.group_a, g_mesh.peer_d, NULL) == TOX_GROUP_ROLE_MODERATOR,
          "mesh: the founder got D's packet with a ban, its toxcore giving D as a moderator still");
    check(!mod_store_banned(&g_mesh.keeper.store, nobody), "mesh: the founder took no ban from D");
    check(!keeper_is_moderator(&g_mesh.keeper, key_d), "mesh: the founder keeps no key of D as a moderator's");
    mesh_set_role_on_a(key_d, GR_USER);
}

/* The founder A takes for a member a peer whom toxcore gives as a moderator while its list of moderators does not
 * hold their key: C, who joins with B's signature key, when toxcore takes C; and with any toxcore D, whose role the
 * test changes to moderator in A's toxcore. Their ban is not taken, their key is not kept as a moderator's, /peers
 * gives them as members, and B is a moderator still, whose ban of D is taken (rule 54). A toxcore that takes a
 * group peer only with the encryption key of its signature key does not take C, and the founder does not see C. */
static void test_toxcore_moderator_on_a_mesh(void)
{
    const unsigned failed_before = g_fail;
    memset(&g_mesh, 0, sizeof g_mesh);
    g_mesh.peer_b = g_mesh.peer_c = g_mesh.peer_d = UINT32_MAX;
    bool made = true;
    for (size_t i = 0; i < MESH_NODES + 4; i++) {
        Tox *tox = mesh_tox();
        made = made && tox != NULL;
        if (tox) {
            g_mesh.all[g_mesh.count++] = tox;
        }
    }
    check(made, "mesh: ten Tox instances on 127.0.0.1");
    if (!made) {
        mesh_end(failed_before);
        return;
    }
    g_mesh.a = g_mesh.all[MESH_NODES];
    g_mesh.b = g_mesh.all[MESH_NODES + 1];
    g_mesh.c = g_mesh.all[MESH_NODES + 2];
    g_mesh.d = g_mesh.all[MESH_NODES + 3];
    for (size_t i = 0; i < g_mesh.count; i++) {
        for (size_t j = 0; j < MESH_NODES; j++) {
            if (i != j) {
                uint8_t dht_id[TOX_PUBLIC_KEY_SIZE];
                tox_self_get_dht_id(g_mesh.all[j], dht_id);
                tox_bootstrap(g_mesh.all[i], "127.0.0.1", tox_self_get_udp_port(g_mesh.all[j], NULL), dht_id, NULL);
            }
        }
    }
    uint8_t key_a[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_public_key(g_mesh.a, key_a);
    Tox *const contacts[3] = {g_mesh.b, g_mesh.c, g_mesh.d};
    for (int i = 0; i < 3; i++) {
        uint8_t key[TOX_PUBLIC_KEY_SIZE];
        tox_self_get_public_key(contacts[i], key);
        tox_friend_add_norequest(g_mesh.a, key, NULL);
        tox_friend_add_norequest(contacts[i], key_a, NULL);
        tox_callback_group_invite(contacts[i], mesh_on_invite);
    }
    for (int i = 0; i < 1200 && !mesh_friends_online(); i++) {
        mesh_run_ms(100);
    }
    check(mesh_friends_online(), "mesh: the founder and its three contacts are online");
    Tox_Err_Group_New gerr = TOX_ERR_GROUP_NEW_INIT;
    if (mesh_friends_online()) {
        g_mesh.group_a = tox_group_new(g_mesh.a, TOX_GROUP_PRIVACY_STATE_PUBLIC, (const uint8_t *)"mesh", 4,
                                       (const uint8_t *)"founder", 7, &gerr);
    }
    if (gerr != TOX_ERR_GROUP_NEW_OK) {
        mesh_end(failed_before);
        return;
    }
    tox_callback_group_custom_packet(g_mesh.a, mesh_on_packet);
    tox_callback_group_custom_private_packet(g_mesh.a, mesh_on_packet);
    tox_callback_group_peer_join(g_mesh.a, mesh_on_join);
    keeper_init(&g_mesh.keeper, &g_mesh_ops);
    keeper_load(&g_mesh.keeper);
    g_mesh.keeper_on = true;
    mesh_run_ms(500);

    g_mesh.peer_b = mesh_join(g_mesh.b, 0, &g_mesh.invite_b, "moderator", &g_mesh.group_b, NULL, MESH_JOIN_TRIES);
    Tox_Err_Group_Mod_Set_Role serr = TOX_ERR_GROUP_MOD_SET_ROLE_GROUP_NOT_FOUND;
    if (g_mesh.peer_b != UINT32_MAX) {
        mesh_run_ms(2000);
        tox_group_mod_set_role(g_mesh.a, g_mesh.group_a, g_mesh.peer_b, TOX_GROUP_ROLE_MODERATOR, &serr);
        keeper_role_changed(&g_mesh.keeper, g_mesh.peer_b, MOD_ROLE_MODERATOR); /* as the founder's set_role */
        mesh_run_ms(2000);
        g_mesh.peer_d = mesh_join(g_mesh.d, 2, &g_mesh.invite_d, "member", &g_mesh.group_d, NULL, MESH_JOIN_TRIES);
    }
    check(serr == TOX_ERR_GROUP_MOD_SET_ROLE_OK && g_mesh.peer_d != UINT32_MAX,
          "mesh: B and D joined the founder's group, and B was made a moderator");
    if (g_mesh.peer_d == UINT32_MAX) {
        mesh_end(failed_before);
        return;
    }
    mesh_run_ms(2000);
    g_mesh.peer_c = mesh_join(g_mesh.c, 1, &g_mesh.invite_c, "member", &g_mesh.group_c, mesh_show_signature_key_of_b,
                              MESH_C_TRIES);
    uint8_t key_b[KEY_SIZE];
    uint8_t key_d[KEY_SIZE];
    tox_group_self_get_public_key(g_mesh.b, g_mesh.group_b, key_b, NULL);
    tox_group_self_get_public_key(g_mesh.d, g_mesh.group_d, key_d, NULL);
    if (g_mesh.peer_c != UINT32_MAX) {
        fprintf(stderr, "      mesh: toxcore on the founder took C, with B's signature key\n");
        mesh_check_c(key_b, key_d);
    } else {
        fprintf(stderr, "      mesh: toxcore on the founder did not take C, with B's signature key\n");
    }
    mesh_check_d(key_b, key_d);
    if (g_mesh.peer_c == UINT32_MAX) {
        size_t count = 0;
        Member *members = mesh_members(false, &count);
        const bool listed = count == 2 && mesh_role_among(members, count, key_b) >= 0 &&
                            mesh_role_among(members, count, key_d) >= 0;
        free(members);
        check(mesh_lists_alone(key_b, key_d) && listed,
              "mesh: the founder does not see C: its toxcore and its /peers list B and D alone");
    }

    uint8_t key[KEY_SIZE];
    int role = MOD_ROLE_NONE;
    bool unheld = true;
    check(tox_group_peer_get_role(g_mesh.a, g_mesh.group_a, g_mesh.peer_b, NULL) == TOX_GROUP_ROLE_MODERATOR &&
              toxcore_peer(&g_mesh.moderators, g_mesh.a, g_mesh.group_a, g_mesh.peer_b, key, &role, &unheld) &&
              role == MOD_ROLE_MODERATOR && keeper_is_moderator(&g_mesh.keeper, key_b),
          "mesh: B is a moderator still, to toxcore and to the founder, and kept as one");

    const bool sent_b = mesh_send_ban(g_mesh.b, g_mesh.group_b, key_d);
    for (int i = 0; i < 200 && g_mesh.packets_b == 0; i++) {
        mesh_run_ms(100);
    }
    mesh_run_ms(1000);
    check(sent_b && g_mesh.packets_b > 0 && mod_store_banned(&g_mesh.keeper.store, key_d),
          "mesh: the founder took B's ban of D");
    mesh_end(failed_before);
}

int main(void)
{
    test_hex();
    test_utf8();
    test_msgv3();
    test_prefixes();
    test_pairing_code();
    test_limit_and_topic();
    test_chunks();
    test_peers();
    test_commands();
    test_toxcore_keys();
    test_toxcore_moderators();
    test_toxcore_held_moderators();
    test_toxcore_told();
    test_toxcore_moderator_on_a_mesh();
    printf("community-unit-test: %u passed, %u failed\n", g_pass, g_fail);
    return g_fail == 0 ? 0 : 1;
}
