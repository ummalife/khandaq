// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <XCTest/XCTest.h>

#import "OCTTox.h"
#import "OCTToxOptions.h"
#import "OCTTox+Private.h"
#import "OCTToxOptions+Private.h"
#import "OCTToxDeviceClock.h"

#import <toxcore/tox_private.h>
#import <time.h>
#import <unistd.h>

/// How far the clocks go between two turns of the loop of a test.
static const uint64_t kOCTStallTestStepMs = 50;
/// How long the phone's loop stands still: longer than the 60 s in which a forget counts no stall.
static const uint64_t kOCTStallTestPauseMs = 120000;
/// The port of the relay's TCP server, on 127.0.0.1.
static const uint16_t kOCTStallTestRelayPort = 38565;

/**
 * A device of the test. Its clocks move only when the test moves them: the one that counts the sleep by the time awake
 * and asleep, the other by the time awake alone.
 */
@interface OCTStallTestDevice : NSObject <OCTToxDeviceClock>

@property (assign, nonatomic) uint64_t awakeMs;
@property (assign, nonatomic) uint64_t asleepMs;

@end

@implementation OCTStallTestDevice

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

/// The relay's toxcore clock: it never sleeps.
static uint64_t OCTStallTestRelayTimeMs(void *userData)
{
    return [(__bridge OCTStallTestDevice *)userData sleepCountingMs];
}

/// When the phone asks toxcore to forget the stalls of its relays, as the app does on a return (docs/NETWORK.md rule
/// 19), relative to the first tox_iterate after the pause.
typedef NS_ENUM(NSInteger, OCTStallTestForget) {
    /// No forget.
    OCTStallTestForgetNone,
    /// Right after that tox_iterate.
    OCTStallTestForgetAfterFirstIterate,
    /// Before it: a block on the tox queue that runs before the loop's first turn after the pause.
    OCTStallTestForgetBeforeFirstIterate,
};

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 19): a phone (an OCTTox) and a TCP relay (a Tox with a TCP
 * server), on 127.0.0.1, with clocks of the test. The phone's loop stands still for 2 minutes, as when iOS suspends the
 * app, the device awake or asleep. Then the relay answers nothing, as one whose connection died meanwhile: the phone's
 * ping goes unanswered and the relay stalls; it answers the reconnect, goes silent again and stalls once more. Two
 * stalls within 600 s drop a relay (rule 16), unless a forget made at the return keeps them from counting for 60 s.
 * toxcore's time moves only in tox_iterate: a forget made before the first tox_iterate after the pause holds as one
 * made after it, its 60 s counted from toxcore's time after the pause.
 */
@interface OCTToxStallForgetTests : XCTestCase

@property (strong, nonatomic) OCTStallTestDevice *phoneDevice;
@property (strong, nonatomic) OCTStallTestDevice *relayDevice;
@property (strong, nonatomic) OCTTox *phone;
@property (assign, nonatomic) Tox *relay;
/// The key of the relay's TCP server, as dropStalledTCPRelays gives keys.
@property (copy, nonatomic) NSString *relayKey;

@end

@implementation OCTToxStallForgetTests

- (void)setUp
{
    [super setUp];

    self.continueAfterFailure = NO;

    self.phoneDevice = [OCTStallTestDevice new];
    self.relayDevice = [OCTStallTestDevice new];
    self.phone = [self phoneOnDevice:self.phoneDevice firstPort:38505];
    self.relay = [self relayOnDevice:self.relayDevice firstPort:38525];
}

- (void)tearDown
{
    self.phone = nil;

    if (self.relay) {
        tox_kill(self.relay);
        self.relay = NULL;
    }

    [super tearDown];
}

#pragma mark - Tests

- (void)testARelayThatStallsTwiceAfterAPauseIsDropped
{
    NSArray<NSString *> *dropped = [self droppedAfterPauseAsleep:NO forget:OCTStallTestForgetNone];

    XCTAssertEqualObjects(dropped, @[self.relayKey]);
}

- (void)testAForgetAfterTheFirstIterateAfterAPauseCountsNoStallForAMinute
{
    NSArray<NSString *> *dropped = [self droppedAfterPauseAsleep:NO forget:OCTStallTestForgetAfterFirstIterate];

    XCTAssertEqualObjects(dropped, @[]);
}

- (void)testAForgetBeforeTheFirstIterateAfterAPauseOfTheAppCountsNoStallForAMinute
{
    NSArray<NSString *> *dropped = [self droppedAfterPauseAsleep:NO forget:OCTStallTestForgetBeforeFirstIterate];

    XCTAssertEqualObjects(dropped, @[], @"the stalls after the pause counted: its forget counted from before it");
}

- (void)testAForgetBeforeTheFirstIterateAfterASleepCountsNoStallForAMinute
{
    NSArray<NSString *> *dropped = [self droppedAfterPauseAsleep:YES forget:OCTStallTestForgetBeforeFirstIterate];

    XCTAssertEqualObjects(dropped, @[], @"the stalls after the sleep counted: its forget counted from before it");
}

#pragma mark - The pause and the two stalls

/**
 * The phone connects to the relay. Its loop stands still for kOCTStallTestPauseMs, the device awake or asleep, and the
 * relay's too; the forget comes as `forget` says. Then the relay stalls twice: it answers nothing until the ping of the
 * phone's first tox_iterate after the pause is out of time, answers the reconnect, and is silent again until the ping
 * that a drop asked for is out of time too. Returns what the drop after the second stall dropped.
 */
- (NSArray<NSString *> *)droppedAfterPauseAsleep:(BOOL)asleep forget:(OCTStallTestForget)forget
{
    [self connect];

    // toxcore's clock counts the time asleep too (rule 65).
    if (asleep) {
        self.phoneDevice.asleepMs += kOCTStallTestPauseMs;
    }
    else {
        self.phoneDevice.awakeMs += kOCTStallTestPauseMs;
    }
    self.relayDevice.awakeMs += kOCTStallTestPauseMs;

    if (forget == OCTStallTestForgetBeforeFirstIterate) {
        [self.phone forgetTCPRelayStalls];
    }
    [self.phone iterateOnce];
    if (forget == OCTStallTestForgetAfterFirstIterate) {
        [self.phone forgetTCPRelayStalls];
    }

    // The first stall: that tox_iterate pinged the relay, its ping being due, and 10 s without an answer later the
    // phone takes the connection for dead and connects again.
    XCTAssertTrue([self runWithRelayAnswering:NO for:20000 until:^BOOL {
        return ! [self relayConnected];
    }], @"the relay that answered nothing stayed connected");

    // The relay answers the new connection, and its first ping.
    XCTAssertTrue([self runWithRelayAnswering:YES for:20000 until:^BOOL {
        return [self relayConnected];
    }], @"the phone did not connect to the relay again");
    [self runWithRelayAnswering:YES for:2000 until:nil];
    XCTAssertEqualObjects([self.phone dropStalledTCPRelays], @[], @"one stall dropped the relay");

    // The second stall: the drop had the relay pinged at the next tox_iterate, and it answers nothing again.
    XCTAssertTrue([self runWithRelayAnswering:NO for:20000 until:^BOOL {
        return ! [self relayConnected];
    }], @"the relay that answered nothing again stayed connected");

    return [self.phone dropStalledTCPRelays];
}

#pragma mark - The phone and the relay

- (OCTTox *)phoneOnDevice:(OCTStallTestDevice *)device firstPort:(uint16_t)firstPort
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

- (Tox *)relayOnDevice:(OCTStallTestDevice *)device firstPort:(uint16_t)firstPort
{
    struct Tox_Options *options = tox_options_new(NULL);
    tox_options_set_udp_enabled(options, true);
    tox_options_set_ipv6_enabled(options, false);
    tox_options_set_local_discovery_enabled(options, false);
    tox_options_set_start_port(options, firstPort);
    tox_options_set_end_port(options, firstPort + 19);
    tox_options_set_tcp_port(options, kOCTStallTestRelayPort);

    // tox_new keeps the clock, which outlives the relay.
    Tox_System system = tox_default_system();
    system.mono_time_callback = OCTStallTestRelayTimeMs;
    system.mono_time_user_data = (__bridge void *)device;
    tox_options_set_operating_system(options, &system);

    Tox_Err_New error;
    Tox *tox = tox_new(options, &error);
    tox_options_free(options);
    XCTAssertEqual(error, TOX_ERR_NEW_OK);

    return tox;
}

/// The phone takes the relay on 127.0.0.1 by the key of its TCP server (its DHT key), and both run until the phone has
/// it connected, and 5 s more, for the first ping of the connection to be answered.
- (void)connect
{
    uint8_t key[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_dht_id(self.relay, key);
    self.relayKey = [OCTTox binToHexString:key length:TOX_PUBLIC_KEY_SIZE];

    NSError *error = nil;
    XCTAssertTrue([self.phone addTCPRelayWithHost:@"127.0.0.1"
                                             port:kOCTStallTestRelayPort
                                        publicKey:self.relayKey
                                            error:&error], @"%@", error);
    XCTAssertTrue([self runWithRelayAnswering:YES for:30000 until:^BOOL {
        return [self relayConnected];
    }], @"the phone did not connect to the relay on 127.0.0.1 within 30 s of their clocks");
    [self runWithRelayAnswering:YES for:5000 until:nil];
}

/// toxcore lists the relay connected for our own connections: neither in a handshake nor connecting again.
- (BOOL)relayConnected
{
    return [[self.phone connectedTCPRelaysReport] containsString:@"FRS:NUM:1\n"];
}

/**
 * The phone, and the relay when it answers, run for at most `ms` of their clocks: on each turn the phone iterates, then
 * the relay, then their clocks go on kOCTStallTestStepMs. A relay that does not answer reads and sends nothing, as one
 * whose connection died; its clock goes on. YES once `until` says so, right after the iterations of a turn.
 */
- (BOOL)runWithRelayAnswering:(BOOL)answering for:(uint64_t)ms until:(BOOL (^)(void))until
{
    for (uint64_t elapsed = 0; elapsed < ms; elapsed += kOCTStallTestStepMs) {
        [self.phone iterateOnce];

        if (answering) {
            tox_iterate(self.relay, NULL);
        }

        if (until && until()) {
            return YES;
        }

        // What one sent in this turn reaches the other's socket before the next.
        usleep(1000);

        self.phoneDevice.awakeMs += kOCTStallTestStepMs;
        self.relayDevice.awakeMs += kOCTStallTestStepMs;
    }

    return NO;
}

@end
