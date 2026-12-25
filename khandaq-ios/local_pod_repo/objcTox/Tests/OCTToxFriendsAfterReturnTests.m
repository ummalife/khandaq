// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <XCTest/XCTest.h>

#import "OCTTox.h"
#import "OCTToxOptions.h"
#import "OCTTox+Private.h"
#import "OCTToxOptions+Private.h"
#import "OCTToxDeviceClock.h"
#import "OCTFriendKeepalive.h"

#import <toxcore/network.h>
#import <toxcore/tox_private.h>
#import <time.h>
#import <unistd.h>

/// How far the clocks of the test go between two turns of its loop.
static const uint64_t kOCTReturnTestStepMs = 50;

/// A device of the test, whose clocks move only when the test moves them. It never sleeps: both clocks are one.
@interface OCTReturnTestDevice : NSObject <OCTToxDeviceClock>

@property (assign, nonatomic) uint64_t ms;

@end

@implementation OCTReturnTestDevice

- (instancetype)init
{
    self = [super init];

    if (self) {
        // Where the clocks of this device stand, so that toxcore's times look like a phone's.
        _ms = clock_gettime_nsec_np(CLOCK_UPTIME_RAW) / NSEC_PER_MSEC;
    }

    return self;
}

- (uint64_t)sleepCountingMs
{
    return self.ms;
}

- (uint64_t)uptimeMs
{
    return self.ms;
}

@end

/// The friend's way to the phone: while it is cut, what the friend sends is lost on the way.
typedef struct {
    bool cut;
} OCTReturnTestWay;

static int OCTReturnTestSendTo(void *obj, int sock, const uint8_t *buf, size_t len, const Network_Addr *addr)
{
    const OCTReturnTestWay *way = (const OCTReturnTestWay *)obj;

    if (way->cut) {
        return (int)len;
    }

    const Network *system = system_network();
    return system->funcs->sendto(system->obj, sock, buf, len, addr);
}

/// The system's network functions, but for sendto, which goes through the friend's way.
static const Network_Funcs *OCTReturnTestNetworkFuncs(void)
{
    static Network_Funcs funcs;
    static dispatch_once_t once;

    dispatch_once(&once, ^{
        funcs = *system_network()->funcs;
        funcs.sendto = OCTReturnTestSendTo;
    });

    return &funcs;
}

/// The friend's toxcore clock.
static uint64_t OCTReturnTestFriendTimeMs(void *userData)
{
    return [(__bridge OCTReturnTestDevice *)userData ms];
}

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): a phone (an OCTTox) and its friend (a Tox), on
 * 127.0.0.1, with clocks of the test. Back on the screen after a time away, the phone watches what its friend sends
 * (watchFriendsAfterReturn): a message, a read receipt and a lossless packet of the friend, the keepalive among them,
 * and toxcore's alive packet of the friend count, once each friend, as does toxcore dropping the friend's link.
 */
@interface OCTToxFriendsAfterReturnTests : XCTestCase {
    OCTReturnTestWay _friendWay;
}

@property (strong, nonatomic) OCTReturnTestDevice *phoneDevice;
@property (strong, nonatomic) OCTReturnTestDevice *friendDevice;
@property (strong, nonatomic) OCTTox *phone;
@property (assign, nonatomic) Tox *friendTox;

@end

@implementation OCTToxFriendsAfterReturnTests

- (void)setUp
{
    [super setUp];

    self.continueAfterFailure = NO;

    _friendWay.cut = false;
    self.phoneDevice = [OCTReturnTestDevice new];
    self.friendDevice = [OCTReturnTestDevice new];
    self.phone = [self phoneOnDevice:self.phoneDevice firstPort:38605];
    self.friendTox = [self friendOnDevice:self.friendDevice firstPort:38625];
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

/**
 * What waited in the phone's socket through the time away was sent before the return, and the friend may have gone
 * since: the first tox_iterate after the return takes it, and it does not count. What comes after that does.
 */
- (void)testAPacketThatWaitedThroughTheTimeAwayDoesNotCountTheNextDoes
{
    [self meet];

    // Away: the phone does not iterate, and the friend's keepalive waits in its socket, with toxcore's alive packet of
    // the friend, which goes every 8 to 9 s.
    [self friendSendsKeepalive];
    const uint32_t alive = [self aliveOfFriend];
    [self runWithPhoneAwake:NO for:10000 until:nil];

    const NSUInteger watch = [self.phone watchFriendsAfterReturn];
    [self.phone iterateOnce];
    XCTAssertEqualObjects([self.phone.keepalive liveOfFriendNumber:0], @YES,
                          @"the keepalive did not wait in the socket for the first tox_iterate after the return");
    XCTAssertNotEqual([self aliveOfFriend], alive,
                      @"no alive packet of the friend waited in the socket for the first tox_iterate after the return");
    XCTAssertFalse([self.phone heardFriendAfterReturn:0],
                   @"a packet that waited in the socket through the time away counted");

    [self expectationForNotification:kOCTToxFriendAfterReturnNotification
                              object:self.phone
                             handler:^BOOL (NSNotification *notification) {
        return [notification.userInfo[kOCTToxAfterReturnFriendNumberKey] isEqual:@0]
               && [notification.userInfo[kOCTToxAfterReturnDroppedKey] isEqual:@NO]
               && [notification.userInfo[kOCTToxAfterReturnWatchKey] isEqual:@(watch)];
    }];
    [self friendSendsKeepalive];
    const uint64_t heard = [self runWithPhoneAwake:YES for:10000 until:^BOOL {
        return [self.phone heardFriendAfterReturn:0];
    }];
    XCTAssertLessThan(heard, (uint64_t)10000, @"the friend's keepalive after the return did not count");
    [self waitForExpectationsWithTimeout:5 handler:nil];
    XCTAssertFalse([self.phone droppedFriendAfterReturn:0]);
}

/// A message of the friend counts, and so do the read receipt of a message of ours and the friend's keepalive; a new
/// watch, of the next number, forgets the old. Each watch begins right after toxcore's alive packet of the friend came,
/// and what the friend sends counts within 2 s, long before the next alive packet, 8 s later at the earliest.
- (void)testAMessageAReceiptOrAKeepaliveAfterTheReturnCounts
{
    [self meet];

    [self runUntilTheFriendsAlivePacketComes];
    const NSUInteger first = [self.phone watchFriendsAfterReturn];
    [self.phone iterateOnce];
    [self friendSendsMessage];
    const uint64_t message = [self runWithPhoneAwake:YES for:2000 until:^BOOL {
        return [self.phone heardFriendAfterReturn:0];
    }];
    XCTAssertLessThan(message, (uint64_t)2000, @"the friend's message after the return did not count");

    [self runUntilTheFriendsAlivePacketComes];
    XCTAssertEqual([self.phone watchFriendsAfterReturn], first + 1, @"a new watch did not have the next number");
    [self.phone iterateOnce];
    XCTAssertFalse([self.phone heardFriendAfterReturn:0], @"a new watch kept what the one before heard");
    const uint32_t messageId = [self phoneSendsMessage];
    const uint64_t receipt = [self runWithPhoneAwake:YES for:2000 until:^BOOL {
        return [self.phone heardFriendAfterReturn:0];
    }];
    XCTAssertLessThan(receipt, (uint64_t)2000, @"the read receipt of our message %u did not count", messageId);

    [self runUntilTheFriendsAlivePacketComes];
    [self.phone watchFriendsAfterReturn];
    [self.phone iterateOnce];
    [self friendSendsKeepalive];
    const uint64_t keepalive = [self runWithPhoneAwake:YES for:2000 until:^BOOL {
        return [self.phone heardFriendAfterReturn:0];
    }];
    XCTAssertLessThan(keepalive, (uint64_t)2000, @"the friend's keepalive after the return did not count");
}

/// A friend who sends nothing of their own, as a client with no keepalive, is heard by toxcore's alive packet, which
/// the toxcore of every client sends each friend it is linked with every 8 to 9 s.
- (void)testToxcoresAlivePacketOfAFriendAfterTheReturnCounts
{
    [self meet];

    const NSUInteger watch = [self.phone watchFriendsAfterReturn];
    [self.phone iterateOnce];
    const uint32_t alive = [self aliveOfFriend];
    const uint64_t heard = [self runWithPhoneAwake:YES for:12000 until:^BOOL {
        return [self.phone heardFriendAfterReturn:0];
    }];
    XCTAssertLessThan(heard, (uint64_t)12000, @"toxcore's alive packet of the friend after the return did not count");
    XCTAssertNotEqual([self aliveOfFriend], alive, @"the friend counted as heard with no alive packet of theirs");

    [self expectationForNotification:kOCTToxFriendAfterReturnNotification
                              object:self.phone
                             handler:^BOOL (NSNotification *notification) {
        return [notification.userInfo[kOCTToxAfterReturnFriendNumberKey] isEqual:@0]
               && [notification.userInfo[kOCTToxAfterReturnDroppedKey] isEqual:@NO]
               && [notification.userInfo[kOCTToxAfterReturnWatchKey] isEqual:@(watch)];
    }];
    [self waitForExpectationsWithTimeout:5 handler:nil];
    XCTAssertFalse([self.phone droppedFriendAfterReturn:0]);
}

/// A friend who went while the phone was away goes quiet: toxcore drops the link after its 32 s, and the drop counts.
- (void)testADropOfTheLinkAfterTheReturnCounts
{
    [self meet];

    const NSUInteger watch = [self.phone watchFriendsAfterReturn];
    [self.phone iterateOnce];

    [self expectationForNotification:kOCTToxFriendAfterReturnNotification
                              object:self.phone
                             handler:^BOOL (NSNotification *notification) {
        return [notification.userInfo[kOCTToxAfterReturnFriendNumberKey] isEqual:@0]
               && [notification.userInfo[kOCTToxAfterReturnDroppedKey] isEqual:@YES]
               && [notification.userInfo[kOCTToxAfterReturnWatchKey] isEqual:@(watch)];
    }];
    _friendWay.cut = true;
    const uint64_t dropped = [self runWithPhoneAwake:YES for:60000 until:^BOOL {
        return ! [self phoneSeesFriend];
    }];
    XCTAssertLessThan(dropped, (uint64_t)60000, @"the phone kept for a minute a link that heard nothing");
    XCTAssertTrue([self.phone droppedFriendAfterReturn:0], @"toxcore dropped the link, and that did not count");
    XCTAssertFalse([self.phone heardFriendAfterReturn:0], @"a friend who went quiet counted as heard");
    [self waitForExpectationsWithTimeout:5 handler:nil];
}

#pragma mark - The phone and its friend

- (OCTTox *)phoneOnDevice:(OCTReturnTestDevice *)device firstPort:(uint16_t)firstPort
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

- (Tox *)friendOnDevice:(OCTReturnTestDevice *)device firstPort:(uint16_t)firstPort
{
    struct Tox_Options *options = tox_options_new(NULL);
    tox_options_set_udp_enabled(options, true);
    tox_options_set_ipv6_enabled(options, false);
    tox_options_set_local_discovery_enabled(options, false);
    tox_options_set_start_port(options, firstPort);
    tox_options_set_end_port(options, firstPort + 19);

    // tox_new copies the network and keeps the clock and the way, which outlive the friend.
    const Network network = {OCTReturnTestNetworkFuncs(), &_friendWay};
    Tox_System system = tox_default_system();
    system.mono_time_callback = OCTReturnTestFriendTimeMs;
    system.mono_time_user_data = (__bridge void *)device;
    system.ns = &network;
    tox_options_set_operating_system(options, &system);

    Tox_Err_New error;
    Tox *tox = tox_new(options, &error);
    tox_options_free(options);
    XCTAssertEqual(error, TOX_ERR_NEW_OK);

    return tox;
}

/// Each knows the other's DHT address on 127.0.0.1 and takes it for a friend without a request; then both run until
/// each sees the other online, and 5 s more for their links to settle.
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

/// The phone awake, both run until toxcore's alive packet of the friend comes to the phone.
- (void)runUntilTheFriendsAlivePacketComes
{
    const uint32_t alive = [self aliveOfFriend];
    const uint64_t took = [self runWithPhoneAwake:YES for:12000 until:^BOOL {
        return [self aliveOfFriend] != alive;
    }];
    XCTAssertLessThan(took, (uint64_t)12000, @"no alive packet of the friend came within 12 s");
}

/// The friend sends the keepalive of a Khandaq client, [185][0x01].
- (void)friendSendsKeepalive
{
    NSData *packet = [OCTFriendKeepalive packet];
    Tox_Err_Friend_Custom_Packet error;
    XCTAssertTrue(tox_friend_send_lossless_packet(self.friendTox, 0, packet.bytes, packet.length, &error),
                  @"the keepalive did not go: error %d", (int)error);
}

- (void)friendSendsMessage
{
    const uint8_t text[] = "back";
    Tox_Err_Friend_Send_Message error;
    tox_friend_send_message(self.friendTox, 0, TOX_MESSAGE_TYPE_NORMAL, text, sizeof(text) - 1, &error);
    XCTAssertEqual(error, TOX_ERR_FRIEND_SEND_MESSAGE_OK);
}

/// The phone writes to the friend, whose toxcore confirms the message on its own; returns the message's number.
- (uint32_t)phoneSendsMessage
{
    const uint8_t text[] = "there?";
    Tox_Err_Friend_Send_Message error;
    const uint32_t messageId = tox_friend_send_message(self.phone.tox, 0, TOX_MESSAGE_TYPE_NORMAL, text,
                                                       sizeof(text) - 1, &error);
    XCTAssertEqual(error, TOX_ERR_FRIEND_SEND_MESSAGE_OK);

    return messageId;
}

#pragma mark - Time

/**
 * The friend, and the phone when it is awake, run for `ms` of their clocks: on each turn the phone iterates as the app
 * does (iterateOnce), then the friend, then their clocks go on kOCTReturnTestStepMs. The run stops early once `until`
 * says so, right after the iterations of a turn; returns the time of their clocks that went by before that turn.
 */
- (uint64_t)runWithPhoneAwake:(BOOL)phoneAwake for:(uint64_t)ms until:(BOOL (^)(void))until
{
    uint64_t elapsed = 0;

    while (elapsed < ms) {
        if (phoneAwake) {
            [self.phone iterateOnce];
        }

        tox_iterate(self.friendTox, NULL);

        if (until && until()) {
            return elapsed;
        }

        // The packets of this turn reach the other socket before the next.
        usleep(1000);

        self.phoneDevice.ms += kOCTReturnTestStepMs;
        self.friendDevice.ms += kOCTReturnTestStepMs;
        elapsed += kOCTReturnTestStepMs;
    }

    return elapsed;
}

@end
