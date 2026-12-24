// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <XCTest/XCTest.h>
#import <OCMock/OCMock.h>
#import <malloc/malloc.h>
#import <os/lock.h>

#import "OCTChat.h"
#import "OCTRealmManager.h"
#import "OCTSubmanagerDataSource.h"
#import "OCTSubmanagerGroupsImpl.h"
#import "OCTTox+Private.h"
#import "OCTToxOptions.h"

/**
 * KHANDAQ (task 48, 24.12.2026): a value that tox_iterate writes (a friend's name and status message; a group's topic,
 * name and password; our name in a group) is two calls of toxcore for OCTTox to read, its size and then its copy into
 * room for that size, and a longer value written in between was written past the end of the copy. Each value is read
 * in one block of the tox queue, where tox_iterate runs, and each of ours is written in a block of it.
 *
 * These tests stand in for toxcore (the pointers of OCTTox+Private.h) for their own Tox alone. A value is "Old" until
 * the test changes it at the size of a read to one of 32 bytes: on the tox queue, as a friend or a member would change
 * it, or through OCTTox's writer called from another thread, as we would. The size waits for the change at most
 * kChangeWaitMs: off the tox queue the change comes before the copy; on it the change waits for the block that reads,
 * and the size waits the whole second. A copy writes no further than the room it was given (malloc_size: OCTTox
 * allocates each copy) and says when the value was longer than the size given. A test counts only once the change is
 * made by its end. setUp puts the stand-ins in, tearDown puts toxcore back, so no other test sees them.
 */
@interface OCTToxReadsOneBlockTests : XCTestCase

@property (strong, nonatomic) OCTTox *tox;

@end

/// The values the stand-in holds.
typedef NS_ENUM(NSInteger, OCTToxReadsKind) {
    OCTToxReadsKindFriendName,
    OCTToxReadsKindFriendStatusMessage,
    OCTToxReadsKindGroupTopic,
    OCTToxReadsKindGroupName,
    OCTToxReadsKindGroupPassword,
    OCTToxReadsKindGroupSelfName,
    OCTToxReadsKindCount,
};

/// A value as a change writes it: 32 bytes, within each limit of toxcore (a group's password, 32 bytes, is the least).
static NSString *const kLongValue = @"abcdefghijklmnopqrstuvwxyz012345";
/// The longest a size waits for the change, which comes at once when the read is made off the tox queue.
static const int64_t kChangeWaitMs = 1000;
/// The longest a test waits for a writer it called from another thread.
static const int64_t kWriterWaitMs = 5000;
static NSString *const kChatIdHex = @"5D2C8A0B7E314F6A9B0C1D2E3F405162738495A6B7C8D9E0F1021324354657B9";

/// What the stand-in for toxcore holds, under its lock: the Tox it stands in for, each value, the size it last gave of
/// each, whether a copy was given less room than a value took, and the change the test makes at a size.
static os_unfair_lock readsLock = OS_UNFAIR_LOCK_INIT;
static const Tox *standInTox = NULL;
static NSData *standInValues[OCTToxReadsKindCount];
static size_t sizesGiven[OCTToxReadsKindCount];
static BOOL copiedPastSize[OCTToxReadsKindCount];
static NSInteger kindChangedAtSize = -1;
static dispatch_block_t changeAtSize = nil;
static dispatch_semaphore_t changedSignal = nil;

static BOOL OCTToxReadsStandsInFor(const Tox *tox)
{
    os_unfair_lock_lock(&readsLock);
    const BOOL ours = tox != NULL && tox == standInTox;
    os_unfair_lock_unlock(&readsLock);
    return ours;
}

/// The size of a value as the stand-in gives it: the value's now. Asked to, it makes the test's change and waits for it
/// at most kChangeWaitMs, so that a change made off the block that reads comes before the copy.
static size_t OCTToxReadsSize(OCTToxReadsKind kind)
{
    os_unfair_lock_lock(&readsLock);
    const size_t size = standInValues[kind].length;
    sizesGiven[kind] = size;
    dispatch_block_t change = nil;
    if (kindChangedAtSize == kind) {
        kindChangedAtSize = -1;
        change = changeAtSize;
        changeAtSize = nil;
    }
    dispatch_semaphore_t changed = changedSignal;
    os_unfair_lock_unlock(&readsLock);

    if (change && changed) {
        change();
        dispatch_semaphore_wait(changed, dispatch_time(DISPATCH_TIME_NOW, kChangeWaitMs * (int64_t)NSEC_PER_MSEC));
    }
    return size;
}

/// The copy of a value as the stand-in writes it: the value's now, no further than the room of `bytes`; a value
/// longer than the size given is told.
static bool OCTToxReadsCopy(OCTToxReadsKind kind, uint8_t *bytes)
{
    os_unfair_lock_lock(&readsLock);
    NSData *value = standInValues[kind];
    if (value.length > sizesGiven[kind]) {
        copiedPastSize[kind] = YES;
    }
    os_unfair_lock_unlock(&readsLock);

    const size_t room = bytes ? malloc_size(bytes) : 0;
    if (room > 0 && value.length > 0) {
        memcpy(bytes, value.bytes, MIN(value.length, room));
    }
    return true;
}

/// A value written, as the stand-in takes it: the value from now on, and the size waiting for a change hears of it.
static bool OCTToxReadsWrite(OCTToxReadsKind kind, const uint8_t *bytes, size_t length)
{
    NSData *value = (bytes && length > 0) ? [NSData dataWithBytes:bytes length:length] : [NSData data];
    os_unfair_lock_lock(&readsLock);
    standInValues[kind] = value;
    dispatch_semaphore_t changed = changedSignal;
    os_unfair_lock_unlock(&readsLock);
    if (changed) {
        dispatch_semaphore_signal(changed);
    }
    return true;
}

/// A value of the stand-in set from the test, as toxcore would take it.
static void OCTToxReadsSetValue(OCTToxReadsKind kind, NSString *value)
{
    NSData *bytes = [value dataUsingEncoding:NSUTF8StringEncoding];
    OCTToxReadsWrite(kind, bytes.bytes, bytes.length);
}

static NSString *OCTToxReadsValue(OCTToxReadsKind kind)
{
    os_unfair_lock_lock(&readsLock);
    NSData *value = standInValues[kind];
    os_unfair_lock_unlock(&readsLock);
    return [[NSString alloc] initWithData:value encoding:NSUTF8StringEncoding];
}

/// The size and the copy of a value of `kind` as the stand-in answers them for the test's Tox; toxcore answers them for
/// any other.
#define OCT_TOX_READS_STAND_IN(kind, sizeName, copyName, toxcoreSize, toxcoreCopy, ErrorType, okError) \
    static size_t sizeName(const Tox *tox, uint32_t number, ErrorType *error) \
    { \
        if (! OCTToxReadsStandsInFor(tox)) { \
            return toxcoreSize(tox, number, error); \
        } \
        if (error) { \
            *error = okError; \
        } \
        return OCTToxReadsSize(kind); \
    } \
    static bool copyName(const Tox *tox, uint32_t number, uint8_t *bytes, ErrorType *error) \
    { \
        if (! OCTToxReadsStandsInFor(tox)) { \
            return toxcoreCopy(tox, number, bytes, error); \
        } \
        if (error) { \
            *error = okError; \
        } \
        return OCTToxReadsCopy(kind, bytes); \
    }

OCT_TOX_READS_STAND_IN(OCTToxReadsKindFriendName, OCTToxReadsFriendNameSize, OCTToxReadsFriendName,
                       tox_friend_get_name_size, tox_friend_get_name, Tox_Err_Friend_Query, TOX_ERR_FRIEND_QUERY_OK)
OCT_TOX_READS_STAND_IN(OCTToxReadsKindFriendStatusMessage, OCTToxReadsStatusMessageSize, OCTToxReadsStatusMessage,
                       tox_friend_get_status_message_size, tox_friend_get_status_message, Tox_Err_Friend_Query,
                       TOX_ERR_FRIEND_QUERY_OK)
OCT_TOX_READS_STAND_IN(OCTToxReadsKindGroupTopic, OCTToxReadsTopicSize, OCTToxReadsTopic,
                       tox_group_get_topic_size, tox_group_get_topic, Tox_Err_Group_State_Queries,
                       TOX_ERR_GROUP_STATE_QUERIES_OK)
OCT_TOX_READS_STAND_IN(OCTToxReadsKindGroupName, OCTToxReadsGroupNameSize, OCTToxReadsGroupName,
                       tox_group_get_name_size, tox_group_get_name, Tox_Err_Group_State_Queries,
                       TOX_ERR_GROUP_STATE_QUERIES_OK)
OCT_TOX_READS_STAND_IN(OCTToxReadsKindGroupPassword, OCTToxReadsPasswordSize, OCTToxReadsPassword,
                       tox_group_get_password_size, tox_group_get_password, Tox_Err_Group_State_Queries,
                       TOX_ERR_GROUP_STATE_QUERIES_OK)
OCT_TOX_READS_STAND_IN(OCTToxReadsKindGroupSelfName, OCTToxReadsSelfNameSize, OCTToxReadsSelfName,
                       tox_group_self_get_name_size, tox_group_self_get_name, Tox_Err_Group_Self_Query,
                       TOX_ERR_GROUP_SELF_QUERY_OK)

static bool OCTToxReadsSetSelfName(const Tox *tox, uint32_t groupNumber, const uint8_t *name, size_t length,
                                   Tox_Err_Group_Self_Name_Set *error)
{
    if (! OCTToxReadsStandsInFor(tox)) {
        return tox_group_self_set_name(tox, groupNumber, name, length, error);
    }
    if (error) {
        *error = TOX_ERR_GROUP_SELF_NAME_SET_OK;
    }
    return OCTToxReadsWrite(OCTToxReadsKindGroupSelfName, name, length);
}

static bool OCTToxReadsSetTopic(const Tox *tox, uint32_t groupNumber, const uint8_t *topic, size_t length,
                                Tox_Err_Group_Topic_Set *error)
{
    if (! OCTToxReadsStandsInFor(tox)) {
        return tox_group_set_topic(tox, groupNumber, topic, length, error);
    }
    if (error) {
        *error = TOX_ERR_GROUP_TOPIC_SET_OK;
    }
    return OCTToxReadsWrite(OCTToxReadsKindGroupTopic, topic, length);
}

static bool OCTToxReadsSetPassword(const Tox *tox, uint32_t groupNumber, const uint8_t *password, size_t length,
                                   Tox_Err_Group_Founder_Set_Password *error)
{
    if (! OCTToxReadsStandsInFor(tox)) {
        return tox_group_founder_set_password(tox, groupNumber, password, length, error);
    }
    if (error) {
        *error = TOX_ERR_GROUP_FOUNDER_SET_PASSWORD_OK;
    }
    return OCTToxReadsWrite(OCTToxReadsKindGroupPassword, password, length);
}

@implementation OCTToxReadsOneBlockTests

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
    XCTAssertNotNil([self.tox valueForKey:@"toxQueue"]);

    NSData *old = [@"Old" dataUsingEncoding:NSUTF8StringEncoding];
    os_unfair_lock_lock(&readsLock);
    standInTox = self.tox.tox;
    for (NSInteger kind = 0; kind < OCTToxReadsKindCount; kind++) {
        standInValues[kind] = old;
        sizesGiven[kind] = 0;
        copiedPastSize[kind] = NO;
    }
    kindChangedAtSize = -1;
    changeAtSize = nil;
    changedSignal = dispatch_semaphore_create(0);
    os_unfair_lock_unlock(&readsLock);

    _tox_friend_get_name_size = OCTToxReadsFriendNameSize;
    _tox_friend_get_name = OCTToxReadsFriendName;
    _tox_friend_get_status_message_size = OCTToxReadsStatusMessageSize;
    _tox_friend_get_status_message = OCTToxReadsStatusMessage;
    _tox_group_get_topic_size = OCTToxReadsTopicSize;
    _tox_group_get_topic = OCTToxReadsTopic;
    _tox_group_get_name_size = OCTToxReadsGroupNameSize;
    _tox_group_get_name = OCTToxReadsGroupName;
    _tox_group_get_password_size = OCTToxReadsPasswordSize;
    _tox_group_get_password = OCTToxReadsPassword;
    _tox_group_self_get_name_size = OCTToxReadsSelfNameSize;
    _tox_group_self_get_name = OCTToxReadsSelfName;
    _tox_group_self_set_name = OCTToxReadsSetSelfName;
    _tox_group_set_topic = OCTToxReadsSetTopic;
    _tox_group_founder_set_password = OCTToxReadsSetPassword;
}

- (void)tearDown
{
    // toxcore again, for every other test.
    _tox_friend_get_name_size = tox_friend_get_name_size;
    _tox_friend_get_name = tox_friend_get_name;
    _tox_friend_get_status_message_size = tox_friend_get_status_message_size;
    _tox_friend_get_status_message = tox_friend_get_status_message;
    _tox_group_get_topic_size = tox_group_get_topic_size;
    _tox_group_get_topic = tox_group_get_topic;
    _tox_group_get_name_size = tox_group_get_name_size;
    _tox_group_get_name = tox_group_get_name;
    _tox_group_get_password_size = tox_group_get_password_size;
    _tox_group_get_password = tox_group_get_password;
    _tox_group_self_get_name_size = tox_group_self_get_name_size;
    _tox_group_self_get_name = tox_group_self_get_name;
    _tox_group_self_set_name = tox_group_self_set_name;
    _tox_group_set_topic = tox_group_set_topic;
    _tox_group_founder_set_password = tox_group_founder_set_password;
    os_unfair_lock_lock(&readsLock);
    standInTox = NULL;
    for (NSInteger kind = 0; kind < OCTToxReadsKindCount; kind++) {
        standInValues[kind] = nil;
    }
    kindChangedAtSize = -1;
    changeAtSize = nil;
    changedSignal = nil;
    os_unfair_lock_unlock(&readsLock);
    self.tox = nil;

    [super tearDown];
}

#pragma mark - What tox_iterate writes

- (void)testAFriendsNameFitsItsCopyWhileTheFriendSendsALongerOne
{
    [self changeOnTheToxQueueAtTheSizeOf:OCTToxReadsKindFriendName];
    NSString *name = [self.tox friendNameWithFriendNumber:0 error:nil];

    [self assertTheReadOf:OCTToxReadsKindFriendName got:name];
}

- (void)testAFriendsStatusMessageFitsItsCopyWhileTheFriendSendsALongerOne
{
    [self changeOnTheToxQueueAtTheSizeOf:OCTToxReadsKindFriendStatusMessage];
    NSString *message = [self.tox friendStatusMessageWithFriendNumber:0 error:nil];

    [self assertTheReadOf:OCTToxReadsKindFriendStatusMessage got:message];
}

- (void)testTheTopicOfAGroupFitsItsCopyWhileAMemberSetsALongerOne
{
    [self changeOnTheToxQueueAtTheSizeOf:OCTToxReadsKindGroupTopic];
    NSString *topic = [self.tox groupTopicForGroupNumber:0 error:nil];

    [self assertTheReadOf:OCTToxReadsKindGroupTopic got:topic];
}

- (void)testTheNameOfAGroupFitsItsCopyWhileTheGroupBringsALongerOne
{
    [self changeOnTheToxQueueAtTheSizeOf:OCTToxReadsKindGroupName];
    NSString *name = [self.tox groupNameForGroupNumber:0 error:nil];

    [self assertTheReadOf:OCTToxReadsKindGroupName got:name];
}

- (void)testThePasswordOfAGroupFitsItsCopyWhileTheFounderSetsALongerOne
{
    [self changeOnTheToxQueueAtTheSizeOf:OCTToxReadsKindGroupPassword];
    NSString *password = [self.tox groupPasswordForGroupNumber:0 error:nil];

    [self assertTheReadOf:OCTToxReadsKindGroupPassword got:password];
}

- (void)testOurNameInAGroupFitsItsCopyWhileALongerOneIsWritten
{
    [self changeOnTheToxQueueAtTheSizeOf:OCTToxReadsKindGroupSelfName];
    NSString *name = [self.tox groupSelfNameForGroupNumber:0 error:nil];

    [self assertTheReadOf:OCTToxReadsKindGroupSelfName got:name];
}

#pragma mark - What we write

/// Our name in a group, which the screens read while we rename ourselves from another one.
- (void)testOurNameInAGroupIsWrittenInABlockOfTheToxQueue
{
    OCTTox *tox = self.tox;
    __block BOOL wrote = NO;
    dispatch_group_t writing = dispatch_group_create();
    [self changeAtTheSizeOf:OCTToxReadsKindGroupSelfName with:^{
        dispatch_group_async(writing, dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
            wrote = [tox groupSelfSetName:kLongValue groupNumber:0 error:nil];
        });
    }];
    NSString *name = [self.tox groupSelfNameForGroupNumber:0 error:nil];

    [self assertTheWriterEnded:writing];
    XCTAssertTrue(wrote, @"toxcore did not take our name");
    [self assertTheReadOf:OCTToxReadsKindGroupSelfName got:name];
}

- (void)testOurTopicOfAGroupIsWrittenInABlockOfTheToxQueue
{
    OCTTox *tox = self.tox;
    __block BOOL wrote = NO;
    dispatch_group_t writing = dispatch_group_create();
    [self changeAtTheSizeOf:OCTToxReadsKindGroupTopic with:^{
        dispatch_group_async(writing, dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
            wrote = [tox groupSetTopic:kLongValue groupNumber:0 error:nil];
        });
    }];
    NSString *topic = [self.tox groupTopicForGroupNumber:0 error:nil];

    [self assertTheWriterEnded:writing];
    XCTAssertTrue(wrote, @"toxcore did not take our topic");
    [self assertTheReadOf:OCTToxReadsKindGroupTopic got:topic];
}

- (void)testOurPasswordOfAGroupIsWrittenInABlockOfTheToxQueue
{
    OCTTox *tox = self.tox;
    __block BOOL wrote = NO;
    dispatch_group_t writing = dispatch_group_create();
    [self changeAtTheSizeOf:OCTToxReadsKindGroupPassword with:^{
        dispatch_group_async(writing, dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
            wrote = [tox groupFounderSetPassword:kLongValue groupNumber:0 error:nil];
        });
    }];
    NSString *password = [self.tox groupPasswordForGroupNumber:0 error:nil];

    [self assertTheWriterEnded:writing];
    XCTAssertTrue(wrote, @"toxcore did not take our password");
    [self assertTheReadOf:OCTToxReadsKindGroupPassword got:password];
}

#pragma mark - What the profile keeps of a group

/// The topic, the name and the password of a group the profile keeps are of one moment: the group changes all three
/// as soon as toxcore gave the size of its topic, and the profile has none of the changed ones.
- (void)testTheTopicTheNameAndThePasswordOfAGroupAreReadAtOneMoment
{
    OCTToxReadsSetValue(OCTToxReadsKindGroupTopic, @"Topic A");
    OCTToxReadsSetValue(OCTToxReadsKindGroupName, @"Name A");
    OCTToxReadsSetValue(OCTToxReadsKindGroupPassword, @"Password A");
    OCTTox *tox = self.tox;
    [self changeAtTheSizeOf:OCTToxReadsKindGroupTopic with:^{
        [tox performBlockOnToxQueue:^{
            OCTToxReadsSetValue(OCTToxReadsKindGroupTopic, @"Topic B");
            OCTToxReadsSetValue(OCTToxReadsKindGroupName, @"Name B");
            OCTToxReadsSetValue(OCTToxReadsKindGroupPassword, @"Password B");
        }];
    }];

    NSString *root = [NSTemporaryDirectory() stringByAppendingPathComponent:[[NSUUID UUID] UUIDString]];
    [[NSFileManager defaultManager] createDirectoryAtPath:root
                              withIntermediateDirectories:YES
                                               attributes:nil
                                                    error:nil];
    NSURL *databaseURL = [NSURL fileURLWithPath:[root stringByAppendingPathComponent:@"database.realm"]];
    OCTRealmManager *realmManager = [[OCTRealmManager alloc] initWithDatabaseFileURL:databaseURL encryptionKey:nil];
    OCTChat *chat = [realmManager getOrCreateGroupChatWithGroupNumber:0
                                                            chatIdHex:kChatIdHex
                                                            groupName:@"Before"
                                                         privacyState:OCTToxGroupPrivacyStatePrivate];
    id dataSource = OCMProtocolMock(@protocol(OCTSubmanagerDataSource));
    OCMStub([dataSource managerGetTox]).andReturn(self.tox);
    OCMStub([dataSource managerGetRealmManager]).andReturn(realmManager);
    OCTSubmanagerGroupsImpl *groups = [OCTSubmanagerGroupsImpl new];
    groups.dataSource = dataSource;

    [groups refreshGroupMetadataForChat:chat];

    [self.tox performSyncBlockOnToxQueue:^{
    }];
    XCTAssertEqualObjects(OCTToxReadsValue(OCTToxReadsKindGroupTopic), @"Topic B",
                          @"the group did not change: the test does not count");
    XCTAssertEqualObjects(OCTToxReadsValue(OCTToxReadsKindGroupName), @"Name B");
    XCTAssertEqualObjects(OCTToxReadsValue(OCTToxReadsKindGroupPassword), @"Password B");
    XCTAssertEqualObjects(chat.groupTopic, @"Topic A");
    XCTAssertEqualObjects(chat.groupName, @"Name A", @"the name is of a moment after the topic's");
    XCTAssertEqualObjects(chat.groupPassword, @"Password A", @"the password is of a moment after the topic's");

    groups = nil;
    chat = nil;
    realmManager = nil;
    [[NSFileManager defaultManager] removeItemAtPath:root error:nil];
}

#pragma mark - Private

/// At the next size of `kind`, the value becomes kLongValue on the tox queue, as tox_iterate writes it there.
- (void)changeOnTheToxQueueAtTheSizeOf:(OCTToxReadsKind)kind
{
    OCTTox *tox = self.tox;
    [self changeAtTheSizeOf:kind with:^{
        [tox performBlockOnToxQueue:^{
            OCTToxReadsSetValue(kind, kLongValue);
        }];
    }];
}

- (void)changeAtTheSizeOf:(OCTToxReadsKind)kind with:(dispatch_block_t)change
{
    os_unfair_lock_lock(&readsLock);
    kindChangedAtSize = kind;
    changeAtSize = [change copy];
    os_unfair_lock_unlock(&readsLock);
}

/// The writer called from another thread ended.
- (void)assertTheWriterEnded:(dispatch_group_t)writing
{
    const dispatch_time_t bound = dispatch_time(DISPATCH_TIME_NOW, kWriterWaitMs * (int64_t)NSEC_PER_MSEC);
    const intptr_t waited = dispatch_group_wait(writing, bound);
    XCTAssertEqual(waited, (intptr_t)0, @"the writer did not end");
}

/// The read got the value as it was at its size, and its copy had room for what toxcore wrote; the test counts only if
/// the value did change by the time the tox queue ran what it was given.
- (void)assertTheReadOf:(OCTToxReadsKind)kind got:(NSString *)read
{
    [self.tox performSyncBlockOnToxQueue:^{
    }];
    os_unfair_lock_lock(&readsLock);
    const BOOL pastSize = copiedPastSize[kind];
    os_unfair_lock_unlock(&readsLock);
    XCTAssertEqualObjects(OCTToxReadsValue(kind), kLongValue, @"the value did not change: the test does not count");
    XCTAssertFalse(pastSize, @"toxcore wrote more of the value than its copy had room for");
    XCTAssertEqualObjects(read, @"Old");
}

@end
