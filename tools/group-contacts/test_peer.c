/*
 * A test peer for the hand passes of SEC-08 (docs/DESIGN-group-member-proof.md), never for a real group: a member of a
 * test group on a DHT node of the test's own that sends one offer of the group exchange naming the ID it is given, and
 * reports whether an accept comes back and what it names. It is what an older or a changed client could send; the
 * clients of this contract answer it only once the contact named confirms the member.
 *
 *   cc -o test_peer test_peer.c -I<toxcore include> -L<toxcore lib> -ltoxcore
 *   test_peer <node key hex> <node port> <member name> <named ID hex> <seconds> [group name [udp port[-last]]]
 *
 * It makes a public group of its own ("Proof walk" unless named), prints its UDP port ("udp port ..."), its chat id
 * ("chat id ...") and its key there ("member key ..."), waits for a member of that name, sends the offer to them, and
 * then reports for the seconds given. Local discovery and IPv6 are off; the only bootstrap node is 127.0.0.1. Its UDP
 * port is the first free one of the range given, 33550-33649 unless given: out of toxcore's own 33445-33545, where a
 * person's own client on the same computer may listen, and within the ports an emulator of a walk sends to it.
 */
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include <tox/tox.h>

static const uint8_t magic[7] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01};
enum { OFFER = 0x61, ACCEPT = 0x62, PACKET = 54 };

static const char *memberName;
static uint32_t groupNumber = UINT32_MAX;
static uint32_t target = UINT32_MAX;
static bool offered;

static int fromHex(const char *hex, uint8_t *out, size_t size)
{
    if (strlen(hex) != size * 2) {
        return -1;
    }
    for (size_t i = 0; i < size; ++i) {
        unsigned int byte;
        if (sscanf(hex + 2 * i, "%2x", &byte) != 1) {
            return -1;
        }
        out[i] = (uint8_t)byte;
    }
    return 0;
}

static void printHex(const uint8_t *bytes, size_t size)
{
    for (size_t i = 0; i < size; ++i) {
        printf("%02X", bytes[i]);
    }
}

static void peerJoined(Tox *tox, uint32_t group, uint32_t peer, void *user)
{
    (void)user;
    uint8_t name[TOX_MAX_NAME_LENGTH + 1] = {0};
    Tox_Err_Group_Peer_Query err;
    size_t size = tox_group_peer_get_name_size(tox, group, peer, &err);
    if (err != TOX_ERR_GROUP_PEER_QUERY_OK || size > TOX_MAX_NAME_LENGTH
        || !tox_group_peer_get_name(tox, group, peer, name, &err)) {
        return;
    }
    printf("member joined: %s\n", name);
    if (strcmp((const char *)name, memberName) == 0) {
        target = peer;
    }
    fflush(stdout);
}

static void privatePacket(Tox *tox, uint32_t group, uint32_t peer, const uint8_t *data, size_t length, void *user)
{
    (void)user;
    if (length != PACKET || memcmp(data, magic, sizeof magic) != 0 || data[7] != ACCEPT) {
        return;
    }
    uint8_t key[TOX_GROUP_PEER_PUBLIC_KEY_SIZE];
    Tox_Err_Group_Peer_Query err;
    tox_group_peer_get_public_key(tox, group, peer, key, &err);
    printf("accept received from member ");
    printHex(key, sizeof key);
    printf(" naming ID ");
    printHex(data + 8, TOX_ADDRESS_SIZE);
    printf("\n");
    fflush(stdout);
}

/** The name of a program without its folder. */
static const char *programName(const char *path)
{
    const char *slash = strrchr(path, '/');
    return slash ? slash + 1 : path;
}

/** "PORT" or "FIRST-LAST" into first and last; false for anything else. */
static bool portRange(const char *text, uint16_t *first, uint16_t *last)
{
    char *end = NULL;
    const long from = strtol(text, &end, 10);
    long to = from;
    if (end != text && *end == '-') {
        const char *rest = end + 1;
        to = strtol(rest, &end, 10);
        if (end == rest) {
            return false;
        }
    }
    if (end == text || *end != '\0' || from < 1 || to < from || to > 65535) {
        return false;
    }
    *first = (uint16_t)from;
    *last = (uint16_t)to;
    return true;
}

int main(int argc, char **argv)
{
    /* An amd64 image run emulated on an arm64 host may hand the program over twice: the first is dropped. */
    if (argc > 1 && strcmp(programName(argv[0]), programName(argv[1])) == 0) {
        ++argv;
        --argc;
    }
    if (argc < 6 || argc > 8) {
        fprintf(stderr, "test_peer <node key hex> <node port> <member name> <named ID hex> <seconds>"
                        " [group name [udp port[-last]]]\n");
        return 2;
    }
    const char *groupName = argc >= 7 ? argv[6] : "Proof walk";
    uint16_t firstPort = 33550, lastPort = 33649;
    if (argc == 8 && !portRange(argv[7], &firstPort, &lastPort)) {
        fprintf(stderr, "a UDP port of 1 to 65535, or a range of them: FIRST-LAST\n");
        return 2;
    }
    if (strlen(groupName) == 0 || strlen(groupName) > TOX_GROUP_MAX_GROUP_NAME_LENGTH) {
        fprintf(stderr, "a group name of 1 to %d bytes\n", TOX_GROUP_MAX_GROUP_NAME_LENGTH);
        return 2;
    }
    uint8_t nodeKey[TOX_PUBLIC_KEY_SIZE], named[TOX_ADDRESS_SIZE];
    if (fromHex(argv[1], nodeKey, sizeof nodeKey) != 0 || fromHex(argv[4], named, sizeof named) != 0) {
        fprintf(stderr, "a key of 64 and an ID of 76 hex characters\n");
        return 2;
    }
    memberName = argv[3];
    srand((unsigned)time(NULL));
    const int seconds = atoi(argv[5]);

    struct Tox_Options *options = tox_options_new(NULL);
    tox_options_set_local_discovery_enabled(options, false);
    tox_options_set_ipv6_enabled(options, false);
    tox_options_set_start_port(options, firstPort);
    tox_options_set_end_port(options, lastPort);
    Tox_Err_New newErr;
    Tox *tox = tox_new(options, &newErr);
    tox_options_free(options);
    if (tox == NULL) {
        fprintf(stderr, "tox_new %d\n", newErr);
        return 1;
    }
    printf("udp port %u\n", (unsigned)tox_self_get_udp_port(tox, NULL));
    fflush(stdout);
    tox_self_set_name(tox, (const uint8_t *)"Test peer", 9, NULL);
    tox_callback_group_peer_join(tox, peerJoined);
    tox_callback_group_custom_private_packet(tox, privatePacket);
    Tox_Err_Bootstrap bootErr;
    tox_bootstrap(tox, "127.0.0.1", (uint16_t)atoi(argv[2]), nodeKey, &bootErr);

    Tox_Err_Group_New groupErr;
    groupNumber = tox_group_new(tox, TOX_GROUP_PRIVACY_STATE_PUBLIC, (const uint8_t *)groupName, strlen(groupName),
                                (const uint8_t *)"Test peer", 9, &groupErr);
    if (groupErr != TOX_ERR_GROUP_NEW_OK) {
        fprintf(stderr, "tox_group_new %d\n", groupErr);
        return 1;
    }
    uint8_t chatId[TOX_GROUP_CHAT_ID_SIZE];
    Tox_Err_Group_State_Queries stateErr;
    tox_group_get_chat_id(tox, groupNumber, chatId, &stateErr);
    printf("chat id ");
    printHex(chatId, sizeof chatId);
    printf("\n");
    uint8_t selfKey[TOX_GROUP_PEER_PUBLIC_KEY_SIZE];
    Tox_Err_Group_Self_Query selfErr;
    tox_group_self_get_public_key(tox, groupNumber, selfKey, &selfErr);
    printf("member key ");
    printHex(selfKey, sizeof selfKey);
    printf("\n");
    fflush(stdout);

    const time_t until = time(NULL) + seconds;
    while (time(NULL) < until) {
        tox_iterate(tox, NULL);
        if (!offered && target != UINT32_MAX) {
            uint8_t packet[PACKET];
            memcpy(packet, magic, sizeof magic);
            packet[7] = OFFER;
            memcpy(packet + 8, named, TOX_ADDRESS_SIZE);
            for (int i = 0; i < 8; ++i) {
                packet[8 + TOX_ADDRESS_SIZE + i] = (uint8_t)(rand() & 0xFF);
            }
            Tox_Err_Group_Send_Custom_Private_Packet sendErr;
            if (tox_group_send_custom_private_packet(tox, groupNumber, target, true, packet, sizeof packet, &sendErr)) {
                offered = true;
                printf("offer sent to %s naming ID ", memberName);
                printHex(named, sizeof named);
                printf("\n");
                fflush(stdout);
            }
        }
        usleep(tox_iteration_interval(tox) * 1000);
    }
    printf("done: %s\n", offered ? "the offer went" : "no member of that name came");
    tox_kill(tox);
    return 0;
}
