// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <XCTest/XCTest.h>

#import "OCTFriendKeepalive.h"
#import "OCTTox+Private.h"
#import "OCTToxOptions.h"
#import "OCTToxReturnWatch.h"

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 66): the watch of a return to the screen. Its times count
 * from the mark, each the first of its kind; our node is online again only after it was offline; the errors of the UDP
 * socket are those of toxcore's log; OCTTox tells the process's watch from its callbacks.
 */
@interface OCTToxReturnWatchTests : XCTestCase

@property (assign, nonatomic) uint64_t nowMs;
@property (strong, nonatomic) OCTToxReturnWatch *watch;

@end

@implementation OCTToxReturnWatchTests

- (void)setUp
{
    [super setUp];

    self.nowMs = 5000000;
    __weak OCTToxReturnWatchTests *weakSelf = self;
    self.watch = [[OCTToxReturnWatch alloc] initWithClockMs:^uint64_t {
        return weakSelf.nowMs;
    }];
}

- (void)tearDown
{
    self.watch = nil;

    [super tearDown];
}

#pragma mark - The watch

- (void)testNothingCountsBeforeTheFirstMark
{
    [self.watch selfStatusChanged:OCTToxConnectionStatusNone];
    [self.watch selfStatusChanged:OCTToxConnectionStatusUDP];
    [self.watch friendLinkChanged:YES];
    [self.watch friendPacketCame];
    [self.watch udpReadFailedWithError:9];

    const OCTToxReturnTimes times = [self.watch times];
    XCTAssertEqual(times.sinceMarkMs, -1);
    XCTAssertEqual(times.offlineMs, -1);
    XCTAssertEqual(times.onlineMs, -1);
    XCTAssertEqual(times.friendDropMs, -1);
    XCTAssertEqual(times.friendUpMs, -1);
    XCTAssertEqual(times.friendPacketMs, -1);
    XCTAssertEqual(times.udpReadErrors, 0);
    XCTAssertEqual(times.udpReadErrno, 0);
}

- (void)testAReturnOnlineThatToxcoreDropsIsOnlineAgainOnceItComesBack
{
    [self.watch markWithSelfStatus:OCTToxConnectionStatusUDP];

    self.nowMs += 1000;
    [self.watch selfStatusChanged:OCTToxConnectionStatusTCP];
    self.nowMs += 29000;
    [self.watch selfStatusChanged:OCTToxConnectionStatusNone];
    self.nowMs += 2500;
    [self.watch selfStatusChanged:OCTToxConnectionStatusTCP];
    self.nowMs += 4000;
    [self.watch selfStatusChanged:OCTToxConnectionStatusNone];
    [self.watch selfStatusChanged:OCTToxConnectionStatusUDP];

    const OCTToxReturnTimes times = [self.watch times];
    XCTAssertEqual(times.sinceMarkMs, 36500);
    XCTAssertEqual(times.offlineMs, 30000);
    XCTAssertEqual(times.onlineMs, 32500);
}

- (void)testAReturnOnlineThatStaysOnlineHasNoOnlineTime
{
    [self.watch markWithSelfStatus:OCTToxConnectionStatusTCP];

    self.nowMs += 800;
    [self.watch selfStatusChanged:OCTToxConnectionStatusUDP];

    const OCTToxReturnTimes times = [self.watch times];
    XCTAssertEqual(times.offlineMs, -1);
    XCTAssertEqual(times.onlineMs, -1);
}

- (void)testAReturnOfflineIsOnlineAtTheFirstConnection
{
    [self.watch markWithSelfStatus:OCTToxConnectionStatusNone];

    self.nowMs += 2700;
    [self.watch selfStatusChanged:OCTToxConnectionStatusTCP];

    const OCTToxReturnTimes times = [self.watch times];
    XCTAssertEqual(times.offlineMs, -1);
    XCTAssertEqual(times.onlineMs, 2700);
}

- (void)testTheLinksAndPacketsOfFriendsCountTheFirstOfEach
{
    [self.watch markWithSelfStatus:OCTToxConnectionStatusUDP];

    self.nowMs += 120;
    [self.watch friendLinkChanged:NO];
    self.nowMs += 1500;
    [self.watch friendLinkChanged:YES];
    self.nowMs += 80;
    [self.watch friendPacketCame];
    self.nowMs += 5000;
    [self.watch friendLinkChanged:NO];
    [self.watch friendLinkChanged:YES];
    [self.watch friendPacketCame];

    const OCTToxReturnTimes times = [self.watch times];
    XCTAssertEqual(times.friendDropMs, 120);
    XCTAssertEqual(times.friendUpMs, 1620);
    XCTAssertEqual(times.friendPacketMs, 1700);
}

- (void)testTheErrorsOfTheUdpSocketCountWithTheFirstErrorUntilTheNextMark
{
    [self.watch markWithSelfStatus:OCTToxConnectionStatusUDP];
    [self.watch udpReadFailedWithError:9];
    [self.watch udpReadFailedWithError:57];
    [self.watch udpReadFailedWithError:9];

    OCTToxReturnTimes times = [self.watch times];
    XCTAssertEqual(times.udpReadErrors, 3);
    XCTAssertEqual(times.udpReadErrno, 9);

    self.nowMs += 60000;
    [self.watch markWithSelfStatus:OCTToxConnectionStatusUDP];
    times = [self.watch times];
    XCTAssertEqual(times.sinceMarkMs, 0);
    XCTAssertEqual(times.udpReadErrors, 0);
    XCTAssertEqual(times.udpReadErrno, 0);
}

- (void)testAReadErrorIsTheLineReceivepacketLogs
{
    const char *line = "unexpected error reading from socket: 9, Bad file descriptor";
    int error = 0;
    XCTAssertTrue([OCTToxReturnWatch isUdpReadErrorOfFunction:"receivepacket" message:line error:&error]);
    XCTAssertEqual(error, 9);

    XCTAssertFalse([OCTToxReturnWatch isUdpReadErrorOfFunction:"read_TCP_packet" message:"FAIL recv packet"
                                                         error:NULL]);
    XCTAssertFalse([OCTToxReturnWatch isUdpReadErrorOfFunction:"receivepacket" message:"something else" error:NULL]);
    XCTAssertFalse([OCTToxReturnWatch isUdpReadErrorOfFunction:NULL message:"unexpected error reading from socket: 9"
                                                         error:NULL]);
    XCTAssertFalse([OCTToxReturnWatch isUdpReadErrorOfFunction:"receivepacket" message:NULL error:NULL]);
}

#pragma mark - What OCTTox tells the process's watch

- (void)testOCTToxTellsTheProcessWatchOfToxcoresEvents
{
    OCTTox *tox = [[OCTTox alloc] initWithOptions:[OCTToxOptions new] savedData:nil error:nil];
    XCTAssertNotNil(tox);

    [OCTToxReturnWatch.shared markWithSelfStatus:OCTToxConnectionStatusNone];

    logCallback(NULL, TOX_LOG_LEVEL_ERROR, "network.c", 1026, "receivepacket",
                "unexpected error reading from socket: 9, Bad file descriptor", NULL);
    logCallback(NULL, TOX_LOG_LEVEL_WARNING, "network.c", 1026, "receivepacket",
                "unexpected error reading from socket: 57, Socket is not connected", NULL);
    connectionStatusCallback(NULL, TOX_CONNECTION_UDP, (__bridge void *)tox);
    friendConnectionStatusCallback(NULL, 5, TOX_CONNECTION_UDP, (__bridge void *)tox);
    friendReadReceiptCallback(NULL, 5, 7, (__bridge void *)tox);

    const OCTToxReturnTimes times = [OCTToxReturnWatch.shared times];
    XCTAssertEqual(times.udpReadErrors, 1);
    XCTAssertEqual(times.udpReadErrno, 9);
    XCTAssertGreaterThanOrEqual(times.onlineMs, 0);
    XCTAssertGreaterThanOrEqual(times.friendUpMs, 0);
    XCTAssertGreaterThanOrEqual(times.friendPacketMs, 0);
    XCTAssertEqual(times.offlineMs, -1);
    XCTAssertEqual(times.friendDropMs, -1);
}

- (void)testAKeepaliveOfAFriendIsAPacketOfAFriend
{
    OCTTox *tox = [[OCTTox alloc] initWithOptions:[OCTToxOptions new] savedData:nil error:nil];
    XCTAssertNotNil(tox);

    [OCTToxReturnWatch.shared markWithSelfStatus:OCTToxConnectionStatusUDP];
    XCTAssertEqual([OCTToxReturnWatch.shared times].friendPacketMs, -1);

    const uint8_t keepalive[] = {kOCTFriendKeepalivePacketId, 1};
    friendLosslessPacketCallback(NULL, 5, keepalive, sizeof(keepalive), (__bridge void *)tox);

    XCTAssertGreaterThanOrEqual([OCTToxReturnWatch.shared times].friendPacketMs, 0);
}

@end
