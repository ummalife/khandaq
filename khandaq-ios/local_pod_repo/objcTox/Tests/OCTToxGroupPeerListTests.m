// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <XCTest/XCTest.h>
#import <malloc/malloc.h>
#import <os/lock.h>

#import "OCTTox+Private.h"
#import "OCTToxOptions.h"

/**
 * KHANDAQ (24.12.2026): a list of the peers of a group is two calls of toxcore, its count and then its copy into room
 * for that count (tox_group_peer_count, tox_group_get_peerlist), and tox_iterate confirms peers on the tox queue in
 * between: a copy made off that queue was given room for fewer peers than toxcore then wrote. These tests stand in for
 * toxcore (_tox_group_peer_count, _tox_group_get_peerlist) for their own Tox alone: once it has counted 1 peer it
 * confirms 49 more on the tox queue, which comes before the copy unless the copy is made on that queue, and its copy
 * writes no further than the room it was given (malloc_size), and says when it had more to write. A test counts only
 * once the 50 peers are there by its end. setUp puts the stand-ins in, tearDown puts toxcore back, so no other test
 * sees them.
 */
@interface OCTToxGroupPeerListTests : XCTestCase

@property (strong, nonatomic) OCTTox *tox;

@end

/// The peers the stand-in has confirmed once it grew its list.
static const uint32_t kGrownPeerCount = 50;
/// The longest a count made off the tox queue waits for the growth, which runs at once there.
static const int64_t kGrowthWaitMs = 5000;
/// Set on the tox queue of the test's Tox: whether the stand-in runs on it.
static char kOnToxQueueKey;

/// What the stand-in for toxcore holds, under its lock: the Tox it stands in for, the peers it has confirmed, whether
/// its next count grows them, and whether a copy had less room than they took.
static os_unfair_lock peerListLock = OS_UNFAIR_LOCK_INIT;
static const Tox *standInTox = NULL;
static uint32_t peersConfirmed = 1;
static BOOL growsAtNextCount = NO;
static BOOL copyLackedRoom = NO;
static OCTTox *growingTox = nil;
static dispatch_semaphore_t grownSignal = nil;

/// tox_group_peer_count as the stand-in answers it, for its Tox. Asked to grow, toxcore confirms the other peers on the
/// tox queue right after it counted, as tox_iterate does. Counted off that queue, the count waits for the growth, so
/// that it comes before the copy; counted on it, the growth runs once the block that reads the list is over.
static uint32_t OCTToxGrowingPeerCount(const Tox *tox, uint32_t groupNumber, Tox_Err_Group_Peer_Query *error)
{
    os_unfair_lock_lock(&peerListLock);
    const BOOL ours = tox != NULL && tox == standInTox;
    const uint32_t count = peersConfirmed;
    const BOOL grows = ours && growsAtNextCount;
    if (grows) {
        growsAtNextCount = NO;
    }
    OCTTox *grower = growingTox;
    dispatch_semaphore_t grown = grownSignal;
    os_unfair_lock_unlock(&peerListLock);

    if (! ours) {
        return tox_group_peer_count(tox, groupNumber, error);
    }
    if (grows && grower && grown) {
        [grower performBlockOnToxQueue:^{
            os_unfair_lock_lock(&peerListLock);
            peersConfirmed = kGrownPeerCount;
            os_unfair_lock_unlock(&peerListLock);
            dispatch_semaphore_signal(grown);
        }];
        if (! dispatch_get_specific(&kOnToxQueueKey)) {
            dispatch_semaphore_wait(grown, dispatch_time(DISPATCH_TIME_NOW, kGrowthWaitMs * (int64_t)NSEC_PER_MSEC));
        }
    }
    if (error) {
        *error = TOX_ERR_GROUP_PEER_QUERY_OK;
    }
    return count;
}

/// tox_group_get_peerlist as the stand-in answers it, for its Tox: the numbers 0 to n - 1 of the n peers it has
/// confirmed now, written no further than the room of `peerlist` (malloc_size: the copies of OCTTox are calloc'd); a
/// copy given less room than n peers take is told.
static void OCTToxGrowingPeerList(const Tox *tox, uint32_t groupNumber, uint32_t *peerlist,
                                  Tox_Err_Group_Peer_Query *error)
{
    os_unfair_lock_lock(&peerListLock);
    const BOOL ours = tox != NULL && tox == standInTox;
    const uint32_t count = peersConfirmed;
    os_unfair_lock_unlock(&peerListLock);

    if (! ours) {
        tox_group_get_peerlist(tox, groupNumber, peerlist, error);
        return;
    }

    const size_t room = peerlist ? malloc_size(peerlist) / sizeof(uint32_t) : 0;
    for (uint32_t i = 0; i < count && i < room; i++) {
        peerlist[i] = i;
    }
    if (count > room) {
        os_unfair_lock_lock(&peerListLock);
        copyLackedRoom = YES;
        os_unfair_lock_unlock(&peerListLock);
    }
    if (error) {
        *error = TOX_ERR_GROUP_PEER_QUERY_OK;
    }
}

@implementation OCTToxGroupPeerListTests

- (void)setUp
{
    [super setUp];

    OCTToxOptions *options = [OCTToxOptions new];
    options.udpEnabled = NO;
    options.ipv6Enabled = NO;
    options.localDiscoveryEnabled = NO;
    options.holePunchingEnabled = NO;
    options.tcpPort = 0;

    NSError *error = nil;
    self.tox = [[OCTTox alloc] initWithOptions:options savedData:nil error:&error];
    XCTAssertNotNil(self.tox, @"%@", error);
    // Its tox queue, with no loop of toxcore on it: nothing leaves it.
    self.tox.networkHeld = YES;
    [self.tox start];
    dispatch_queue_t queue = [self.tox valueForKey:@"toxQueue"];
    XCTAssertNotNil(queue);
    if (queue) {
        dispatch_queue_set_specific(queue, &kOnToxQueueKey, &kOnToxQueueKey, NULL);
    }

    os_unfair_lock_lock(&peerListLock);
    standInTox = self.tox.tox;
    peersConfirmed = 1;
    growsAtNextCount = NO;
    copyLackedRoom = NO;
    growingTox = self.tox;
    grownSignal = dispatch_semaphore_create(0);
    os_unfair_lock_unlock(&peerListLock);
    _tox_group_peer_count = OCTToxGrowingPeerCount;
    _tox_group_get_peerlist = OCTToxGrowingPeerList;
}

- (void)tearDown
{
    // toxcore again, for every other test.
    _tox_group_peer_count = tox_group_peer_count;
    _tox_group_get_peerlist = tox_group_get_peerlist;
    os_unfair_lock_lock(&peerListLock);
    standInTox = NULL;
    growingTox = nil;
    grownSignal = nil;
    os_unfair_lock_unlock(&peerListLock);
    self.tox = nil;

    [super tearDown];
}

/// The list of the members, with their names and roles: toxcore confirms 49 more peers as soon as it has counted 1,
/// and the copy has room for those counted with it, read on the tox queue with them.
- (void)testTheListOfTheMembersFitsItsCopyWhileToxcoreConfirmsMore
{
    [self growAtTheNextCount];
    NSArray<NSDictionary *> *peers = [self.tox groupPeersForGroupNumber:0 error:nil];

    [self assertTheListGrew];
    XCTAssertFalse([self copyLackedRoom], @"toxcore wrote more peers than their copy had room for");
    XCTAssertEqual(peers.count, 1u, @"%@", peers);
    XCTAssertEqualObjects(peers.firstObject[@"peerId"], @0);
}

/// The numbers of the members alone, as the sender of a member's file and a source of a row of the history read them.
- (void)testTheNumbersOfTheMembersFitTheirCopyWhileToxcoreConfirmsMore
{
    [self growAtTheNextCount];
    NSArray<NSNumber *> *peerIds = [self.tox groupPeerIdsForGroupNumber:0 error:nil];

    [self assertTheListGrew];
    XCTAssertFalse([self copyLackedRoom], @"toxcore wrote more peers than their copy had room for");
    XCTAssertEqualObjects(peerIds, @[@0]);
}

#pragma mark - Private

- (void)growAtTheNextCount
{
    os_unfair_lock_lock(&peerListLock);
    growsAtNextCount = YES;
    os_unfair_lock_unlock(&peerListLock);
}

- (BOOL)copyLackedRoom
{
    os_unfair_lock_lock(&peerListLock);
    const BOOL lacked = copyLackedRoom;
    os_unfair_lock_unlock(&peerListLock);
    return lacked;
}

/// The test counts only if toxcore did confirm the other peers: 50 of them once the tox queue ran what it was given.
- (void)assertTheListGrew
{
    [self.tox performSyncBlockOnToxQueue:^{
    }];
    os_unfair_lock_lock(&peerListLock);
    const uint32_t now = peersConfirmed;
    os_unfair_lock_unlock(&peerListLock);
    XCTAssertEqual(now, kGrownPeerCount, @"toxcore did not confirm the other peers: the test does not count");
}

@end
