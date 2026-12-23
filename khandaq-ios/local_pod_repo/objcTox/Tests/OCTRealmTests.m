// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <OCMock/OCMock.h>

#import "OCTRealmTests.h"

@interface OCTRealmTests ()

@property (strong, nonatomic) id realmMock;

@end

@implementation OCTRealmTests

- (void)setUp
{
    [super setUp];
    // Put setup code here. This method is called before the invocation of each test method in the class.

    // KHANDAQ (pod tests, 23.12.2026): a test whose tearDown threw leaves its class mock of RLMRealm on, and that mock
    // hands out that test's Realm, rows and all. Making a class mock stops the one left on (OCMock keeps one per class),
    // and stopping it at once opens this test's Realm through Realm itself.
    [OCMClassMock([RLMRealm class]) stopMocking];

    // KHANDAQ (pod tests, 23.12.2026): an in-memory Realm of its own for each test: rows another test left, or a Realm
    // it leaked keeps alive, never show up in this one.
    RLMRealmConfiguration *configuration = [RLMRealmConfiguration defaultConfiguration];
    configuration.inMemoryIdentifier = [[NSUUID UUID] UUIDString];

    RLMRealm *realRealm = [RLMRealm realmWithConfiguration:configuration error:nil];

    self.realmMock = OCMClassMock([RLMRealm class]);
    OCMStub([self.realmMock realmWithConfiguration:[OCMArg any] error:[OCMArg anyObjectRef]]).andReturn(realRealm);

    NSURL *fileURL = [NSURL fileURLWithPath:@"/some/realm/path"];
    self.realmManager = [[OCTRealmManager alloc] initWithDatabaseFileURL:fileURL encryptionKey:nil];
    self.realmManager = OCMPartialMock(self.realmManager);
}

- (void)tearDown
{
    [self.realmManager.realm beginWriteTransaction];
    [self.realmManager.realm deleteAllObjects];
    [self.realmManager.realm commitWriteTransaction];

    [(id)self.realmManager stopMocking];
    self.realmManager = nil;

    [self.realmMock stopMocking];
    self.realmMock = nil;

    // Put teardown code here. This method is called after the invocation of each test method in the class.
    [super tearDown];
}

- (OCTFriend *)createFriendWithFriendNumber:(OCTToxFriendNumber)friendNumber
{
    OCTFriend *friend = [OCTFriend new];
    friend.nickname = @"";
    friend.publicKey = [[NSUUID UUID] UUIDString];
    friend.friendNumber = friendNumber;

    return friend;
}

@end
