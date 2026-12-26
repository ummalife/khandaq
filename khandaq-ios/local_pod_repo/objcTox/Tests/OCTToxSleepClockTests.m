// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <XCTest/XCTest.h>

#import "OCTTox.h"
#import "OCTToxOptions.h"
#import "OCTTox+Private.h"
#import "OCTToxOptions+Private.h"
#import "OCTToxDeviceClock.h"

#import <toxcore/network.h>
#import <toxcore/tox_private.h>
#import <time.h>
#import <unistd.h>

/// How far the clocks of an awake device go between two turns of the loop of a test.
static const uint64_t kOCTSleepTestStepMs = 50;

/**
 * A device of the test: awake or asleep as the test says. Its clocks move only when the test moves them, the one that
 * counts the sleep by the time awake and asleep, the other by the time awake alone.
 */
@interface OCTSleepTestDevice : NSObject <OCTToxDeviceClock>

@property (assign, nonatomic) uint64_t awakeMs;
@property (assign, nonatomic) uint64_t asleepMs;

@end

@implementation OCTSleepTestDevice

- (instancetype)init
{
    self = [super init];

    if (self) {
        // Where the clocks of this device stand, so that toxcore's times look like a phone's.
        _awakeMs = clock_gettime_nsec_np(CLOCK_UPTIME_RAW) / NSEC_PER_MSEC;
    }

    return self;
}

- (uint64_t)sleepCountingMs
{
    return self.awakeMs + self.asleepMs;
}

- (uint64_t)uptimeMs
{
    return self.awakeMs;
}

@end

/// The friend's way to the phone: while it is cut, what the friend sends is lost on the way, so that nothing sent to
/// the phone while it sleeps waits for it in its socket. KHANDAQ (docs/NETWORK.md rule 70): while only the link is cut
/// (`cutLink`), what the friend sends over a link of friends (NET_PACKET_CRYPTO_DATA) is lost, and the rest waits.
typedef struct {
    bool cut;
    bool cutLink;
} OCTSleepTestWay;

static int OCTSleepTestSendTo(void *obj, int sock, const uint8_t *buf, size_t len, const Network_Addr *addr)
{
    const OCTSleepTestWay *way = (const OCTSleepTestWay *)obj;

    if (way->cut || (way->cutLink && len > 0 && buf[0] == NET_PACKET_CRYPTO_DATA)) {
        return (int)len;
    }

    const Network *system = system_network();
    return system->funcs->sendto(system->obj, sock, buf, len, addr);
}

/// The system's network functions, but for sendto, which goes through the friend's way.
static const Network_Funcs *OCTSleepTestNetworkFuncs(void)
{
    static Network_Funcs funcs;
    static dispatch_once_t once;

    dispatch_once(&once, ^{
        funcs = *system_network()->funcs;
        funcs.sendto = OCTSleepTestSendTo;
    });

    return &funcs;
}

/// The friend's toxcore clock: it never sleeps.
static uint64_t OCTSleepTestFriendTimeMs(void *userData)
{
    return [(__bridge OCTSleepTestDevice *)userData sleepCountingMs];
}

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 65): a phone (an OCTTox) and its friend (a Tox), on
 * 127.0.0.1, with clocks of the test. The phone sleeps: it does not iterate, and of its clocks only the one that counts
 * the sleep goes on. Its friend stays awake: it drops the link after toxcore's 32 s without a word and looks for the
 * phone again, but nothing it sends reaches the phone meanwhile, not even the packet that ends the link. As the phone
 * wakes, its first tox_iterate drops the link that went quiet for longer than toxcore gives it, and the two meet again
 * at once: a link the phone still held would turn the friend's new handshakes away until its own 32 s were up.
 *
 * KHANDAQ (docs/NETWORK.md rule 70): the phone runs as the app runs it (iterateOnce) and sleeps right after its friend
 * sent toxcore's alive packet, which waits in the phone's socket, while all else the friend sends over the link is
 * lost on the way. After a minute the link goes before the first tox_iterate, which takes that alive packet; after
 * 20 s it stays.
 */
@interface OCTToxSleepClockTests : XCTestCase {
    OCTSleepTestWay _friendWay;
    /// The phone iterates as the app does (iterateOnce), not by tox_iterate alone.
    BOOL _phoneAsTheApp;
}

@property (strong, nonatomic) OCTSleepTestDevice *phoneDevice;
@property (strong, nonatomic) OCTSleepTestDevice *friendDevice;
@property (strong, nonatomic) OCTTox *phone;
@property (assign, nonatomic) Tox *friendTox;

@end

@implementation OCTToxSleepClockTests

- (void)setUp
{
    [super setUp];

    self.continueAfterFailure = NO;

    _friendWay.cut = false;
    _friendWay.cutLink = false;
    _phoneAsTheApp = NO;
    self.phoneDevice = [OCTSleepTestDevice new];
    self.friendDevice = [OCTSleepTestDevice new];
    self.phone = [self phoneOnDevice:self.phoneDevice firstPort:38445];
    self.friendTox = [self friendOnDevice:self.friendDevice firstPort:38465];
}

- (void)tearDown
{
    self.phone = nil;

    if (self.friendTox) {
        tox_kill(self.friendTox);
        self.friendTox = NULL;
    }

    [super tearDown];
}

#pragma mark - Tests

- (void)testAPhoneThatSleptAMinuteDropsTheQuietLinkAsItWakes
{
    [self meet];
    [self phoneSleepsFor:60000];
    XCTAssertFalse([self friendSeesPhone], @"the friend kept a link that heard nothing for a minute");

    const uint64_t after = [self runWithPhoneAwake:YES for:40000 until:^BOOL {
        return ! [self phoneSeesFriend];
    }];

    XCTAssertLessThanOrEqual(after, (uint64_t)2000, @"the phone saw its friend online %llu ms after it woke", after);
}

- (void)testAPhoneThatSleptAMinuteMeetsItsFriendAgainAtOnce
{
    [self meet];
    [self phoneSleepsFor:60000];

    const uint64_t back = [self runWithPhoneAwake:YES for:60000 until:^BOOL {
        return [self phoneSeesFriend] && [self friendSeesPhone];
    }];

    XCTAssertLessThan(back, (uint64_t)20000, @"the two met again only %llu ms after the phone woke", back);
}

- (void)testAPhoneThatSleptTenSecondsKeepsItsLink
{
    [self meet];
    [self phoneSleepsFor:10000];
    XCTAssertTrue([self friendSeesPhone], @"the friend dropped a link that was quiet for 10 s");

    __block BOOL dropped = NO;
    [self runWithPhoneAwake:YES for:20000 until:^BOOL {
        dropped = ! [self phoneSeesFriend] || ! [self friendSeesPhone];
        return dropped;
    }];

    XCTAssertFalse(dropped, @"a sleep of 10 s, shorter than toxcore gives a quiet link, dropped the link");
}

/**
 * KHANDAQ (docs/NETWORK.md rule 70): the friend drops the link in the minute the phone sleeps, and nothing of the drop
 * reaches the phone, but the friend's alive packet that waited in its socket would hold the link up on the phone's side
 * for 32 s more, while the phone turned the friend's new handshakes away. As the phone wakes, the link no alive packet
 * of the phone went to for a minute goes before the first tox_iterate, and the two meet again at once.
 */
- (void)testAnAlivePacketThatWaitedThroughASleepOfAMinuteHoldsNoLinkUp
{
    _phoneAsTheApp = YES;
    [self meet];
    [self phoneSleepsRightAfterTheFriendsAlivePacketFor:60000];
    XCTAssertFalse([self friendSeesPhone], @"the friend kept a link that heard nothing for a minute");

    [self.phone iterateOnce];
    XCTAssertFalse([self phoneSeesFriend], @"the phone held up a link that its friend dropped while it slept");

    const uint64_t back = [self runWithPhoneAwake:YES for:40000 until:^BOOL {
        return [self phoneSeesFriend] && [self friendSeesPhone];
    }];
    XCTAssertLessThan(back, (uint64_t)3000, @"the two met again only %llu ms after the phone woke", back);
}

/// KHANDAQ (docs/NETWORK.md rule 70): a sleep of 20 s right after the friend's alive packet: an alive packet of the
/// phone went to the friend less than toxcore's 32 s before the wake, and the link stays on both sides.
- (void)testAPhoneThatSleptTwentySecondsRightAfterItsFriendsAlivePacketKeepsItsLink
{
    _phoneAsTheApp = YES;
    [self meet];
    [self phoneSleepsRightAfterTheFriendsAlivePacketFor:20000];
    XCTAssertTrue([self friendSeesPhone], @"the friend dropped a link that was quiet for 20 s");

    __block BOOL dropped = NO;
    [self runWithPhoneAwake:YES for:20000 until:^BOOL {
        dropped = ! [self phoneSeesFriend] || ! [self friendSeesPhone];
        return dropped;
    }];

    XCTAssertFalse(dropped, @"a sleep of 20 s right after the friend's alive packet dropped the link");
}

#pragma mark - The phone and its friend

- (OCTTox *)phoneOnDevice:(OCTSleepTestDevice *)device firstPort:(uint16_t)firstPort
{
    OCTToxOptions *options = [OCTToxOptions new];
    options.udpEnabled = YES;
    options.ipv6Enabled = NO;
    options.localDiscoveryEnabled = NO;
    options.startPort = firstPort;
    options.endPort = firstPort + 19;
    options.deviceClock = device;

    NSError *error = nil;
    OCTTox *tox = [[OCTTox alloc] initWithOptions:options savedData:nil error:&error];
    XCTAssertNotNil(tox, @"%@", error);

    return tox;
}

- (Tox *)friendOnDevice:(OCTSleepTestDevice *)device firstPort:(uint16_t)firstPort
{
    struct Tox_Options *options = tox_options_new(NULL);
    tox_options_set_udp_enabled(options, true);
    tox_options_set_ipv6_enabled(options, false);
    tox_options_set_local_discovery_enabled(options, false);
    tox_options_set_start_port(options, firstPort);
    tox_options_set_end_port(options, firstPort + 19);

    // tox_new copies the network and keeps the clock and the way, which outlive the friend.
    const Network network = {OCTSleepTestNetworkFuncs(), &_friendWay};
    Tox_System system = tox_default_system();
    system.mono_time_callback = OCTSleepTestFriendTimeMs;
    system.mono_time_user_data = (__bridge void *)device;
    system.ns = &network;
    tox_options_set_operating_system(options, &system);

    Tox_Err_New error;
    Tox *tox = tox_new(options, &error);
    tox_options_free(options);
    XCTAssertEqual(error, TOX_ERR_NEW_OK);

    return tox;
}

/// Each knows the other's DHT address on 127.0.0.1 and takes it for a friend without a request; then both run awake
/// until each sees the other online, and 5 s more for their links to settle.
- (void)meet
{
    [self bootstrap:self.phone.tox from:self.friendTox];
    [self bootstrap:self.friendTox from:self.phone.tox];
    [self befriend:self.phone.tox with:self.friendTox];
    [self befriend:self.friendTox with:self.phone.tox];

    const uint64_t took = [self runWithPhoneAwake:YES for:120000 until:^BOOL {
        return [self phoneSeesFriend] && [self friendSeesPhone];
    }];
    XCTAssertLessThan(took, (uint64_t)120000, @"the two did not meet on 127.0.0.1 within 2 minutes of their clocks");

    [self runWithPhoneAwake:YES for:5000 until:nil];
}

- (void)bootstrap:(Tox *)tox from:(Tox *)other
{
    uint8_t dhtKey[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_dht_id(other, dhtKey);

    Tox_Err_Get_Port portError;
    const uint16_t port = tox_self_get_udp_port(other, &portError);
    XCTAssertEqual(portError, TOX_ERR_GET_PORT_OK);

    Tox_Err_Bootstrap error;
    XCTAssertTrue(tox_bootstrap(tox, "127.0.0.1", port, dhtKey, &error), @"bootstrap error %d", (int)error);
}

- (void)befriend:(Tox *)tox with:(Tox *)other
{
    uint8_t key[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_public_key(other, key);

    Tox_Err_Friend_Add error;
    const uint32_t number = tox_friend_add_norequest(tox, key, &error);
    XCTAssertEqual(error, TOX_ERR_FRIEND_ADD_OK);
    XCTAssertEqual(number, 0u);
}

- (BOOL)phoneSeesFriend
{
    return tox_friend_get_connection_status(self.phone.tox, 0, NULL) != TOX_CONNECTION_NONE;
}

- (BOOL)friendSeesPhone
{
    return tox_friend_get_connection_status(self.friendTox, 0, NULL) != TOX_CONNECTION_NONE;
}

/// How many of toxcore's alive packets of the friend came to the phone.
- (uint32_t)aliveOfFriend
{
    Tox_Err_Friend_Query error;
    const uint32_t alive = tox_khandaq_friend_get_alive_received(self.phone.tox, 0, &error);
    XCTAssertEqual(error, TOX_ERR_FRIEND_QUERY_OK);

    return alive;
}

#pragma mark - Time

/// The phone sleeps `ms`: it does not iterate, and of its clocks only the one that counts the sleep goes on. Its
/// friend runs awake, and what it sends meanwhile is lost on the way.
- (void)phoneSleepsFor:(uint64_t)ms
{
    // The phone takes what came before it sleeps, as an app takes what came before it is suspended.
    usleep(1000);
    tox_iterate(self.phone.tox, (__bridge void *)self.phone);

    _friendWay.cut = true;
    [self runWithPhoneAwake:NO for:ms until:nil];
    _friendWay.cut = false;

    self.phoneDevice.asleepMs += ms;
}

/**
 * KHANDAQ (docs/NETWORK.md rule 70): the phone sleeps `ms` right after the turn in which its friend sent toxcore's
 * alive packet, which waits in the phone's socket; meanwhile what the friend sends over the link is lost on the way,
 * the packet that ends the link too, and the rest waits. The friend sends it every 9 s, at the first turn of a whole
 * second of its clock (FRIEND_PING_INTERVAL): the phone counts one at the turn after it went, and a run stops right
 * after that turn, before the clocks go on. Two such runs 9000 ms apart say when the next goes: at the last turn of
 * 9000 ms more.
 */
- (void)phoneSleepsRightAfterTheFriendsAlivePacketFor:(uint64_t)ms
{
    [self runUntilTheFriendsAlivePacketComes];
    const uint64_t apart = [self runUntilTheFriendsAlivePacketComes];
    XCTAssertEqual(apart, (uint64_t)9000, @"toxcore's alive packets of the friend did not come 9 s apart");
    [self runWithPhoneAwake:YES for:9000 until:nil];

    _friendWay.cutLink = true;
    [self runWithPhoneAwake:NO for:ms until:nil];
    _friendWay.cutLink = false;

    self.phoneDevice.asleepMs += ms;
}

/// The phone awake, both run until toxcore's alive packet of the friend comes to the phone; returns how long it took.
- (uint64_t)runUntilTheFriendsAlivePacketComes
{
    const uint32_t alive = [self aliveOfFriend];
    const uint64_t took = [self runWithPhoneAwake:YES for:12000 until:^BOOL {
        return [self aliveOfFriend] != alive;
    }];
    XCTAssertLessThan(took, (uint64_t)12000, @"no alive packet of the friend came within 12 s");

    return took;
}

/**
 * The friend, and the phone when it is awake, run for `ms` of their clocks: on each turn the phone iterates, as the app
 * does when the test says so (iterateOnce), then the friend, then their clocks go on kOCTSleepTestStepMs. The run stops
 * early once `until` says so, right after the iterations of a turn; returns the time of their clocks that went by
 * before that turn.
 */
- (uint64_t)runWithPhoneAwake:(BOOL)phoneAwake for:(uint64_t)ms until:(BOOL (^)(void))until
{
    uint64_t elapsed = 0;

    while (elapsed < ms) {
        if (phoneAwake && _phoneAsTheApp) {
            [self.phone iterateOnce];
        }
        else if (phoneAwake) {
            tox_iterate(self.phone.tox, (__bridge void *)self.phone);
        }

        tox_iterate(self.friendTox, NULL);

        if (until && until()) {
            return elapsed;
        }

        // The packets of this turn reach the other socket before the next.
        usleep(1000);

        if (phoneAwake) {
            self.phoneDevice.awakeMs += kOCTSleepTestStepMs;
        }

        self.friendDevice.awakeMs += kOCTSleepTestStepMs;
        elapsed += kOCTSleepTestStepMs;
    }

    return elapsed;
}

@end
