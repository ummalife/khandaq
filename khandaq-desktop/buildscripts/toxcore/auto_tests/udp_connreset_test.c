/* KHANDAQ (docs/NETWORK.md rule 72): on Windows, the report of a datagram that went nowhere no longer ends a turn of
 * reading.
 *
 * Windows reports an ICMP message that came back for a datagram a UDP socket sent, port unreachable or time to live
 * exceeded, as an error of the socket's next read: WSAECONNRESET or WSAENETRESET, with the datagrams that came after
 * it still queued. networking_poll() reads the socket until a read fails, so each such report left what was queued
 * behind it for the next turn.
 *
 * A node on loopback, with a Network of its own around the system's that counts its reads and can put an error into
 * one, is sent DATAGRAMS datagrams by a second node; once its socket holds all of their bytes, one turn of
 * networking_poll() must take all of them:
 *   (a) reports: the node sends a datagram to a port nobody holds before the first of them and before every tenth,
 *       REPORTS in all, and no read of its socket ends in a report. A socket without the setting must get the report
 *       of such a datagram, or nothing here can be told.
 *   (b) a WSAECONNRESET put into the read that follows the INJECT_AFTER-th datagram;
 *   (c) the same with WSAENETRESET, which is not logged as an unexpected error either.
 * And:
 *   (d) reads that only ever fail, by turns with either report: the turn ends after at most MAX_READS_PER_TURN
 *       reads.
 *   (e) a system that refuses the setting (as for a TCP socket handed out in place of the UDP one): the node is
 *       still made, and one warning names the setting.
 * Where toxcore is not built for Windows there is nothing to test.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../toxcore/ccompat.h"

#if defined(_WIN32) || defined(__WIN32__) || defined(WIN32)

#include <winsock2.h>
#include <ws2tcpip.h>

#include "../testing/misc_tools.h"
#include "../toxcore/logger.h"
#include "../toxcore/network.h"
#include "check_compat.h"

#define DATAGRAMS 200
#define DATAGRAM_SIZE 32
#define REPORTS 20
#define INJECT_AFTER 50
/* A read, and at most MAX_ICMP_ERROR_REREADS (64) more after reads that ended in a report. */
#define MAX_READS_PER_TURN 65
/* Where reads that only ever fail give up (would block), so that a turn that does not end of itself still ends. */
#define ENDLESS_CAP 10000
#define QUEUE_WAIT_MS 5000
#define REPORT_WAIT_MS 1000
/* Any byte will do: the node has no other handler. */
#define TEST_PACKET 0xfe

typedef struct Test_State {
    /* The node's socket, as the system made it. */
    int sock;
    /* Hand out a TCP socket where the node asks for its UDP socket. */
    bool refuse;
    /* The error put into the read that follows the INJECT_AFTER-th datagram, once; 0 for none. */
    int inject_error;
    bool injected;
    /* Every read fails, by turns with WSAECONNRESET and WSAENETRESET. */
    bool endless;

    uint32_t reads;
    uint32_t datagrams_read;
    /* Reads that ended in WSAECONNRESET or WSAENETRESET from the system. */
    uint32_t reports_read;
    /* Datagrams the node's handler took. */
    uint32_t handled;
    /* Warnings that name the setting, and errors that log a read of the socket as unexpected. */
    uint32_t warnings;
    uint32_t unexpected;
} Test_State;

typedef struct Pair {
    Test_State state;
    Network_Funcs funcs;
    Network network;
    Logger *log;
    Logger *sender_log;
    Networking_Core *node;
    Networking_Core *sender;
    IP_Port node_address;
} Pair;

static const Network *sys_ns;

static int test_socket(void *obj, int domain, int type, int proto)
{
    Test_State *state = (Test_State *)obj;

    if (type != SOCK_DGRAM) {
        return sys_ns->funcs->socket(sys_ns->obj, domain, type, proto);
    }

    state->sock = state->refuse
                  ? sys_ns->funcs->socket(sys_ns->obj, domain, SOCK_STREAM, IPPROTO_TCP)
                  : sys_ns->funcs->socket(sys_ns->obj, domain, type, proto);
    return state->sock;
}

static int test_recvfrom(void *obj, int sock, uint8_t *buf, size_t len, Network_Addr *addr)
{
    Test_State *state = (Test_State *)obj;
    ++state->reads;

    if (state->endless) {
        WSASetLastError(state->reads > ENDLESS_CAP ? WSAEWOULDBLOCK
                        : state->reads % 2 == 1 ? WSAECONNRESET : WSAENETRESET);
        return -1;
    }

    if (state->inject_error != 0 && !state->injected && state->datagrams_read == INJECT_AFTER) {
        state->injected = true;
        WSASetLastError(state->inject_error);
        return -1;
    }

    const int ret = sys_ns->funcs->recvfrom(sys_ns->obj, sock, buf, len, addr);

    if (ret >= 0) {
        ++state->datagrams_read;
        return ret;
    }

    const int error = WSAGetLastError();

    if (error == WSAECONNRESET || error == WSAENETRESET) {
        ++state->reports_read;
    }

    WSASetLastError(error);
    return ret;
}

static void count_log(void *context, Logger_Level level, const char *file, int line, const char *func,
                      const char *message, void *userdata)
{
    Test_State *state = (Test_State *)context;

    if (level == LOGGER_LEVEL_WARNING && strstr(message, "SIO_UDP_CONNRESET") != nullptr) {
        ++state->warnings;
    }

    if (level == LOGGER_LEVEL_ERROR && strstr(message, "unexpected error reading from socket") != nullptr) {
        ++state->unexpected;
    }
}

static int take_datagram(void *object, const IP_Port *ip_port, const uint8_t *data, uint16_t length, void *userdata)
{
    Test_State *state = (Test_State *)object;
    ++state->handled;
    return 0;
}

static IP loopback(void)
{
    IP ip;
    ip_init(&ip, false);
    ip.ip.v4 = get_ip4_loopback();
    return ip;
}

/* Makes the node, on the Network of the test, and unless it is to be refused, the node that sends it datagrams. */
static bool open_pair(Pair *pair, bool refuse)
{
    memset(pair, 0, sizeof(*pair));
    pair->state.sock = -1;
    pair->state.refuse = refuse;
    pair->funcs = *sys_ns->funcs;
    pair->funcs.socket = test_socket;
    pair->funcs.recvfrom = test_recvfrom;
    pair->network.funcs = &pair->funcs;
    pair->network.obj = &pair->state;
    pair->log = logger_new();
    pair->sender_log = logger_new();
    ck_assert(pair->log != nullptr && pair->sender_log != nullptr);
    logger_callback_log(pair->log, count_log, &pair->state, nullptr);

    const IP ip = loopback();
    pair->node = new_networking_ex(pair->log, &pair->network, &ip, TOX_PORTRANGE_FROM, TOX_PORTRANGE_TO, nullptr);

    if (refuse || pair->node == nullptr) {
        return pair->node != nullptr;
    }

    pair->sender = new_networking_ex(pair->sender_log, sys_ns, &ip, TOX_PORTRANGE_FROM, TOX_PORTRANGE_TO, nullptr);

    if (pair->sender == nullptr) {
        return false;
    }

    networking_registerhandler(pair->node, TEST_PACKET, take_datagram, &pair->state);
    pair->node_address.ip = ip;
    pair->node_address.port = net_port(pair->node);
    return true;
}

static void close_pair(Pair *pair)
{
    kill_networking(pair->sender);
    kill_networking(pair->node);
    logger_kill(pair->sender_log);
    logger_kill(pair->log);
}

static SOCKET open_plain_socket(struct sockaddr_in *addr)
{
    const SOCKET sock = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    ck_assert(sock != INVALID_SOCKET);
    memset(addr, 0, sizeof(*addr));
    addr->sin_family = AF_INET;
    addr->sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    int len = sizeof(*addr);
    ck_assert(bind(sock, (struct sockaddr *)addr, sizeof(*addr)) == 0);
    ck_assert(getsockname(sock, (struct sockaddr *)addr, &len) == 0);
    u_long nonblock = 1;
    ck_assert(ioctlsocket(sock, FIONBIO, &nonblock) == 0);
    return sock;
}

/* A port of 127.0.0.1 that nobody holds: the port of a socket that is closed again, in network order. */
static uint16_t port_nobody_holds(void)
{
    struct sockaddr_in addr;
    const SOCKET sock = open_plain_socket(&addr);
    closesocket(sock);
    return addr.sin_port;
}

/* Whether a socket without the setting gets the report of a datagram it sent to `port`; `got` is what its read gave
 * otherwise. If not, this system does not report such datagrams, and (a) cannot tell the setting. */
static bool system_reports(uint16_t port, int *got)
{
    struct sockaddr_in addr;
    const SOCKET sock = open_plain_socket(&addr);
    addr.sin_port = port;
    ck_assert(sendto(sock, "x", 1, 0, (const struct sockaddr *)&addr, sizeof(addr)) == 1);
    *got = WSAEWOULDBLOCK;

    for (uint32_t waited = 0; waited < REPORT_WAIT_MS; waited += 10) {
        char buf[8];
        const int ret = recvfrom(sock, buf, sizeof(buf), 0, nullptr, nullptr);
        *got = ret < 0 ? WSAGetLastError() : 0;

        if (*got != WSAEWOULDBLOCK) {
            break;
        }

        c_sleep(10);
    }

    closesocket(sock);
    return *got == WSAECONNRESET;
}

/* Sends the node DATAGRAMS datagrams from the other node, with a datagram of the node to `dead` before the first
 * and before every tenth if `dead` is given, and waits until the node's socket holds all of their bytes; says why
 * not. */
static bool queue_datagrams(const char *name, Pair *pair, const IP_Port *dead)
{
    uint8_t data[DATAGRAM_SIZE];
    memset(data, 0x5a, sizeof(data));
    data[0] = TEST_PACKET;

    for (uint32_t i = 0; i < DATAGRAMS; ++i) {
        if (dead != nullptr && i % (DATAGRAMS / REPORTS) == 0) {
            if (sendpacket(pair->node, dead, data, 8) != 8) {
                printf("%s: FAIL, the node could not send a datagram to the port nobody holds (error %d)\n", name,
                       WSAGetLastError());
                return false;
            }

            c_sleep(5);
        }

        if (sendpacket(pair->sender, &pair->node_address, data, sizeof(data)) != (int)sizeof(data)) {
            printf("%s: FAIL, the other node could not send datagram %u (error %d)\n", name, i, WSAGetLastError());
            return false;
        }
    }

    for (uint32_t waited = 0; waited < QUEUE_WAIT_MS; waited += 10) {
        if (sys_ns->funcs->recvbuf(sys_ns->obj, pair->state.sock) >= DATAGRAMS * DATAGRAM_SIZE) {
            return true;
        }

        c_sleep(10);
    }

    printf("%s: FAIL, the node's socket did not hold the %d datagrams within %d ms\n", name, DATAGRAMS,
           QUEUE_WAIT_MS);
    return false;
}

static bool case_reports(void)
{
    const char *name = "(a) reports of datagrams that went nowhere";
    const uint16_t dead_port = port_nobody_holds();
    int got = 0;

    if (!system_reports(dead_port, &got)) {
        printf("%s: FAIL, a socket without the setting got no report of a datagram it sent to a port nobody holds "
               "(its read gave %d), so this system cannot tell the setting\n", name, got);
        return false;
    }

    Pair pair;
    bool ok = open_pair(&pair, false);

    if (!ok) {
        printf("%s: FAIL, the nodes were not made\n", name);
    } else {
        IP_Port dead;
        dead.ip = loopback();
        dead.port = dead_port;
        ok = queue_datagrams(name, &pair, &dead);

        if (ok) {
            networking_poll(pair.node, nullptr);
            ok = pair.state.handled == DATAGRAMS && pair.state.reports_read == 0;
            printf("%s: %s, one turn took %u of the %d datagrams queued behind %d datagrams of the node to a port "
                   "nobody holds, in %u reads, %u of which ended in a report\n", name, ok ? "PASS" : "FAIL",
                   pair.state.handled, DATAGRAMS, REPORTS, pair.state.reads, pair.state.reports_read);
        }
    }

    close_pair(&pair);
    return ok;
}

static bool case_put_into_a_read(const char *name, int error)
{
    Pair pair;
    bool ok = open_pair(&pair, false);

    if (!ok) {
        printf("%s: FAIL, the nodes were not made\n", name);
    } else {
        ok = queue_datagrams(name, &pair, nullptr);

        if (ok) {
            pair.state.inject_error = error;
            networking_poll(pair.node, nullptr);
            ok = pair.state.injected && pair.state.handled == DATAGRAMS && pair.state.unexpected == 0;
            printf("%s: %s, one turn took %u of the %d datagrams queued, in %u reads, the error %s put into the "
                   "read after the %d-th; %u unexpected error(s) logged\n", name, ok ? "PASS" : "FAIL",
                   pair.state.handled, DATAGRAMS, pair.state.reads, pair.state.injected ? "was" : "was not",
                   INJECT_AFTER, pair.state.unexpected);
        }
    }

    close_pair(&pair);
    return ok;
}

static bool case_reads_that_only_fail(void)
{
    const char *name = "(d) reads that only ever fail";
    Pair pair;
    bool ok = open_pair(&pair, false);

    if (!ok) {
        printf("%s: FAIL, the nodes were not made\n", name);
    } else {
        pair.state.endless = true;
        networking_poll(pair.node, nullptr);
        ok = pair.state.reads >= 1 && pair.state.reads <= MAX_READS_PER_TURN && pair.state.unexpected == 0;
        printf("%s: %s, the turn ended after %u reads (at most %d); %u unexpected error(s) logged\n", name,
               ok ? "PASS" : "FAIL", pair.state.reads, MAX_READS_PER_TURN, pair.state.unexpected);
    }

    close_pair(&pair);
    return ok;
}

static bool case_refused(void)
{
    const char *name = "(e) a system that refuses the setting";
    Pair pair;
    const bool made = open_pair(&pair, true);
    const bool ok = made && pair.state.warnings == 1;
    printf("%s: %s, the node was %smade, with %u warning(s) that name the setting\n", name, ok ? "PASS" : "FAIL",
           made ? "" : "not ", pair.state.warnings);
    close_pair(&pair);
    return ok;
}

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);
    sys_ns = system_network();
    ck_assert(sys_ns != nullptr);

    uint32_t failed = 0;
    failed += !case_reports();
    failed += !case_put_into_a_read("(b) WSAECONNRESET put into a read", WSAECONNRESET);
    failed += !case_put_into_a_read("(c) WSAENETRESET put into a read", WSAENETRESET);
    failed += !case_reads_that_only_fail();
    failed += !case_refused();

    if (failed > 0) {
        printf("udp_connreset: %u of 5 cases failed\n", failed);
        return 1;
    }

    printf("udp_connreset: all 5 cases passed\n");
    return 0;
}

#else

int main(void)
{
    printf("udp_connreset: toxcore is not built for Windows here, so there is nothing to test\n");
    return 0;
}

#endif
