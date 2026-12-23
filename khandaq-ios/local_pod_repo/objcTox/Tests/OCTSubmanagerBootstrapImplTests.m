// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <XCTest/XCTest.h>
#import <OCMock/OCMock.h>

#import "OCTSubmanagerBootstrapImpl.h"
#import "OCTSubmanagerDataSource.h"
#import "OCTTox.h"
#import "OCTRealmManager.h"
#import "OCTSettingsStorageObject.h"
#import "OCTNode.h"

static NSString *const kNodeKey = @"0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF";

@interface OCTSubmanagerBootstrapImpl (Tests)

@property (strong, nonatomic) NSMutableArray<OCTNode *> *addedNodes;
@property (copy, nonatomic) NSArray<OCTNode *> *predefinedNodes;
@property (assign, nonatomic) BOOL predefinedNodesRead;
@property (assign, nonatomic) BOOL isBootstrapping;

@property (assign, nonatomic) NSTimeInterval didConnectDelay;
@property (assign, nonatomic) NSTimeInterval iterationTime;

@end

/**
 * KHANDAQ (pod tests, 23.12.2026): toxcore as the passes of the bootstrap submanager see it, as the app's PassToxcore
 * (AntidoteTests/OwnNodesTests.swift) does: the blocks of its queue run at once, one after the other, and it keeps
 * what a pass hands it, in order. It lists no relay connected and drops none. Nothing goes to a network.
 */
@interface OCTSubmanagerBootstrapImplTestsToxcore : NSObject

@property (assign, nonatomic) OCTToxConnectionStatus connectionStatus;
/// The blocks run on its queue: in these tests each one is a pass.
@property (assign, nonatomic, readonly) NSUInteger passes;
/// "host:port" of each UDP bootstrap, in order.
@property (strong, nonatomic, readonly) NSMutableArray<NSString *> *udp;
/// "host:port" of each relay added, in order.
@property (strong, nonatomic, readonly) NSMutableArray<NSString *> *relays;
/// Called after each pass, with the passes so far.
@property (copy, nonatomic) void (^onPass)(NSUInteger passes);

@end

@implementation OCTSubmanagerBootstrapImplTestsToxcore {
    NSMutableArray<void (^)(void)> *_waiting;
    BOOL _running;
}

- (instancetype)init
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _udp = [NSMutableArray new];
    _relays = [NSMutableArray new];
    _waiting = [NSMutableArray new];

    return self;
}

- (void)performBlockOnToxQueue:(void (^)(void))block
{
    if (! block) {
        return;
    }

    [_waiting addObject:[block copy]];

    if (_running) {
        return;
    }
    _running = YES;

    while (_waiting.count > 0) {
        void (^next)(void) = _waiting.firstObject;
        [_waiting removeObjectAtIndex:0];
        next();

        _passes++;

        if (self.onPass) {
            self.onPass(_passes);
        }
    }

    _running = NO;
}

- (NSString *)connectedTCPRelaysReport
{
    return @"FRS:=================\nFRS:NUM:0\nGRP:=================\nGRP:NUM:0\nEND:=================\n";
}

- (NSArray<NSString *> *)dropStalledTCPRelays
{
    return @[];
}

- (void)forgetTCPRelayStalls
{}

- (BOOL)bootstrapFromHost:(NSString *)host port:(OCTToxPort)port publicKey:(NSString *)publicKey error:(NSError **)error
{
    [self.udp addObject:[NSString stringWithFormat:@"%@:%u", host, (unsigned)port]];

    return YES;
}

- (BOOL)addTCPRelayWithHost:(NSString *)host port:(OCTToxPort)port publicKey:(NSString *)publicKey error:(NSError **)error
{
    [self.relays addObject:[NSString stringWithFormat:@"%@:%u", host, (unsigned)port]];

    return YES;
}

@end

@interface OCTSubmanagerBootstrapImplTests : XCTestCase

@property (strong, nonatomic) id dataSource;
@property (strong, nonatomic) id realmManager;
@property (strong, nonatomic) OCTSettingsStorageObject *settings;
@property (strong, nonatomic) OCTSubmanagerBootstrapImplTestsToxcore *toxcore;
@property (strong, nonatomic) OCTSubmanagerBootstrapImpl *submanager;
/// For each write of the saved settings (updateObject:withBlock:): a fresh OCTSettingsStorageObject the write's block
/// was run on.
@property (strong, nonatomic) NSMutableArray<OCTSettingsStorageObject *> *settingsWrites;
/// Fulfilled at each write of the saved settings, when set.
@property (strong, nonatomic) XCTestExpectation *settingsWritten;

@end

@implementation OCTSubmanagerBootstrapImplTests

- (void)setUp
{
    [super setUp];
    // Put setup code here. This method is called before the invocation of each test method in the class.

    // KHANDAQ (pod tests, 23.12.2026): toxcore is a stand-in that runs a pass at once (the strict OCTTox mock took no
    // performBlockOnToxQueue:), the saved settings are a real unmanaged object, and the realm manager keeps what each
    // write would make of them.
    self.toxcore = [OCTSubmanagerBootstrapImplTestsToxcore new];
    self.settings = [OCTSettingsStorageObject new];
    self.settingsWrites = [NSMutableArray new];

    self.dataSource = OCMProtocolMock(@protocol(OCTSubmanagerDataSource));
    self.realmManager = OCMClassMock([OCTRealmManager class]);

    OCMStub([self.dataSource managerGetTox]).andReturn(self.toxcore);
    OCMStub([self.dataSource managerGetRealmManager]).andReturn(self.realmManager);
    OCMStub([self.realmManager settingsStorage]).andReturn(self.settings);

    __weak OCTSubmanagerBootstrapImplTests *weakSelf = self;
    OCMStub([self.realmManager updateObject:[OCMArg any] withBlock:[OCMArg any]]).andDo(^(NSInvocation *invocation) {
        void (^__unsafe_unretained update)(id) = nil;
        [invocation getArgument:&update atIndex:3];

        OCTSettingsStorageObject *written = [OCTSettingsStorageObject new];
        update(written);
        [weakSelf.settingsWrites addObject:written];
        [weakSelf.settingsWritten fulfill];
    });

    self.submanager = [OCTSubmanagerBootstrapImpl new];
    self.submanager.dataSource = self.dataSource;
}

- (void)tearDown
{
    // KHANDAQ (pod tests, 23.12.2026): the submanager goes first, so a pass its loop scheduled finds it gone and stops.
    self.submanager = nil;

    [self.realmManager stopMocking];
    self.realmManager = nil;
    self.dataSource = nil;
    self.toxcore = nil;
    self.settings = nil;
    self.settingsWrites = nil;
    self.settingsWritten = nil;
    // Put teardown code here. This method is called after the invocation of each test method in the class.
    [super tearDown];
}

- (void)testAddPredefinedNodes
{
    // KHANDAQ (pod tests, 23.12.2026): the nodes of nodes.json are kept apart from those a caller adds: in
    // predefinedNodes, read from objcTox's resource bundle, while addedNodes stays the caller's. What a pass makes of
    // them, and of the shipped list, is checked by AntidoteTests (BootstrapPlannerTests, OwnNodesTests).
    [self.submanager addPredefinedNodes];

    XCTAssertTrue(self.submanager.predefinedNodesRead);
    XCTAssertEqual(self.submanager.addedNodes.count, 0u);
    XCTAssertGreaterThan(self.submanager.predefinedNodes.count, 0u, @"no nodes.json in an objcTox.bundle in %@",
                         [NSBundle bundleForClass:[OCTSubmanagerBootstrapImpl class]].bundlePath);

    for (OCTNode *node in self.submanager.predefinedNodes) {
        XCTAssertTrue((node.ipv4Host.length > 0) || (node.ipv6Host.length > 0));
        XCTAssertTrue((node.udpPort > 0) || (node.tcpPorts.count > 0));
        XCTAssertEqual(node.publicKey.length, kOCTToxPublicKeyLength);
        XCTAssertNotNil(node.tier);
    }
}

- (void)testBootstrapCustomNodes
{
    // KHANDAQ (pod tests, 23.12.2026): offline, the loop's first pass runs at once, before bootstrap returns, and hands
    // toxcore the node the caller added: UDP to its address and port, its relay on its first TCP port. A second
    // bootstrap while the loop runs starts nothing.
    self.submanager.iterationTime = 30.0;
    [self prepareLoopWithToxConnected:NO];

    [self.submanager bootstrap];

    XCTAssertEqual(self.toxcore.passes, 1u);
    XCTAssertEqualObjects(self.toxcore.udp, @[@"192.0.2.1:33445"]);
    XCTAssertEqualObjects(self.toxcore.relays, @[@"192.0.2.1:3389"]);

    [self.submanager bootstrap];

    XCTAssertEqual(self.toxcore.passes, 1u);
}

- (void)testBootstrapSeveralPortions
{
    // KHANDAQ (pod tests, 23.12.2026): offline, the loop passes again after each iterationTime (jittered), each pass
    // with UDP to the node. Its relay, in its handshake for 15 s from the first pass, is not added again, and nothing
    // is saved: the loop runs on.
    self.submanager.iterationTime = 0.05;
    [self prepareLoopWithToxConnected:NO];

    XCTestExpectation *thirdPass = [[XCTestExpectation alloc] initWithDescription:@"third pass"];
    self.toxcore.onPass = ^(NSUInteger passes) {
        if (passes == 3) {
            [thirdPass fulfill];
        }
    };

    [self.submanager bootstrap];
    [self waitForExpectations:@[thirdPass] timeout:5.0];

    XCTAssertGreaterThanOrEqual(self.toxcore.passes, 3u);
    XCTAssertEqual(self.toxcore.udp.count, self.toxcore.passes);
    for (NSString *udp in self.toxcore.udp) {
        XCTAssertEqualObjects(udp, @"192.0.2.1:33445");
    }
    XCTAssertEqualObjects(self.toxcore.relays, @[@"192.0.2.1:3389"]);
    XCTAssertEqual(self.settingsWrites.count, 0u);
    XCTAssertTrue(self.submanager.isBootstrapping);
}

- (void)testBootstrapDidConnectVerify
{
    // KHANDAQ (pod tests, 23.12.2026): connected, with bootstrapDidConnect saved, the loop waits didConnectDelay
    // (jittered by 30% at most, so 1.4 s at least here) before its pass: none runs within the first 0.2 s, a margin
    // of 1.2 s for a busy simulator. The pass sends no UDP and adds the relay; then the loop saves bootstrapDidConnect
    // and ends.
    self.settings.bootstrapDidConnect = YES;
    self.submanager.didConnectDelay = 2.0;
    self.submanager.iterationTime = 30.0;
    [self prepareLoopWithToxConnected:YES];

    self.settingsWritten = [[XCTestExpectation alloc] initWithDescription:@"bootstrapDidConnect saved"];
    XCTestExpectation *early = [[XCTestExpectation alloc] initWithDescription:@"a pass before didConnectDelay"];
    early.inverted = YES;
    self.toxcore.onPass = ^(NSUInteger passes) {
        [early fulfill];
    };

    [self.submanager bootstrap];

    XCTAssertEqual(self.toxcore.passes, 0u);
    [self waitForExpectations:@[early] timeout:0.2];

    XCTestExpectation *pass = [[XCTestExpectation alloc] initWithDescription:@"the pass"];
    self.toxcore.onPass = ^(NSUInteger passes) {
        if (passes == 1) {
            [pass fulfill];
        }
    };
    [self waitForExpectations:@[pass, self.settingsWritten] timeout:10.0];

    XCTAssertEqual(self.toxcore.passes, 1u);
    XCTAssertEqualObjects(self.toxcore.udp, @[]);
    XCTAssertEqualObjects(self.toxcore.relays, @[@"192.0.2.1:3389"]);
    XCTAssertEqual(self.settingsWrites.count, 1u);
    XCTAssertTrue(self.settingsWrites.firstObject.bootstrapDidConnect);
    OCMVerify([self.realmManager updateObject:self.settings withBlock:[OCMArg any]]);
    XCTAssertFalse(self.submanager.isBootstrapping);
}

- (void)testBootstrapDidConnectReject
{
    // KHANDAQ (pod tests, 23.12.2026): bootstrapDidConnect is saved, not live: while toxcore is offline it holds no
    // pass back (KHANDAQ #iOS slow-connect), however long didConnectDelay is. The pass runs at once, with UDP.
    self.settings.bootstrapDidConnect = YES;
    self.submanager.didConnectDelay = 30.0;
    self.submanager.iterationTime = 30.0;
    [self prepareLoopWithToxConnected:NO];

    [self.submanager bootstrap];

    XCTAssertEqual(self.toxcore.passes, 1u);
    XCTAssertEqualObjects(self.toxcore.udp, @[@"192.0.2.1:33445"]);
    XCTAssertEqualObjects(self.toxcore.relays, @[@"192.0.2.1:3389"]);
}

#pragma mark -  Private

/// KHANDAQ (pod tests, 23.12.2026): the loop on one node the caller added, by an IP literal (TEST-NET-1, so no name is
/// looked up), and on none of nodes.json; over IPv4 alone, so the device's addresses are not read; with toxcore
/// connected or not.
- (void)prepareLoopWithToxConnected:(BOOL)connected
{
    self.submanager.ownNodesOnly = YES;
    self.submanager.ipv6Enabled = NO;
    [self.submanager addNodeWithIpv4Host:@"192.0.2.1"
                                ipv6Host:nil
                                 udpPort:33445
                                tcpPorts:@[@3389, @443]
                               publicKey:kNodeKey];

    self.toxcore.connectionStatus = connected ? OCTToxConnectionStatusUDP : OCTToxConnectionStatusNone;
    OCMStub([self.dataSource managerIsToxConnected]).andReturn(connected);
}

@end
