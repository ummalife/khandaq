/* KHANDAQ (docs/NETWORK.md rule 70): after a time without a pass, toxcore drops the link of each friend that no alive
 * packet went to for FRIEND_CONNECTION_TIMEOUT seconds or more, as that friend has dropped it on its side by then, and
 * keeps the others.
 *
 * Two toxes, friends over UDP on loopback, each on a fake clock and with a Network of its own; a new pair for each
 * case. Tox 0 is away for a while: no pass of it while tox 1 goes on, and then its clock jumps to tox 1's. A friend
 * that dropped tox 0 in that time is turned away by tox 0 while tox 0 holds the old link up, and one alive packet of
 * the friend that waited in tox 0's socket keeps it up for FRIEND_CONNECTION_TIMEOUT seconds more. In (a), (b), (e)
 * and (f) the test makes that case: tox 0 stops right after the pass of tox 1 that sent tox 1's alive packet, and
 * through the time away what tox 1 sends over the old link (NET_PACKET_CRYPTO_DATA, its kill packet too) is lost on
 * the way; all else it sends waits.
 *   (a) without the call, after 40 s away: at its first pass tox 0 counts the alive packet that waited and keeps its
 *       friend online; tox 1, which dropped tox 0 while it was away, sees it again 25 s or more after the return.
 *   (b) with tox_khandaq_drop_quiet_friend_links() before tox 0's first pass, after 40 s away: the call drops 1 link,
 *       tox 0 sees its friend offline at once, and tox 1 sees tox 0 again within 10 s.
 *   (f) in (b), the call again after the first pass of both, while tox 0's new link to its friend is being made: it
 *       drops nothing.
 *   (c) 26 s away that began right before tox 0's next alive packet, 35 s after its last one: the call drops the
 *       link, tox 0 sees its friend offline at once, and both see each other again within 10 s.
 *   (d) 26 s away that began right after tox 0's alive packet: the call drops nothing, and neither sees its friend
 *       offline over the next 20 s.
 *   (e) as (b), after 150 s away, more than FRIEND_DHT_TIMEOUT: tox 1 sees tox 0 again within 10 s.
 *   (g) the bound, at toxcore's whole seconds: with tox 0 stopped right after its alive packet, the call drops
 *       nothing 31.999 s after that packet and drops the link at 32.000 s.
 * Every case prints what it saw; the test fails at the end if any check failed.
 */

#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../testing/misc_tools.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/network.h"
#include "../toxcore/tox.h"
#include "../toxcore/tox_private.h"
#include "check_compat.h"

#define PASS 200
#define CONNECT_PASSES 3000
#define SETTLE_MS 10000
#define FIND_MS 20000
#define AFTER_MS 45000
#define CALM_MS 20000
#define BACK_WITHIN_MS 10000
#define ZOMBIE_AT_LEAST_MS 25000
#define AWAY_MS 40000
#define LONG_AWAY_MS 150000
#define SHORT_AWAY_MS 26000

/* toxcore sends a friend its alive packet at the first pass of a whole second that stands more than
 * FRIEND_PING_INTERVAL (8) past the second of the last one: 9 s apart, at a time that is a whole second. */
#define ALIVE_EVERY_MS 9000

typedef struct Peer {
    uint32_t index;
    Tox *tox;
    uint64_t clock;
    Network network;
    Tox_System system;
    /* what it sends over a link of friends (NET_PACKET_CRYPTO_DATA) is lost on the way */
    bool cut_links;
    Tox_Connection status;
    /* it saw its friend offline */
    bool saw_offline;
} Peer;

static Network_Funcs cutting_funcs;
static int failures = 0;

static void check(bool ok, const char *format, ...)
{
    va_list args;
    va_start(args, format);
    printf("%s ", ok ? "ok:  " : "FAIL:");
    vprintf(format, args);
    printf("\n");
    va_end(args);

    if (!ok) {
        ++failures;
    }
}

static uint64_t peer_clock(void *user_data)
{
    return ((const Peer *)user_data)->clock;
}

static int cutting_sendto(void *obj, int sock, const uint8_t *buf, size_t len, const Network_Addr *addr)
{
    const Peer *peer = (const Peer *)obj;

    if (peer->cut_links && len > 0 && buf[0] == NET_PACKET_CRYPTO_DATA) {
        return (int)len;
    }

    const Network *ns = system_network();
    return ns->funcs->sendto(ns->obj, sock, buf, len, addr);
}

static void on_connection(Tox *tox, uint32_t friend_number, Tox_Connection status, void *user_data)
{
    Peer *peer = (Peer *)user_data;
    peer->status = status;

    if (status == TOX_CONNECTION_NONE) {
        peer->saw_offline = true;
    }
}

static void pass_of(Peer *peer)
{
    /* A datagram on loopback reaches the other socket a little later, so each tox gets its time. */
    tox_iterate(peer->tox, peer);
    peer->clock += PASS;
    c_sleep(1);
}

static void iterate(Peer *peers)
{
    pass_of(&peers[0]);
    pass_of(&peers[1]);
}

static uint32_t alive_of_friend(const Peer *peer)
{
    Tox_Err_Friend_Query err;
    const uint32_t count = tox_khandaq_friend_get_alive_received(peer->tox, 0, &err);
    ck_assert_msg(err == TOX_ERR_FRIEND_QUERY_OK, "tox %u: the count of its friend failed: %d", peer->index, err);
    return count;
}

static uint32_t drop_quiet(Peer *peer)
{
    return tox_khandaq_drop_quiet_friend_links(peer->tox, peer);
}

static void create_peer(Peer *peer, uint32_t index)
{
    peer->index = index;
    peer->clock = 1000000;
    peer->network.funcs = &cutting_funcs;
    peer->network.obj = peer;
    peer->system = tox_default_system();
    peer->system.ns = &peer->network;
    peer->system.mono_time_callback = peer_clock;
    peer->system.mono_time_user_data = peer;

    struct Tox_Options *options = tox_options_new(nullptr);
    ck_assert(options != nullptr);
    tox_options_set_operating_system(options, &peer->system);
    tox_options_set_local_discovery_enabled(options, false);
    tox_options_set_start_port(options, 33545);
    tox_options_set_end_port(options, 33545 + 2000);

    Tox_Err_New err;
    peer->tox = tox_new(options, &err);
    tox_options_free(options);
    ck_assert_msg(peer->tox != nullptr, "tox_new failed: %d", err);

    tox_callback_friend_connection_status(peer->tox, on_connection);
}

/* Two toxes, friends and linked over UDP, then at rest for SETTLE_MS. */
static void start_pair(Peer *peers)
{
    memset(peers, 0, 2 * sizeof(Peer));
    create_peer(&peers[0], 0);
    create_peer(&peers[1], 1);

    uint8_t dht_key[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_dht_id(peers[0].tox, dht_key);
    const uint16_t dht_port = tox_self_get_udp_port(peers[0].tox, nullptr);
    Tox_Err_Bootstrap err;
    tox_bootstrap(peers[1].tox, "localhost", dht_port, dht_key, &err);
    ck_assert(err == TOX_ERR_BOOTSTRAP_OK);

    for (int i = 0; i < 2; ++i) {
        uint8_t key[TOX_PUBLIC_KEY_SIZE];
        tox_self_get_public_key(peers[1 - i].tox, key);
        Tox_Err_Friend_Add add_err;
        tox_friend_add_norequest(peers[i].tox, key, &add_err);
        ck_assert(add_err == TOX_ERR_FRIEND_ADD_OK);
    }

    uint32_t pass = 0;

    while (peers[0].status == TOX_CONNECTION_NONE || peers[1].status == TOX_CONNECTION_NONE) {
        ck_assert_msg(pass < CONNECT_PASSES, "the two did not link in %d passes", CONNECT_PASSES);
        iterate(peers);
        ++pass;
    }

    for (uint64_t t = 0; t < SETTLE_MS; t += PASS) {
        iterate(peers);
    }

    ck_assert_msg(peers[0].status != TOX_CONNECTION_NONE && peers[1].status != TOX_CONNECTION_NONE,
                  "the link went down while the two were at rest");
}

static void end_pair(Peer *peers)
{
    for (int i = 0; i < 2; ++i) {
        tox_kill(peers[i].tox);
    }
}

/* Passes until `counter` counts an alive packet of its friend; returns the clock of the friend's pass that sent it.
 * The friend sends it at the first pass of a whole second and `counter` reads it within that second, so it is the
 * clock of the friend's latest pass that can have sent it, rounded down to the second. `friend_lag` is how many
 * passes of the friend went after that latest pass: 1 when the friend is tox 1, which goes after tox 0 in a pass, so
 * that a packet of its pass is read in the next one; 0 when it is tox 0. */
static uint64_t find_alive(Peer *peers, const Peer *counter, const Peer *friend_peer, uint32_t friend_lag)
{
    const uint32_t before = alive_of_friend(counter);

    for (uint64_t t = 0; t < FIND_MS; t += PASS) {
        iterate(peers);

        if (alive_of_friend(counter) != before) {
            const uint64_t latest = friend_peer->clock - (uint64_t)(friend_lag + 1) * PASS;
            return latest - latest % 1000;
        }
    }

    ck_assert_msg(false, "tox %u counted no alive packet of its friend in %d ms", counter->index, FIND_MS);
    return 0;
}

/* Tox 0 away: passes of tox 1 alone until its clock reads `until`, then tox 0's clock jumps to it. */
static void away_until(Peer *peers, uint64_t until)
{
    while (peers[1].clock < until) {
        pass_of(&peers[1]);
    }

    peers[0].clock = peers[1].clock;
}

/* The zombie model: tox 0 stops right after the pass of tox 1 that sent its alive packet, and is away `away_ms`;
 * what tox 1 sends over the old link in that time is lost. Returns the clock of the return. */
static uint64_t away_after_friend_alive(Peer *peers, uint64_t away_ms)
{
    const uint64_t friend_alive = find_alive(peers, &peers[0], &peers[1], 1);

    while (peers[1].clock <= friend_alive + ALIVE_EVERY_MS) {
        iterate(peers);
    }

    peers[0].saw_offline = false;
    peers[1].saw_offline = false;
    peers[1].cut_links = true;
    away_until(peers, peers[1].clock + away_ms);
    peers[1].cut_links = false;
    return peers[0].clock;
}

/* Passes until both see each other online again, AFTER_MS at most; returns when tox 1 saw tox 0 online again, in ms
 * after `back`, or UINT64_MAX, and puts in `tox0_online_at` when tox 0 saw its friend online again after it saw it
 * offline. */
static uint64_t until_linked(Peer *peers, uint64_t back, uint64_t *tox0_online_at)
{
    uint64_t tox1_at = UINT64_MAX;
    *tox0_online_at = UINT64_MAX;

    for (uint64_t t = 0; t < AFTER_MS; t += PASS) {
        iterate(peers);

        if (*tox0_online_at == UINT64_MAX && peers[0].status != TOX_CONNECTION_NONE && peers[0].saw_offline) {
            *tox0_online_at = peers[0].clock - PASS - back;
        }

        if (tox1_at == UINT64_MAX && peers[1].status != TOX_CONNECTION_NONE) {
            tox1_at = peers[1].clock - PASS - back;
        }

        if (tox1_at != UINT64_MAX && peers[0].status != TOX_CONNECTION_NONE) {
            break;
        }
    }

    return tox1_at;
}

static double seconds(uint64_t ms)
{
    return ms == UINT64_MAX ? -1.0 : (double)ms / 1000.0;
}

/* (a): without the call, the alive packet that waited keeps the old link up on tox 0's side. */
static void case_a(void)
{
    Peer peers[2];
    start_pair(peers);
    const uint64_t back = away_after_friend_alive(peers, AWAY_MS);
    ck_assert_msg(peers[1].saw_offline && peers[0].status != TOX_CONNECTION_NONE,
                  "(a) the model did not hold: tox 1 dropped tox 0 while it was away: %d", peers[1].saw_offline);

    const uint32_t count = alive_of_friend(&peers[0]);
    iterate(peers);
    const uint32_t waited = alive_of_friend(&peers[0]) - count;
    ck_assert_msg(waited == 1, "(a) the model did not hold: tox 0 counted %u alive packets at its first pass", waited);

    uint64_t tox0_at;
    const uint64_t tox1_at = until_linked(peers, back, &tox0_at);
    printf("(a) 40 s away, no call: tox 0 counted %u waiting alive packet, kept its friend online; tox 0 saw it "
           "offline: %s; both online again: tox 0 after %.1f s, tox 1 after %.1f s\n", waited,
           peers[0].saw_offline ? "yes" : "no", seconds(tox0_at), seconds(tox1_at));
    check(tox1_at != UINT64_MAX && tox1_at >= ZOMBIE_AT_LEAST_MS,
          "(a) tox 1 sees tox 0 again %d s or more after the return: %.1f s", ZOMBIE_AT_LEAST_MS / 1000,
          seconds(tox1_at));
    end_pair(peers);
}

/* (b), (e) and (f): the call before tox 0's first pass. */
static void case_b(const char *name, uint64_t away_ms, bool again)
{
    Peer peers[2];
    start_pair(peers);
    const uint64_t back = away_after_friend_alive(peers, away_ms);
    ck_assert_msg(peers[1].saw_offline && peers[0].status != TOX_CONNECTION_NONE,
                  "%s the model did not hold: tox 1 dropped tox 0 while it was away: %d", name, peers[1].saw_offline);

    const uint32_t count = alive_of_friend(&peers[0]);
    const uint32_t dropped = drop_quiet(&peers[0]);
    check(dropped == 1, "%s %u s away: the call drops 1 link: %u", name, (unsigned)(away_ms / 1000), dropped);
    check(peers[0].status == TOX_CONNECTION_NONE, "%s tox 0 sees its friend offline right after the call: %s", name,
          peers[0].status == TOX_CONNECTION_NONE ? "offline" : "online");

    iterate(peers);
    const uint32_t waited = alive_of_friend(&peers[0]) - count;

    if (again) {
        const uint32_t dropped_again = drop_quiet(&peers[0]);
        check(dropped_again == 0, "(f) the call again while the new link is being made drops nothing: %u",
              dropped_again);
    }

    uint64_t tox0_at;
    const uint64_t tox1_at = until_linked(peers, back, &tox0_at);
    printf("%s tox 0 counted %u waiting alive packet; both online again: tox 0 after %.1f s, tox 1 after %.1f s\n",
           name, waited, seconds(tox0_at), seconds(tox1_at));
    check(tox1_at < BACK_WITHIN_MS, "%s tox 1 sees tox 0 again within %d s of the return: %.1f s", name,
          BACK_WITHIN_MS / 1000, seconds(tox1_at));
    end_pair(peers);
}

/* (c): 26 s away that began right before tox 0's next alive packet. */
static void case_c(void)
{
    Peer peers[2];
    start_pair(peers);
    const uint64_t own_alive = find_alive(peers, &peers[1], &peers[0], 0);

    while (peers[0].clock < own_alive + ALIVE_EVERY_MS) {
        iterate(peers);
    }

    peers[0].saw_offline = false;
    peers[1].saw_offline = false;
    away_until(peers, peers[1].clock + SHORT_AWAY_MS);
    const uint64_t back = peers[0].clock;
    const bool friend_dropped = peers[1].saw_offline;

    const uint32_t dropped = drop_quiet(&peers[0]);
    check(dropped == 1, "(c) 26 s away, %.1f s since its alive packet: the call drops 1 link: %u",
          seconds(back - own_alive), dropped);
    check(peers[0].status == TOX_CONNECTION_NONE, "(c) tox 0 sees its friend offline right after the call: %s",
          peers[0].status == TOX_CONNECTION_NONE ? "offline" : "online");

    uint64_t tox0_at;
    const uint64_t tox1_at = until_linked(peers, back, &tox0_at);
    printf("(c) tox 1 dropped tox 0 while it was away: %s; both online again: tox 0 after %.1f s, tox 1 after "
           "%.1f s\n", friend_dropped ? "yes" : "no", seconds(tox0_at), seconds(tox1_at));
    check(tox1_at < BACK_WITHIN_MS && peers[0].status != TOX_CONNECTION_NONE,
          "(c) both see each other again within %d s of the return: tox 1 after %.1f s, tox 0 %s",
          BACK_WITHIN_MS / 1000, seconds(tox1_at), peers[0].status != TOX_CONNECTION_NONE ? "online" : "offline");
    end_pair(peers);
}

/* (d): 26 s away that began right after tox 0's alive packet. */
static void case_d(void)
{
    Peer peers[2];
    start_pair(peers);
    const uint64_t own_alive = find_alive(peers, &peers[1], &peers[0], 0);
    peers[0].saw_offline = false;
    peers[1].saw_offline = false;
    away_until(peers, own_alive + PASS + SHORT_AWAY_MS);
    const uint64_t back = peers[0].clock;

    const uint32_t dropped = drop_quiet(&peers[0]);
    check(dropped == 0, "(d) 26 s away, %.1f s since its alive packet: the call drops nothing: %u",
          seconds(back - own_alive), dropped);

    for (uint64_t t = 0; t < CALM_MS; t += PASS) {
        iterate(peers);
    }

    check(!peers[0].saw_offline && !peers[1].saw_offline,
          "(d) neither sees its friend offline over the %d s after the return: tox 0 %s, tox 1 %s", CALM_MS / 1000,
          peers[0].saw_offline ? "did" : "did not", peers[1].saw_offline ? "did" : "did not");
    end_pair(peers);
}

/* (g): the bound, at toxcore's whole seconds. */
static void case_g(void)
{
    Peer peers[2];
    start_pair(peers);
    const uint64_t own_alive = find_alive(peers, &peers[1], &peers[0], 0);

    peers[0].clock = own_alive + 31999;
    const uint32_t at_31 = drop_quiet(&peers[0]);
    peers[0].clock = own_alive + 32000;
    const uint32_t at_32 = drop_quiet(&peers[0]);
    check(at_31 == 0 && at_32 == 1, "(g) the call 31.999 s after tox 0's alive packet drops nothing: %u; at 32.000 s "
          "it drops the link: %u", at_31, at_32);
    end_pair(peers);
}

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    cutting_funcs = *system_network()->funcs;
    cutting_funcs.sendto = cutting_sendto;

    case_a();
    case_b("(b)", AWAY_MS, true);
    case_c();
    case_d();
    case_b("(e)", LONG_AWAY_MS, false);
    case_g();

    ck_assert_msg(failures == 0, "%d checks of the quiet links failed", failures);
    printf("quiet links: ok\n");
    return 0;
}
