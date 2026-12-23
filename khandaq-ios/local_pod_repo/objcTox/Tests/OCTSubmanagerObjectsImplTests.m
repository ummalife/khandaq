// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <OCMock/OCMock.h>
#import <XCTest/XCTest.h>

#import "OCTSubmanagerObjectsImpl.h"
#import "OCTRealmManager.h"
#import "OCTFriend.h"
#import "OCTFriendRequest.h"
#import "OCTChat.h"
#import "OCTMessageAbstract.h"
#import "OCTSettingsStorageObject.h"

@interface OCTSubmanagerObjectsImplTests : XCTestCase

@property (strong, nonatomic) OCTSubmanagerObjectsImpl *submanager;
@property (strong, nonatomic) id dataSource;
@property (strong, nonatomic) id realmManager;

@end

@implementation OCTSubmanagerObjectsImplTests

- (void)setUp
{
    [super setUp];
    // Put setup code here. This method is called before the invocation of each test method in the class.

    self.dataSource = OCMProtocolMock(@protocol(OCTSubmanagerDataSource));

    self.realmManager = OCMClassMock([OCTRealmManager class]);
    OCMStub([self.dataSource managerGetRealmManager]).andReturn(self.realmManager);

    self.submanager = [OCTSubmanagerObjectsImpl new];
    self.submanager.dataSource = self.dataSource;
}

- (void)tearDown
{
    self.dataSource = nil;
    self.realmManager = nil;
    self.submanager = nil;

    // Put teardown code here. This method is called after the invocation of each test method in the class.
    [super tearDown];
}

- (void)testFetchRequestByType
{
    // KHANDAQ (pod tests, 23.12.2026): a real predicate and plain objects for the results, which only have to be told
    // apart. Class mocks of NSPredicate and RLMResults replace the class methods of both in the whole process while
    // they live, and a forwarded +predicateWithFormat: loses its variadic arguments.
    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"uniqueIdentifier == %@", @"identifier"];

    id results1 = [NSObject new];
    id results2 = [NSObject new];
    id results3 = [NSObject new];
    id results4 = [NSObject new];

    OCMStub([self.realmManager objectsWithClass:[OCTFriend class]
                                      predicate:predicate]).andReturn(results1);
    OCMStub([self.realmManager objectsWithClass:[OCTFriendRequest class]
                                      predicate:predicate]).andReturn(results2);
    OCMStub([self.realmManager objectsWithClass:[OCTChat class]
                                      predicate:predicate]).andReturn(results3);
    OCMStub([self.realmManager objectsWithClass:[OCTMessageAbstract class]
                                      predicate:predicate]).andReturn(results4);

    XCTAssertEqual(results1, [self.submanager objectsForType:OCTFetchRequestTypeFriend
                                                   predicate:predicate]);
    XCTAssertEqual(results2, [self.submanager objectsForType:OCTFetchRequestTypeFriendRequest
                                                   predicate:predicate]);
    XCTAssertEqual(results3, [self.submanager objectsForType:OCTFetchRequestTypeChat
                                                   predicate:predicate]);
    XCTAssertEqual(results4, [self.submanager objectsForType:OCTFetchRequestTypeMessageAbstract
                                                   predicate:predicate]);
}

- (void)testGenericSettingsData
{
    NSData *stored = [@"stored string" dataUsingEncoding:NSUTF8StringEncoding];
    NSData *data = [@"some string" dataUsingEncoding:NSUTF8StringEncoding];

    // KHANDAQ (pod tests, 23.12.2026): an unmanaged settings object stands for the stored one, and the realm manager's
    // update runs its block on it, as the real one does inside a write. A class mock of a Realm model would mock the
    // class methods Realm calls on the model for as long as it lived.
    OCTSettingsStorageObject *settingsStorage = [OCTSettingsStorageObject new];
    settingsStorage.genericSettingsData = stored;

    OCMStub([self.realmManager settingsStorage]).andReturn(settingsStorage);
    OCMStub([self.realmManager updateObject:settingsStorage withBlock:[OCMArg checkWithBlock:^BOOL (id obj) {
        void (^block)(id) = obj;
        block(settingsStorage);
        return YES;
    }]]);

    XCTAssertEqualObjects(self.submanager.genericSettingsData, stored);

    self.submanager.genericSettingsData = data;

    OCMVerify([self.realmManager updateObject:settingsStorage withBlock:[OCMArg any]]);
    XCTAssertEqualObjects(settingsStorage.genericSettingsData, data);
}

- (void)testObjectWithUniqueIdentifier
{
    NSString *identifier = @"identifier";

    id object1 = OCMClassMock([OCTObject class]);
    id object2 = OCMClassMock([OCTObject class]);
    id object3 = OCMClassMock([OCTObject class]);
    id object4 = OCMClassMock([OCTObject class]);

    OCMStub([self.realmManager objectWithUniqueIdentifier:identifier class:[OCTFriend class]]).andReturn(object1);
    OCMStub([self.realmManager objectWithUniqueIdentifier:identifier class:[OCTFriendRequest class]]).andReturn(object2);
    OCMStub([self.realmManager objectWithUniqueIdentifier:identifier class:[OCTChat class]]).andReturn(object3);
    OCMStub([self.realmManager objectWithUniqueIdentifier:identifier class:[OCTMessageAbstract class]]).andReturn(object4);

    XCTAssertEqual(object1, [self.submanager objectWithUniqueIdentifier:identifier forType:OCTFetchRequestTypeFriend]);
    XCTAssertEqual(object2, [self.submanager objectWithUniqueIdentifier:identifier forType:OCTFetchRequestTypeFriendRequest]);
    XCTAssertEqual(object3, [self.submanager objectWithUniqueIdentifier:identifier forType:OCTFetchRequestTypeChat]);
    XCTAssertEqual(object4, [self.submanager objectWithUniqueIdentifier:identifier forType:OCTFetchRequestTypeMessageAbstract]);
}

- (void)testChangeFriendNickname
{
    OCTFriend *friend = [OCTFriend new];

    OCMStub([self.realmManager updateObject:friend withBlock:[OCMArg checkWithBlock:^BOOL (id obj) {
        void (^block)(id) = obj;
        block(friend);
        return YES;
    }]]);

    [self.submanager changeFriend:friend nickname:@"new"];

    XCTAssertEqualObjects(friend.nickname, @"new");
}

- (void)testChangeFriendNicknameEmpty1
{
    OCTFriend *friend = [OCTFriend new];
    friend.nickname = @"nickname";
    friend.name = @"name";
    friend.publicKey = @"public";

    OCMStub([self.realmManager updateObject:friend withBlock:[OCMArg checkWithBlock:^BOOL (id obj) {
        void (^block)(id) = obj;
        block(friend);
        return YES;
    }]]);

    [self.submanager changeFriend:friend nickname:@""];

    XCTAssertEqualObjects(friend.nickname, @"name");
}

- (void)testChangeFriendNicknameEmpty2
{
    OCTFriend *friend = [OCTFriend new];
    friend.nickname = @"nickname";
    friend.name = @"";
    friend.publicKey = @"public";

    OCMStub([self.realmManager updateObject:friend withBlock:[OCMArg checkWithBlock:^BOOL (id obj) {
        void (^block)(id) = obj;
        block(friend);
        return YES;
    }]]);

    [self.submanager changeFriend:friend nickname:@""];

    XCTAssertEqualObjects(friend.nickname, @"public");
}

- (void)testChangeChatEnteredText
{
    OCTChat *chat = [OCTChat new];

    OCMStub([self.realmManager updateObject:chat withBlock:[OCMArg checkWithBlock:^BOOL (id obj) {
        void (^block)(id) = obj;
        block(chat);
        return YES;
    }]]);

    [self.submanager changeChat:chat enteredText:@"text"];

    XCTAssertEqualObjects(chat.enteredText, @"text");
}

- (void)testChangeChatEnteredLastReadDateInterval
{
    OCTChat *chat = [OCTChat new];

    OCMStub([self.realmManager updateObject:chat withBlock:[OCMArg checkWithBlock:^BOOL (id obj) {
        void (^block)(id) = obj;
        block(chat);
        return YES;
    }]]);

    [self.submanager changeChat:chat lastReadDateInterval:17];

    XCTAssertEqual(chat.lastReadDateInterval, 17);
}

@end
