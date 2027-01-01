// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <XCTest/XCTest.h>
#import <CommonCrypto/CommonDigest.h>
#import <Realm/Realm.h>
#import <sys/stat.h>
#import <unistd.h>

#import "OCTChat.h"
#import "OCTFriend.h"
#import "OCTKeepHistory.h"
#import "OCTManagerConstants.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageFile.h"
#import "OCTMessageText.h"
#import "OCTNgcKeyValue.h"
#import "OCTPushRows.h"
#import "OCTRealmManager.h"
#import "OCTSettingsStorageObject.h"
#import "OCTSubmanagerDataSource.h"
#import "OCTSubmanagerObjectsImpl.h"

@interface OCTRealmManager (KeepHistoryTests)

+ (RLMRealmConfiguration *)configurationWithFileURL:(NSURL *)fileURL encryptionKey:(NSData *)encryptionKey;

@end

/// The build the tests start as, and the one after it.
static NSString *const kKeepTestsBuild = @"143060";
static NSString *const kKeepTestsNextBuild = @"143061";
/// The key of the settings row of a profile (OCTRealmManager).
static NSString *const kKeepTestsSettingsKey = @"kSettingsStorageObjectPrimaryKey";
/// A contact's public key as tox gives it; a database made again from the save may keep it in another case.
static NSString *const kKeepTestsContactKey = @"F1F2F3F4F5F6F7F8F9FAFBFCFDFEFF000102030405060708090A0B0C0D0E0F10";

/// The hex of the SHA-256 of the file at `path`, nil when it cannot be read.
static NSString *OCTKeepTestsDigest(NSString *path)
{
    NSData *data = [NSData dataWithContentsOfFile:path];
    if (! data) {
        return nil;
    }
    unsigned char digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256(data.bytes, (CC_LONG)data.length, digest);
    NSMutableString *hex = [NSMutableString stringWithCapacity:CC_SHA256_DIGEST_LENGTH * 2];
    for (NSUInteger i = 0; i < CC_SHA256_DIGEST_LENGTH; i++) {
        [hex appendFormat:@"%02x", digest[i]];
    }
    return hex;
}

/// The folder of the repository, from the path of this file (khandaq-ios/local_pod_repo/objcTox/Tests).
static NSString *OCTKeepTestsRepository(void)
{
    NSString *path = @(__FILE__);
    for (NSUInteger i = 0; i < 5; i++) {
        path = path.stringByDeletingLastPathComponent;
    }
    return path;
}

/// The cases of tools/keep-history/keep_vectors.json, which the tool and docs/KEEP-HISTORY.md share.
static NSDictionary *OCTKeepTestsVectors(void)
{
    NSString *path = [OCTKeepTestsRepository() stringByAppendingPathComponent:@"tools/keep-history/keep_vectors.json"];
    NSData *data = [NSData dataWithContentsOfFile:path];
    return data ? [NSJSONSerialization JSONObjectWithData:data options:0 error:nil] : nil;
}

static id OCTKeepTestsValue(id value)
{
    return value == [NSNull null] ? nil : value;
}

static OCTKeepHistoryRow *OCTKeepTestsRow(NSDictionary *json)
{
    OCTKeepHistoryRow *row = [OCTKeepHistoryRow new];
    row.uniqueIdentifier = json[@"uid"];
    row.chat = json[@"chat"];
    row.sender = OCTKeepTestsValue(json[@"sender"]);
    row.kind = json[@"kind"];
    row.text = OCTKeepTestsValue(json[@"text"]);
    row.date = [json[@"date"] doubleValue];
    row.msgv3 = OCTKeepTestsValue(json[@"msgv3"]);
    row.groupMsgId = OCTKeepTestsValue(json[@"groupMsgId"]);
    row.fileId = OCTKeepTestsValue(json[@"fileId"]);
    return row;
}

static NSString *OCTKeepTestsDecisionName(OCTKeepHistoryDecision decision)
{
    switch (decision) {
        case OCTKeepHistoryDecisionSkipSpace:
            return @"skip-space";
        case OCTKeepHistoryDecisionSkipAttempts:
            return @"skip-attempts";
        case OCTKeepHistoryDecisionSkipNewer:
            return @"skip-newer";
        case OCTKeepHistoryDecisionSwap:
            return @"swap";
        case OCTKeepHistoryDecisionMerge:
            return @"merge";
    }
    return @"unknown";
}

static NSString *OCTKeepTestsFailureName(OCTKeepHistoryFailure failure)
{
    switch (failure) {
        case OCTKeepHistoryFailureNewer:
            return @"newer";
        case OCTKeepHistoryFailureUnavailable:
            return @"unavailable";
        case OCTKeepHistoryFailureUnopenable:
            return @"unopenable";
    }
    return @"unknown";
}

static NSData *OCTKeepTestsBytes(uint8_t byte, NSUInteger length)
{
    NSMutableData *data = [NSMutableData dataWithLength:length];
    memset(data.mutableBytes, byte, length);
    return data;
}

#pragma mark - Rows of a profile

static OCTFriend *OCTKeepTestsFriend(RLMRealm *realm, NSString *uid, NSString *publicKey)
{
    OCTFriend *friend = [OCTFriend new];
    friend.uniqueIdentifier = uid;
    friend.publicKey = publicKey;
    friend.nickname = uid;
    [realm addObject:friend];
    return friend;
}

static OCTChat *OCTKeepTestsChat(RLMRealm *realm, NSString *uid, OCTFriend *friend)
{
    OCTChat *chat = [OCTChat new];
    chat.uniqueIdentifier = uid;
    if (friend) {
        [chat.friends addObject:friend];
    }
    [realm addObject:chat];
    return chat;
}

static OCTChat *OCTKeepTestsGroup(RLMRealm *realm, NSString *uid, NSString *chatIdHex, int32_t number)
{
    OCTChat *chat = [OCTChat new];
    chat.uniqueIdentifier = uid;
    chat.isGroup = YES;
    chat.groupNumber = number;
    chat.groupChatIdHex = chatIdHex;
    chat.groupName = uid;
    [realm addObject:chat];
    return chat;
}

static OCTMessageAbstract *OCTKeepTestsMessage(RLMRealm *realm,
                                               NSString *uid,
                                               OCTChat *chat,
                                               NSString *sender,
                                               NSTimeInterval date)
{
    OCTMessageAbstract *message = [OCTMessageAbstract new];
    message.uniqueIdentifier = uid;
    message.chatUniqueIdentifier = chat.uniqueIdentifier;
    message.senderUniqueIdentifier = sender;
    message.dateInterval = date;
    message.sortTimestamp = date;
    return message;
}

static void OCTKeepTestsStore(RLMRealm *realm, OCTChat *chat, OCTMessageAbstract *message)
{
    [realm addObject:message];
    if (message.dateInterval >= chat.lastActivityDateInterval) {
        chat.lastMessage = message;
        chat.lastActivityDateInterval = message.dateInterval;
    }
}

static void OCTKeepTestsText(RLMRealm *realm,
                             NSString *uid,
                             OCTChat *chat,
                             NSString *sender,
                             NSString *words,
                             NSTimeInterval date,
                             NSString *hash)
{
    OCTMessageText *text = [OCTMessageText new];
    text.uniqueIdentifier = [uid stringByAppendingString:@"-text"];
    text.text = words;
    text.msgv3HashHex = hash;
    OCTMessageAbstract *message = OCTKeepTestsMessage(realm, uid, chat, sender, date);
    message.messageText = text;
    OCTKeepTestsStore(realm, chat, message);
}

static void OCTKeepTestsFile(RLMRealm *realm, NSString *uid, OCTChat *chat, NSString *fileIdHex, NSTimeInterval date)
{
    OCTMessageFile *file = [OCTMessageFile new];
    file.uniqueIdentifier = [uid stringByAppendingString:@"-file"];
    file.fileIdHex = fileIdHex;
    file.fileName = @"photo.jpg";
    file.fileSize = 1024;
    OCTMessageAbstract *message = OCTKeepTestsMessage(realm, uid, chat, nil, date);
    message.messageFile = file;
    OCTKeepTestsStore(realm, chat, message);
}

/// A text of the contact as it came over Tox, fields of its own set (task 57): the text a row from a push stood for.
static void OCTKeepTestsTextThatCame(RLMRealm *realm, NSString *uid, OCTChat *chat, NSString *sender, NSString *hash)
{
    OCTMessageText *text = [OCTMessageText new];
    text.uniqueIdentifier = [uid stringByAppendingString:@"-text"];
    text.text = @"Are you there? I am at the gate";
    text.msgv3HashHex = hash;
    text.isDelivered = YES;
    text.type = OCTToxMessageTypeNormal;
    text.messageId = 7;
    OCTMessageAbstract *message = OCTKeepTestsMessage(realm, uid, chat, sender, 2000.5);
    message.tssent = 1990;
    message.tsrcvd = 2000.5;
    message.sortTimestamp = 1990;
    message.reactionsJSON = @"{\"1F44D\":[\"me\"]}";
    message.edited = YES;
    message.editedTimestamp = 2100;
    message.messageText = text;
    OCTKeepTestsStore(realm, chat, message);
}

/// A row a push put in for a text of the contact (task 57): the start of its words the preview told, the hash of the
/// text, and no text over Tox yet.
static void OCTKeepTestsRowFromPush(RLMRealm *realm, NSString *uid, OCTChat *chat, NSString *sender, NSString *hash)
{
    OCTMessageText *text = [OCTMessageText new];
    text.uniqueIdentifier = [uid stringByAppendingString:@"-text"];
    text.text = @"Are you there? I am at the g";
    text.msgv3HashHex = hash;
    text.pushRow = OCTPushRowStateCut;
    OCTMessageAbstract *message = OCTKeepTestsMessage(realm, uid, chat, sender, 1995);
    message.tssent = 1990;
    message.sortTimestamp = 1990;
    message.messageText = text;
    OCTKeepTestsStore(realm, chat, message);
}

static void OCTKeepTestsValueRow(RLMRealm *realm, NSString *key, NSString *value)
{
    OCTNgcKeyValue *row = [OCTNgcKeyValue new];
    row.uniqueIdentifier = key;
    row.value = value;
    [realm addObject:row];
}

/// What OCTManagerImpl gives its submanagers: here only the realm manager.
@interface OCTKeepTestsDataSource : NSObject <OCTSubmanagerDataSource>

@property (strong, nonatomic) OCTRealmManager *realmManager;

@end

@implementation OCTKeepTestsDataSource

- (OCTTox *)managerGetTox
{
    return nil;
}

- (BOOL)managerIsToxConnected
{
    return NO;
}

- (void)managerSaveTox
{}

- (OCTRealmManager *)managerGetRealmManager
{
    return self.realmManager;
}

- (id<OCTFileStorageProtocol>)managerGetFileStorage
{
    return nil;
}

- (NSNotificationCenter *)managerGetNotificationCenter
{
    return nil;
}

- (BOOL)managerUseFauxOfflineMessaging
{
    return NO;
}

- (id<OCTSubmanagerChats>)managerGetChats
{
    return nil;
}

- (id<OCTSubmanagerFriends>)managerGetFriends
{
    return nil;
}

- (id<OCTSubmanagerFiles>)managerGetFiles
{
    return nil;
}

@end

/**
 * KHANDAQ (docs/KEEP-HISTORY.md): an update never loses the history of a profile. The rules against the cases of
 * tools/keep-history/keep_vectors.json, then each start on real files in a folder of the profile's own: a database a
 * newer version wrote, one that cannot be reached now, one that never opens, the copy an earlier build moved aside
 * (.corrupt), a copy kept aside taken back in place of the database made for it or into a database of its own, a
 * compaction whose file stayed beside the database, and what a start leaves for a later one.
 */
@interface OCTKeepHistoryTests : XCTestCase

@property (copy, nonatomic) NSString *root;
@property (copy, nonatomic) NSString *livePath;
@property (strong, nonatomic) NSDictionary *vectors;

@end

@implementation OCTKeepHistoryTests

- (void)setUp
{
    [super setUp];

    self.root = [NSTemporaryDirectory() stringByAppendingPathComponent:[[NSUUID UUID] UUIDString]];
    [[NSFileManager defaultManager] createDirectoryAtPath:self.root withIntermediateDirectories:YES attributes:nil error:nil];
    self.livePath = [self.root stringByAppendingPathComponent:@"database"];
    self.vectors = OCTKeepTestsVectors();
    [OCTKeepHistory setBuildForTesting:kKeepTestsBuild];
    [OCTKeepHistory setFreeBytesReaderForTesting:nil];
}

- (void)tearDown
{
    [OCTKeepHistory setBuildForTesting:nil];
    [OCTKeepHistory setFreeBytesReaderForTesting:nil];
    chmod(self.livePath.fileSystemRepresentation, 0644);
    [[NSFileManager defaultManager] removeItemAtPath:self.root error:nil];

    [super tearDown];
}

#pragma mark - The rules, against the vectors

- (void)testTheNamesOfTheCopiesFollowTheVectors
{
    NSArray<NSDictionary *> *cases = self.vectors[@"names"];
    XCTAssertGreaterThan(cases.count, 0u, @"no vectors under %@", OCTKeepTestsRepository());
    for (NSDictionary *one in cases) {
        NSDate *date = [NSDate dateWithTimeIntervalSince1970:[one[@"utcSeconds"] doubleValue]];
        NSString *name = [OCTKeepHistory nameForBase:one[@"base"] kind:one[@"kind"] date:date existing:one[@"existing"]];
        XCTAssertEqualObjects(name, one[@"expect"], @"%@", one[@"what"]);
    }
}

- (void)testTheCopiesAStartTakesBackFollowTheVectors
{
    NSArray<NSDictionary *> *cases = self.vectors[@"candidates"];
    XCTAssertGreaterThan(cases.count, 0u);
    for (NSDictionary *one in cases) {
        NSMutableArray<NSString *> *found = [NSMutableArray new];
        for (NSString *entry in one[@"entries"]) {
            if ([OCTKeepHistory isCandidateName:entry base:one[@"base"]]) {
                [found addObject:entry];
            }
        }
        XCTAssertEqualObjects(found, one[@"expect"], @"%@", one[@"what"]);
    }
}

- (void)testWhatAStartDoesWithACopyFollowsTheVectors
{
    NSArray<NSDictionary *> *cases = self.vectors[@"recovery"];
    XCTAssertGreaterThan(cases.count, 0u);
    for (NSDictionary *one in cases) {
        NSDictionary *input = one[@"input"];
        const OCTKeepHistoryDecision decision =
            [OCTKeepHistory decisionForCandidate:input[@"candidate"]
                                      liveExists:[input[@"liveExists"] boolValue]
                                  liveFallbackOf:OCTKeepTestsValue(input[@"liveFallbackOf"])
                                       copyBytes:[input[@"copyBytes"] unsignedLongLongValue]
                                       freeBytes:[input[@"freeBytes"] unsignedLongLongValue]
                                      unfinished:[input[@"unfinished"] integerValue]
                                    attemptBuild:OCTKeepTestsValue(input[@"attemptBuild"])
                                           build:input[@"build"]
                                      copySchema:OCTKeepTestsValue(input[@"copySchema"])
                                       appSchema:[input[@"appSchema"] unsignedLongLongValue]];
        XCTAssertEqualObjects(OCTKeepTestsDecisionName(decision), one[@"expect"], @"%@", one[@"what"]);
    }
}

- (void)testTheDuplicatesOfAMessageFollowTheVectors
{
    NSArray<NSDictionary *> *cases = self.vectors[@"duplicates"];
    XCTAssertGreaterThan(cases.count, 0u);
    for (NSDictionary *one in cases) {
        OCTKeepHistoryRow *source = OCTKeepTestsRow(one[@"source"]);
        BOOL duplicate = NO;
        for (NSDictionary *target in one[@"target"]) {
            duplicate = duplicate || [OCTKeepHistory row:source duplicatesRow:OCTKeepTestsRow(target)];
        }
        XCTAssertEqual(duplicate, [one[@"expect"] boolValue], @"%@", one[@"what"]);
    }
}

- (void)testWhatAFailedOpenComesToFollowsTheVectors
{
    NSDictionary<NSString *, NSString *> *domains = @{
        @"RLMErrorDomain" : RLMErrorDomain,
        @"RLMUnknownSystemErrorDomain" : RLMUnknownSystemErrorDomain,
        @"NSPOSIXErrorDomain" : NSPOSIXErrorDomain,
    };
    NSArray<NSDictionary *> *cases = self.vectors[@"realmErrors"];
    XCTAssertGreaterThan(cases.count, 0u);
    for (NSDictionary *one in cases) {
        NSString *domain = domains[one[@"domain"]] ?: one[@"domain"];
        NSString *message = one[@"message"];
        NSError *error = [NSError errorWithDomain:domain
                                             code:[one[@"code"] integerValue]
                                         userInfo:message.length > 0 ? @{NSLocalizedDescriptionKey : message} : nil];
        XCTAssertEqualObjects(OCTKeepTestsFailureName([OCTKeepHistory failureOfError:error]), one[@"expect"], @"%@",
                              one[@"what"]);
    }
    XCTAssertEqual([OCTKeepHistory failureOfError:nil], OCTKeepHistoryFailureUnopenable);
}

- (void)testTheMarginAndTheTriesAreTheOnesOfTheVectors
{
    XCTAssertEqual(kOCTKeepHistorySpaceMargin, [self.vectors[@"spaceMarginBytes"] unsignedLongLongValue]);
    XCTAssertEqual(kOCTKeepHistoryMaxUnfinishedAttempts, [self.vectors[@"maxUnfinishedAttempts"] integerValue]);
    XCTAssertEqualObjects((@[kOCTKeepHistoryKindKept, kOCTKeepHistoryKindRestored, kOCTKeepHistoryKindFallback]),
                          self.vectors[@"kinds"]);
}

- (void)testATryOfABuildIsCountedBesideTheCopyUntilItEnds
{
    NSString *copy = [self pathOf:@"database.kept-20270101T102030Z"];
    XCTAssertTrue([OCTKeepHistory beginAttemptForCopyAtPath:copy build:kKeepTestsBuild]);
    XCTAssertTrue([OCTKeepHistory beginAttemptForCopyAtPath:copy build:kKeepTestsBuild]);
    XCTAssertFalse([OCTKeepHistory beginAttemptForCopyAtPath:copy build:kKeepTestsBuild],
                   @"a third try of a build whose two tries did not end");
    XCTAssertTrue([OCTKeepHistory beginAttemptForCopyAtPath:copy build:kKeepTestsNextBuild], @"another build tries");

    [OCTKeepHistory endAttemptForCopyAtPath:copy];
    XCTAssertTrue([OCTKeepHistory beginAttemptForCopyAtPath:copy build:kKeepTestsNextBuild]);
    XCTAssertTrue([OCTKeepHistory beginAttemptForCopyAtPath:copy build:kKeepTestsNextBuild]);
    [OCTKeepHistory endAttemptForCopyAtPath:copy];
    XCTAssertEqualObjects(self.entries, @[], @"the count of the tries stayed once they ended");
}

- (void)testTheKeyOfADatabaseStaysWhileAnyCopyOfItsHistoryIsBesideIt
{
    NSArray<NSString *> *copies = @[
        @"database.corrupt",
        @"database.kept-20270101T102030Z",
        @"database.restored-20270101T102030Z",
        @"database.fallback-20270101T102030Z-2",
        @"database.restoring",
        @"database.precompact",
    ];
    for (NSString *name in copies) {
        NSString *path = [self pathOf:name];
        [OCTKeepTestsBytes(0x11, 16) writeToFile:path atomically:YES];
        XCTAssertTrue([OCTKeepHistory folderHoldsHistoryOfDatabaseAtPath:self.livePath], @"%@", name);
        [[NSFileManager defaultManager] removeItemAtPath:path error:nil];
    }
    for (NSString *name in @[@"database.lock", @"database.note", @"database.encryptionkey", @"save.tox",
                             @"other.kept-20270101T102030Z"]) {
        [OCTKeepTestsBytes(0x11, 16) writeToFile:[self pathOf:name] atomically:YES];
    }
    XCTAssertFalse([OCTKeepHistory folderHoldsHistoryOfDatabaseAtPath:self.livePath]);
}

#pragma mark - A database the app does not open now

/**
 * The mark check_store_schema.py records for this build (kOCTKeepsNewerDatabase = 1 beside kCurrentSchemeVersion)
 * stands for what the build does: a database a newer version wrote stops the start with its own error, before and in
 * the open, and not a byte or a name of the folder changes. A mark without that behind it fails here.
 */
- (void)testTheMarkOfThisBuildIsWhatItDoesWithADatabaseANewerVersionWrote
{
    NSString *path = [OCTKeepTestsRepository() stringByAppendingPathComponent:
                      @"khandaq-ios/local_pod_repo/objcTox/Classes/Private/Manager/Database/OCTRealmManager.m"];
    NSString *source = [NSString stringWithContentsOfFile:path encoding:NSUTF8StringEncoding error:nil];
    XCTAssertNotNil(source);
    NSRegularExpression *mark = [NSRegularExpression
                                 regularExpressionWithPattern:@"\\bkOCTKeepsNewerDatabase\\s*=\\s*(\\d+)\\s*;"
                                                      options:0
                                                        error:nil];
    NSArray<NSTextCheckingResult *> *marks =
        source ? [mark matchesInString:source options:0 range:NSMakeRange(0, source.length)] : @[];
    XCTAssertEqual(marks.count, 1u, @"the mark is set once");
    if (marks.count == 1) {
        XCTAssertEqualObjects([source substringWithRange:[marks.firstObject rangeAtIndex:1]], @"1");
    }
    XCTAssertTrue([OCTRealmManager keepsNewerDatabase]);

    const uint64_t newer = [OCTRealmManager currentSchemaVersion] + 1;
    [self writeDatabaseAtPath:self.livePath schema:newer settings:@"mine" rows:^(RLMRealm *realm) {
        OCTKeepTestsText(realm, @"m1", OCTKeepTestsChat(realm, @"chat-1", nil), nil, @"Salam", 100, nil);
    }];
    NSString *digest = OCTKeepTestsDigest(self.livePath);
    NSArray<NSString *> *entries = self.entries;

    NSError *error = nil;
    XCTAssertFalse([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error]);
    XCTAssertEqualObjects(error.domain, kOCTManagerErrorDomain);
    XCTAssertEqual(error.code, OCTManagerInitErrorDatabaseNewerThanApp);

    error = nil;
    @autoreleasepool {
        OCTRealmManager *manager = [[OCTRealmManager alloc] initWithDatabaseFileURL:self.liveURL encryptionKey:nil error:&error];
        XCTAssertNil(manager, @"the realm manager opened a database a newer version wrote");
        [manager.realm invalidate];
    }
    XCTAssertEqualObjects(error.domain, kOCTManagerErrorDomain);
    XCTAssertEqual(error.code, OCTManagerInitErrorDatabaseNewerThanApp);

    XCTAssertEqualObjects(OCTKeepTestsDigest(self.livePath), digest, @"the database a newer version wrote was changed");
    XCTAssertEqualObjects(self.entries, entries, @"the folder of the profile was changed");
    NSError *readError = nil;
    XCTAssertEqual([RLMRealm schemaVersionAtURL:self.liveURL encryptionKey:nil error:&readError], newer);
}

- (void)testADatabaseThatCannotBeReachedNowIsLeftAsItIs
{
    [self writeDatabaseAtPath:self.livePath schema:[OCTRealmManager currentSchemaVersion] settings:@"mine" rows:^(RLMRealm *realm) {
        OCTKeepTestsText(realm, @"m1", OCTKeepTestsChat(realm, @"chat-1", nil), nil, @"Salam", 100, nil);
    }];
    NSString *digest = OCTKeepTestsDigest(self.livePath);
    NSArray<NSString *> *entries = self.entries;
    XCTAssertEqual(chmod(self.livePath.fileSystemRepresentation, 0), 0);
    XCTSkipIf(access(self.livePath.fileSystemRepresentation, R_OK) == 0, @"this user reads a file without permissions");

    NSError *error = nil;
    XCTAssertFalse([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error]);
    XCTAssertEqualObjects(error.domain, kOCTManagerErrorDomain);
    XCTAssertEqual(error.code, OCTManagerInitErrorDatabaseUnavailable);
    XCTAssertNotNil(error.userInfo[NSUnderlyingErrorKey], @"the error of the open is not under it");

    error = nil;
    @autoreleasepool {
        OCTRealmManager *manager = [[OCTRealmManager alloc] initWithDatabaseFileURL:self.liveURL encryptionKey:nil error:&error];
        XCTAssertNil(manager);
        [manager.realm invalidate];
    }
    XCTAssertEqual(error.code, OCTManagerInitErrorDatabaseUnavailable);

    XCTAssertEqual(chmod(self.livePath.fileSystemRepresentation, 0644), 0);
    XCTAssertEqualObjects(OCTKeepTestsDigest(self.livePath), digest);
    XCTAssertEqualObjects(self.entries, entries);
}

/// A file that never opens goes aside under a name of its own, beside a copy kept before, which stays as it was; the
/// empty database made in its place names it, and the chat list has a notice to give. The next start tries the copies
/// again and leaves no file of its tries.
- (void)testAFileThatNeverOpensIsKeptAsideBesideTheCopiesBeforeIt
{
    NSString *earlier = [self pathOf:@"database.kept-20261231T000000Z"];
    [OCTKeepTestsBytes(0xCD, 8192) writeToFile:earlier atomically:YES];
    [OCTKeepTestsBytes(0xAB, 8192) writeToFile:self.livePath atomically:YES];
    NSString *liveDigest = OCTKeepTestsDigest(self.livePath);
    NSString *earlierDigest = OCTKeepTestsDigest(earlier);

    NSError *error = nil;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);
    NSString *fallbackOf = nil;
    NSString *notice = nil;
    @autoreleasepool {
        OCTRealmManager *manager = [[OCTRealmManager alloc] initWithDatabaseFileURL:self.liveURL encryptionKey:nil error:&error];
        XCTAssertNotNil(manager, @"%@", error);
        fallbackOf = [manager ngcValueForKey:kOCTKeepHistoryFallbackKey];
        notice = [manager ngcValueForKey:kOCTKeepHistoryNoticeKey];
        [manager.realm invalidate];
    }

    NSArray<NSString *> *kept = [self copiesOfKind:kOCTKeepHistoryKindKept];
    XCTAssertEqual(kept.count, 2u, @"%@", self.entries);
    NSString *keptNow = [kept filteredArrayUsingPredicate:[NSPredicate predicateWithFormat:@"SELF != %@",
                                                           earlier.lastPathComponent]].firstObject;
    XCTAssertNotNil(keptNow);
    if (! keptNow) {
        return;
    }
    XCTAssertEqualObjects(OCTKeepTestsDigest([self pathOf:keptNow]), liveDigest, @"what was kept is not the file that did not open");
    XCTAssertEqualObjects(OCTKeepTestsDigest(earlier), earlierDigest, @"the copy kept before was changed");
    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:[self pathOf:@"database.corrupt"]]);
    XCTAssertEqualObjects(fallbackOf, keptNow);
    XCTAssertEqualObjects(notice, kOCTKeepHistoryNoticeKept);

    NSArray<NSString *> *entries = self.entries;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);
    XCTAssertEqualObjects(self.entries, entries, @"the tries of copies that do not open left files");
    XCTAssertEqualObjects(OCTKeepTestsDigest([self pathOf:keptNow]), liveDigest);
    XCTAssertEqualObjects(OCTKeepTestsDigest(earlier), earlierDigest);
}

#pragma mark - A copy taken back

/**
 * The report of 01.01: an earlier build moved the database aside (.corrupt) and made an empty one, which the person
 * wrote in since. The next start takes the copy back in place of the database made for it, with what that database
 * held: the contact and the chat made again from the save are the ones of the copy, the settings of the copy stay,
 * the copy itself stays beside it byte for byte, and so does the database it replaced. The start after finds nothing
 * to take back.
 */
- (void)testTheHistoryAnEarlierBuildMovedAsideTakesThePlaceOfTheDatabaseMadeForIt
{
    const uint64_t today = [OCTRealmManager currentSchemaVersion];
    NSString *legacy = [self pathOf:@"database.corrupt"];
    [self writeDatabaseAtPath:legacy schema:today settings:@"copy-settings" rows:^(RLMRealm *realm) {
        OCTFriend *friend = OCTKeepTestsFriend(realm, @"friend-1", kKeepTestsContactKey);
        OCTChat *chat = OCTKeepTestsChat(realm, @"chat-1", friend);
        OCTKeepTestsText(realm, @"m1", chat, friend.uniqueIdentifier, @"Salam", 100, @"AA01");
        OCTKeepTestsText(realm, @"m2", chat, nil, @"Wa alaikum salam", 200, @"AA02");
        OCTKeepTestsText(realm, @"m3", chat, friend.uniqueIdentifier, @"See you", 300, nil);
    }];
    [self writeDatabaseAtPath:self.livePath schema:today settings:nil rows:^(RLMRealm *realm) {
        OCTFriend *friend = OCTKeepTestsFriend(realm, @"friend-9", kKeepTestsContactKey.lowercaseString);
        OCTChat *chat = OCTKeepTestsChat(realm, @"chat-9", friend);
        OCTKeepTestsText(realm, @"n1", chat, friend.uniqueIdentifier, @"Are you there?", 400, @"AA04");
    }];
    NSString *legacyDigest = OCTKeepTestsDigest(legacy);

    NSError *error = nil;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);

    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"chat-1" : @[@"m1", @"m2", @"m3", @"n1"]}));
    XCTAssertEqualObjects([self friendsAtPath:self.livePath], @[@"friend-1"]);
    XCTAssertEqualObjects([self chatsAtPath:self.livePath], @[@"chat-1"]);
    XCTAssertEqualObjects([self settingsAtPath:self.livePath], @"copy-settings", @"the settings of the database made in place of the copy won");
    XCTAssertEqualObjects([self valueForKey:kOCTKeepHistoryNoticeKey atPath:self.livePath], kOCTKeepHistoryNoticeRestored);
    XCTAssertNil([self valueForKey:kOCTKeepHistoryFallbackKey atPath:self.livePath]);
    XCTAssertEqualObjects([self lastMessageOfChat:@"chat-1" atPath:self.livePath], @"n1");

    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:legacy]);
    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:[self pathOf:@"database.restoring"]]);
    XCTAssertEqualObjects([self copiesOfKind:kOCTKeepHistoryKindKept], @[]);
    NSArray<NSString *> *restored = [self copiesOfKind:kOCTKeepHistoryKindRestored];
    XCTAssertEqual(restored.count, 1u, @"%@", self.entries);
    if (restored.count == 1) {
        XCTAssertEqualObjects(OCTKeepTestsDigest([self pathOf:restored.firstObject]), legacyDigest,
                              @"the copy taken back was changed");
    }
    NSArray<NSString *> *fallback = [self copiesOfKind:kOCTKeepHistoryKindFallback];
    XCTAssertEqual(fallback.count, 1u, @"%@", self.entries);
    if (fallback.count == 1) {
        XCTAssertEqualObjects([self messagesAtPath:[self pathOf:fallback.firstObject]], (@{@"chat-9" : @[@"n1"]}));
    }

    NSArray<NSString *> *entries = self.entries;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);
    XCTAssertEqualObjects(self.entries, entries, @"the start after took something back again");
    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"chat-1" : @[@"m1", @"m2", @"m3", @"n1"]}));
}

/**
 * A copy goes into a database that holds a history of its own (docs/KEEP-HISTORY.md, D6): a message of the copy that
 * the database holds goes no second time, by its key, by the hash of a message whatever its case, by the id of a
 * file in the same chat, or, without hashes, by its chat, author, kind, words and second. Anything else goes in, a
 * visible twin before a lost message: the same words a second apart, the same hash in another chat. A group only the
 * copy knows comes as left, with its history.
 */
- (void)testACopyGoesIntoADatabaseOfItsOwnWithoutItsTwins
{
    const uint64_t today = [OCTRealmManager currentSchemaVersion];
    [self writeDatabaseAtPath:self.livePath schema:today settings:@"live-settings" rows:^(RLMRealm *realm) {
        OCTFriend *friend = OCTKeepTestsFriend(realm, @"friend-1", kKeepTestsContactKey);
        OCTChat *chat = OCTKeepTestsChat(realm, @"chat-1", friend);
        OCTKeepTestsText(realm, @"x1", chat, friend.uniqueIdentifier, @"Hello", 1000.25, @"AB12");
        OCTKeepTestsFile(realm, @"x2", chat, @"F00D", 1100);
        OCTKeepTestsText(realm, @"x3", chat, nil, @"Same second", 1200.9, nil);
        OCTKeepTestsText(realm, @"x4", chat, nil, @"Kept twice", 1300, nil);
        OCTKeepTestsText(realm, @"shared-1", chat, nil, @"Shared key", 1400, nil);
    }];
    NSString *candidate = [self pathOf:@"database.kept-20270101T102030Z"];
    [self writeDatabaseAtPath:candidate schema:today settings:@"copy-settings" rows:^(RLMRealm *realm) {
        OCTFriend *friend = OCTKeepTestsFriend(realm, @"friend-7", kKeepTestsContactKey.lowercaseString);
        OCTChat *chat = OCTKeepTestsChat(realm, @"chat-7", friend);
        OCTKeepTestsText(realm, @"m1", chat, friend.uniqueIdentifier, @"Hello", 1000.25, @"ab12");
        OCTKeepTestsFile(realm, @"m2", chat, @"f00d", 1100.5);
        OCTKeepTestsText(realm, @"m3", chat, nil, @"Same second", 1200.1, nil);
        OCTKeepTestsText(realm, @"m4", chat, nil, @"Kept twice", 1301, nil);
        OCTKeepTestsText(realm, @"shared-1", chat, nil, @"Shared key again", 1400, nil);
        OCTKeepTestsText(realm, @"m6", chat, friend.uniqueIdentifier, @"Only in the copy", 1500, nil);
        OCTChat *group = OCTKeepTestsGroup(realm, @"group-7", @"C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7", 3);
        OCTKeepTestsText(realm, @"m7", group, nil, @"Hello", 1000.25, @"ab12");
    }];
    NSString *candidateDigest = OCTKeepTestsDigest(candidate);

    NSError *error = nil;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);

    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{
        @"chat-1" : @[@"m4", @"m6", @"shared-1", @"x1", @"x2", @"x3", @"x4"],
        @"group-7" : @[@"m7"],
    }));
    XCTAssertEqualObjects([self friendsAtPath:self.livePath], @[@"friend-1"]);
    XCTAssertEqualObjects([self chatsAtPath:self.livePath], (@[@"chat-1", @"group-7"]));
    XCTAssertEqualObjects([self textOfMessage:@"shared-1" atPath:self.livePath], @"Shared key", @"the database's own row was replaced");
    XCTAssertEqualObjects([self senderOfMessage:@"m6" atPath:self.livePath], @"friend-1", @"the author of a message of the copy is not the contact");
    XCTAssertEqualObjects([self settingsAtPath:self.livePath], @"live-settings");
    XCTAssertEqualObjects([self groupNumberOfChat:@"group-7" atPath:self.livePath], @(-1));
    XCTAssertEqualObjects([self valueForKey:@"kqgroupleft:group-7" atPath:self.livePath], @"1");
    XCTAssertEqualObjects([self valueForKey:kOCTKeepHistoryNoticeKey atPath:self.livePath], kOCTKeepHistoryNoticeRestored);
    XCTAssertEqualObjects([self lastMessageOfChat:@"chat-1" atPath:self.livePath], @"m6");

    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:candidate]);
    NSArray<NSString *> *restored = [self copiesOfKind:kOCTKeepHistoryKindRestored];
    XCTAssertEqual(restored.count, 1u, @"%@", self.entries);
    if (restored.count == 1) {
        XCTAssertEqualObjects(OCTKeepTestsDigest([self pathOf:restored.firstObject]), candidateDigest);
    }
    XCTAssertEqualObjects([self copiesOfKind:kOCTKeepHistoryKindFallback], @[], @"a merge replaced the database");
}

/**
 * A row from a push in the copy an earlier build moved aside, whose text came over Tox into the database made in place
 * of the copy (task 57, the same hash in another case): one row stays, the text as it came with every field of its
 * own, in the chat and from the contact of the copy; the row from the push and its words go.
 */
- (void)testATextTakesThePlaceOfItsRowFromAPushInTheCopyTakenBack
{
    const uint64_t today = [OCTRealmManager currentSchemaVersion];
    NSString *legacy = [self pathOf:@"database.corrupt"];
    [self writeDatabaseAtPath:legacy schema:today settings:@"copy-settings" rows:^(RLMRealm *realm) {
        OCTFriend *friend = OCTKeepTestsFriend(realm, @"friend-1", kKeepTestsContactKey);
        OCTChat *chat = OCTKeepTestsChat(realm, @"chat-1", friend);
        OCTKeepTestsText(realm, @"m1", chat, friend.uniqueIdentifier, @"Salam", 100, @"AA01");
        OCTKeepTestsRowFromPush(realm, @"p1", chat, friend.uniqueIdentifier, @"AA09");
    }];
    [self writeDatabaseAtPath:self.livePath schema:today settings:nil rows:^(RLMRealm *realm) {
        OCTFriend *friend = OCTKeepTestsFriend(realm, @"friend-9", kKeepTestsContactKey.lowercaseString);
        OCTChat *chat = OCTKeepTestsChat(realm, @"chat-9", friend);
        OCTKeepTestsTextThatCame(realm, @"r1", chat, friend.uniqueIdentifier, @"aa09");
    }];
    NSMutableDictionary<NSString *, id> *expected = [[self fieldsOfMessage:@"r1" atPath:self.livePath] mutableCopy];
    XCTAssertEqualObjects(expected[@"text.pushRow"], @(OCTPushRowStateNone));
    expected[@"chatUniqueIdentifier"] = @"chat-1";
    expected[@"senderUniqueIdentifier"] = @"friend-1";

    NSError *error = nil;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);

    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"chat-1" : @[@"m1", @"r1"]}));
    XCTAssertEqualObjects([self fieldsOfMessage:@"r1" atPath:self.livePath], expected, @"the text is not the one that came");
    XCTAssertEqualObjects([self rowsFromPushAtPath:self.livePath], @[]);
    XCTAssertEqualObjects([self keysOfClass:[OCTMessageText class] atPath:self.livePath], (@[@"m1-text", @"r1-text"]),
                          @"the words of the row from the push stayed");
    XCTAssertEqualObjects([self lastMessageOfChat:@"chat-1" atPath:self.livePath], @"r1");
    XCTAssertEqual([self copiesOfKind:kOCTKeepHistoryKindRestored].count, 1u, @"%@", self.entries);
}

/**
 * A row from a push in a copy kept aside that goes into a database of its own, which holds the text it stood for
 * (task 57, the same hash in another case): the text stays as it is, every field of it, and the row from the push
 * stays out.
 */
- (void)testARowFromAPushOfACopyStaysOutOfADatabaseThatHoldsItsText
{
    const uint64_t today = [OCTRealmManager currentSchemaVersion];
    [self writeDatabaseAtPath:self.livePath schema:today settings:@"live-settings" rows:^(RLMRealm *realm) {
        OCTFriend *friend = OCTKeepTestsFriend(realm, @"friend-1", kKeepTestsContactKey);
        OCTChat *chat = OCTKeepTestsChat(realm, @"chat-1", friend);
        OCTKeepTestsTextThatCame(realm, @"r1", chat, friend.uniqueIdentifier, @"AA09");
    }];
    NSString *candidate = [self pathOf:@"database.kept-20270101T102030Z"];
    [self writeDatabaseAtPath:candidate schema:today settings:@"copy-settings" rows:^(RLMRealm *realm) {
        OCTFriend *friend = OCTKeepTestsFriend(realm, @"friend-7", kKeepTestsContactKey.lowercaseString);
        OCTChat *chat = OCTKeepTestsChat(realm, @"chat-7", friend);
        OCTKeepTestsRowFromPush(realm, @"p1", chat, friend.uniqueIdentifier, @"aa09");
    }];
    NSDictionary<NSString *, id> *expected = [self fieldsOfMessage:@"r1" atPath:self.livePath];

    NSError *error = nil;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);

    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"chat-1" : @[@"r1"]}));
    XCTAssertEqualObjects([self fieldsOfMessage:@"r1" atPath:self.livePath], expected, @"the text is not the one that came");
    XCTAssertEqualObjects([self rowsFromPushAtPath:self.livePath], @[]);
    XCTAssertEqualObjects([self keysOfClass:[OCTMessageText class] atPath:self.livePath], @[@"r1-text"]);
    XCTAssertEqualObjects([self lastMessageOfChat:@"chat-1" atPath:self.livePath], @"r1");
    XCTAssertEqual([self copiesOfKind:kOCTKeepHistoryKindRestored].count, 1u, @"%@", self.entries);
}

/// Without room for a clone of the copy and the margin the start leaves the copy, counting no try; with room a later
/// start takes it back.
- (void)testACopyWaitsForRoomWithoutATryCounted
{
    NSString *candidate = [self writeLiveAndCandidate];
    __block unsigned long long room = 0;
    [OCTKeepHistory setFreeBytesReaderForTesting:^unsigned long long (NSString *folder) {
        return room;
    }];

    NSError *error = nil;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);
    XCTAssertTrue([[NSFileManager defaultManager] fileExistsAtPath:candidate]);
    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:[candidate stringByAppendingString:@".attempts"]],
                   @"a try was counted without room");
    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"chat-1" : @[@"x1"]}));

    room = 64ull * 1024 * 1024 * 1024;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);
    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:candidate]);
    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"chat-1" : @[@"m1", @"x1"]}));
}

/// Two tries of a build that did not end (the app ended in them) leave the copy to a later build, which takes it back.
- (void)testACopyWhoseTriesDidNotEndWaitsForTheNextBuild
{
    NSString *candidate = [self writeLiveAndCandidate];
    XCTAssertTrue([OCTKeepHistory beginAttemptForCopyAtPath:candidate build:kKeepTestsBuild]);
    XCTAssertTrue([OCTKeepHistory beginAttemptForCopyAtPath:candidate build:kKeepTestsBuild]);

    NSError *error = nil;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);
    XCTAssertTrue([[NSFileManager defaultManager] fileExistsAtPath:candidate]);
    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"chat-1" : @[@"x1"]}));

    [OCTKeepHistory setBuildForTesting:kKeepTestsNextBuild];
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);
    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:candidate]);
    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:[candidate stringByAppendingString:@".attempts"]]);
    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"chat-1" : @[@"m1", @"x1"]}));
}

/// A copy a newer version wrote stays for a build that knows its schema; the database and the copy stay as they were.
- (void)testACopyANewerVersionWroteStaysAsItIs
{
    const uint64_t today = [OCTRealmManager currentSchemaVersion];
    [self writeDatabaseAtPath:self.livePath schema:today settings:@"live-settings" rows:^(RLMRealm *realm) {
        OCTKeepTestsText(realm, @"x1", OCTKeepTestsChat(realm, @"chat-1", nil), nil, @"Here", 100, nil);
    }];
    NSString *candidate = [self pathOf:@"database.kept-20270101T102030Z"];
    [self writeDatabaseAtPath:candidate schema:today + 1 settings:@"copy-settings" rows:^(RLMRealm *realm) {
        OCTKeepTestsText(realm, @"m1", OCTKeepTestsChat(realm, @"chat-1", nil), nil, @"There", 50, nil);
    }];
    NSString *candidateDigest = OCTKeepTestsDigest(candidate);

    NSError *error = nil;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);
    XCTAssertEqualObjects(OCTKeepTestsDigest(candidate), candidateDigest);
    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:[candidate stringByAppendingString:@".attempts"]]);
    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:[self pathOf:@"database.restoring"]]);
    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"chat-1" : @[@"x1"]}));
    NSError *readError = nil;
    XCTAssertEqual([RLMRealm schemaVersionAtURL:[NSURL fileURLWithPath:candidate] encryptionKey:nil error:&readError], today + 1);
}

/// While the database is open elsewhere the start leaves the copy, counting no try; the next start takes it back.
- (void)testACopyWaitsWhileTheDatabaseIsOpenElsewhere
{
    NSString *candidate = [self writeLiveAndCandidate];
    NSError *error = nil;
    @autoreleasepool {
        RLMRealm *elsewhere = [RLMRealm realmWithConfiguration:[OCTRealmManager configurationWithFileURL:self.liveURL encryptionKey:nil]
                                                         error:&error];
        XCTAssertNotNil(elsewhere, @"%@", error);
        XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);
        XCTAssertTrue([[NSFileManager defaultManager] fileExistsAtPath:candidate]);
        XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:[candidate stringByAppendingString:@".attempts"]]);
        [elsewhere invalidate];
    }
    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"chat-1" : @[@"x1"]}));

    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);
    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:candidate]);
    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"chat-1" : @[@"m1", @"x1"]}));
}

/// Group chats after a copy took the place of the database made for it: each group the save still has keeps the number
/// the database made for it gave it, whatever the copy says; a group only the copy knows has no number and is left,
/// with its history, until the save brings it back.
- (void)testTheGroupsOfACopyThatTookThePlaceOfTheDatabaseKeepTheirNumbersOfNow
{
    const uint64_t today = [OCTRealmManager currentSchemaVersion];
    NSString *kept = [self pathOf:@"database.kept-20270101T102030Z"];
    NSString *both = @"B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0";
    [self writeDatabaseAtPath:kept schema:today settings:@"copy-settings" rows:^(RLMRealm *realm) {
        OCTChat *study = OCTKeepTestsGroup(realm, @"group-1", both, 3);
        OCTKeepTestsText(realm, @"g1", study, nil, @"Lesson at five", 100, @"CC01");
        OCTChat *gone = OCTKeepTestsGroup(realm, @"group-2", @"D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0D0", 4);
        OCTKeepTestsText(realm, @"g2", gone, nil, @"Old circle", 150, @"CC02");
    }];
    [self writeDatabaseAtPath:self.livePath schema:today settings:nil rows:^(RLMRealm *realm) {
        OCTChat *study = OCTKeepTestsGroup(realm, @"group-9", both.lowercaseString, 0);
        OCTKeepTestsText(realm, @"g9", study, nil, @"Lesson moved to six", 200, @"CC09");
        OCTKeepTestsValueRow(realm, kOCTKeepHistoryFallbackKey, kept.lastPathComponent);
    }];

    NSError *error = nil;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);

    XCTAssertEqualObjects([self chatsAtPath:self.livePath], (@[@"group-1", @"group-2"]));
    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"group-1" : @[@"g1", @"g9"], @"group-2" : @[@"g2"]}));
    XCTAssertEqualObjects([self groupNumberOfChat:@"group-1" atPath:self.livePath], @0);
    XCTAssertEqualObjects([self groupNumberOfChat:@"group-2" atPath:self.livePath], @(-1));
    XCTAssertNil([self valueForKey:@"kqgroupleft:group-1" atPath:self.livePath]);
    XCTAssertEqualObjects([self valueForKey:@"kqgroupleft:group-2" atPath:self.livePath], @"1");
    XCTAssertEqual([self copiesOfKind:kOCTKeepHistoryKindFallback].count, 1u, @"%@", self.entries);
}

#pragma mark - A compaction whose file stayed beside the database

/**
 * A compaction that ended left the file as it was beside the database (its link not removed), and the database was
 * written to after it. The start puts the file as it was back, as a compaction does, and keeps the database it replaces
 * aside: that copy takes its place again, with nothing of either lost.
 */
- (void)testTheDatabaseAFileOfACompactionReplacesIsKeptAndTakesItsPlaceAgain
{
    const uint64_t today = [OCTRealmManager currentSchemaVersion];
    [self writeDatabaseAtPath:self.livePath schema:today settings:@"mine" rows:^(RLMRealm *realm) {
        OCTChat *chat = OCTKeepTestsChat(realm, @"chat-1", nil);
        OCTKeepTestsText(realm, @"a1", chat, nil, @"Before", 100, nil);
        OCTKeepTestsText(realm, @"a2", chat, nil, @"Before too", 200, nil);
    }];
    NSString *original = [self pathOf:@"database.precompact"];
    XCTAssertEqual(link(self.livePath.fileSystemRepresentation, original.fileSystemRepresentation), 0);
    NSString *later = [self.root stringByAppendingPathComponent:@"later"];
    [self writeDatabaseAtPath:later schema:today settings:@"mine" rows:^(RLMRealm *realm) {
        OCTChat *chat = OCTKeepTestsChat(realm, @"chat-1", nil);
        OCTKeepTestsText(realm, @"a1", chat, nil, @"Before", 100, nil);
        OCTKeepTestsText(realm, @"a2", chat, nil, @"Before too", 200, nil);
        OCTKeepTestsText(realm, @"a3", chat, nil, @"After", 300, nil);
    }];
    [self removeSideFilesOf:later];
    XCTAssertEqual(rename(later.fileSystemRepresentation, self.livePath.fileSystemRepresentation), 0);
    NSString *laterDigest = OCTKeepTestsDigest(self.livePath);

    NSError *error = nil;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);

    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:original]);
    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"chat-1" : @[@"a1", @"a2", @"a3"]}));
    NSArray<NSString *> *restored = [self copiesOfKind:kOCTKeepHistoryKindRestored];
    XCTAssertEqual(restored.count, 1u, @"%@", self.entries);
    if (restored.count == 1) {
        XCTAssertEqualObjects(OCTKeepTestsDigest([self pathOf:restored.firstObject]), laterDigest);
    }
    XCTAssertEqual([self copiesOfKind:kOCTKeepHistoryKindFallback].count, 1u, @"a merge, not the copy in its place");
    XCTAssertEqualObjects([self copiesOfKind:kOCTKeepHistoryKindKept], @[]);
}

/// The file of a compaction that did not end, which no open reads, is kept aside too as the file as it was goes back;
/// each start tries it again, leaving no file of its tries.
- (void)testTheFileOfACompactionThatDidNotEndIsKeptAndTriedAgain
{
    const uint64_t today = [OCTRealmManager currentSchemaVersion];
    [self writeDatabaseAtPath:self.livePath schema:today settings:@"mine" rows:^(RLMRealm *realm) {
        OCTChat *chat = OCTKeepTestsChat(realm, @"chat-1", nil);
        OCTKeepTestsText(realm, @"a1", chat, nil, @"Before", 100, nil);
        OCTKeepTestsText(realm, @"a2", chat, nil, @"Before too", 200, nil);
    }];
    NSString *original = [self pathOf:@"database.precompact"];
    XCTAssertEqual(link(self.livePath.fileSystemRepresentation, original.fileSystemRepresentation), 0);
    NSString *broken = [self pathOf:@"broken"];
    [OCTKeepTestsBytes(0x5A, 8192) writeToFile:broken atomically:YES];
    XCTAssertEqual(rename(broken.fileSystemRepresentation, self.livePath.fileSystemRepresentation), 0);
    [@"1" writeToFile:[self pathOf:@"database.compacting"] atomically:YES encoding:NSUTF8StringEncoding error:nil];
    NSString *brokenDigest = OCTKeepTestsDigest(self.livePath);

    NSError *error = nil;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);
    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:original]);
    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"chat-1" : @[@"a1", @"a2"]}));
    NSArray<NSString *> *kept = [self copiesOfKind:kOCTKeepHistoryKindKept];
    XCTAssertEqual(kept.count, 1u, @"%@", self.entries);
    if (kept.count != 1) {
        return;
    }
    XCTAssertEqualObjects(OCTKeepTestsDigest([self pathOf:kept.firstObject]), brokenDigest);
    XCTAssertEqualObjects([self valueForKey:kOCTKeepHistoryFallbackKey atPath:self.livePath], kept.firstObject);

    NSArray<NSString *> *entries = self.entries;
    XCTAssertTrue([OCTKeepHistory prepareDatabaseAtURL:self.liveURL encryptionKey:nil error:&error], @"%@", error);
    XCTAssertEqualObjects(self.entries, entries, @"the tries of a copy that does not open left files");
    XCTAssertEqualObjects(OCTKeepTestsDigest([self pathOf:kept.firstObject]), brokenDigest);
    XCTAssertEqualObjects([self messagesAtPath:self.livePath], (@{@"chat-1" : @[@"a1", @"a2"]}));
}

#pragma mark - The notice of the chat list

- (void)testTheChatListIsToldOnce
{
    [self writeDatabaseAtPath:self.livePath schema:[OCTRealmManager currentSchemaVersion] settings:nil rows:^(RLMRealm *realm) {
        OCTKeepTestsValueRow(realm, kOCTKeepHistoryNoticeKey, kOCTKeepHistoryNoticeRestored);
    }];
    @autoreleasepool {
        NSError *error = nil;
        OCTKeepTestsDataSource *dataSource = [OCTKeepTestsDataSource new];
        dataSource.realmManager = [[OCTRealmManager alloc] initWithDatabaseFileURL:self.liveURL encryptionKey:nil error:&error];
        XCTAssertNotNil(dataSource.realmManager, @"%@", error);
        OCTSubmanagerObjectsImpl *objects = [OCTSubmanagerObjectsImpl new];
        objects.dataSource = dataSource;

        XCTAssertEqualObjects([objects takeKeepNotice], kOCTKeepHistoryNoticeRestored);
        XCTAssertNil([objects takeKeepNotice], @"the notice was given twice");
        XCTAssertNil([dataSource.realmManager ngcValueForKey:kOCTKeepHistoryNoticeKey]);
        [dataSource.realmManager.realm invalidate];
    }
}

#pragma mark - Helpers

- (NSURL *)liveURL
{
    return [NSURL fileURLWithPath:self.livePath];
}

- (NSString *)pathOf:(NSString *)name
{
    return [self.root stringByAppendingPathComponent:name];
}

- (NSArray<NSString *> *)entries
{
    return [[[NSFileManager defaultManager] contentsOfDirectoryAtPath:self.root error:nil]
            sortedArrayUsingSelector:@selector(compare:)];
}

/// The copies of `kind` beside the database, no side file of theirs.
- (NSArray<NSString *> *)copiesOfKind:(NSString *)kind
{
    NSString *pattern = [NSString stringWithFormat:@"^database\\.%@-\\d{8}T\\d{6}Z(-\\d+)?$", kind];
    NSRegularExpression *expression = [NSRegularExpression regularExpressionWithPattern:pattern options:0 error:nil];
    NSMutableArray<NSString *> *copies = [NSMutableArray new];
    for (NSString *entry in self.entries) {
        if ([expression firstMatchInString:entry options:0 range:NSMakeRange(0, entry.length)]) {
            [copies addObject:entry];
        }
    }
    return copies;
}

- (void)removeSideFilesOf:(NSString *)path
{
    for (NSString *suffix in @[@".lock", @".note", @".management"]) {
        [[NSFileManager defaultManager] removeItemAtPath:[path stringByAppendingString:suffix] error:nil];
    }
}

/// Writes a profile's database at `path`: today's classes at `schema`, its settings row holding `settings`, and what
/// `rows` adds; then closes it.
- (void)writeDatabaseAtPath:(NSString *)path
                     schema:(uint64_t)schema
                   settings:(NSString *)settings
                       rows:(void (^)(RLMRealm *realm))rows
{
    @autoreleasepool {
        RLMRealmConfiguration *configuration = [OCTRealmManager configurationWithFileURL:[NSURL fileURLWithPath:path]
                                                                           encryptionKey:nil];
        configuration.schemaVersion = schema;
        NSError *error = nil;
        RLMRealm *realm = [RLMRealm realmWithConfiguration:configuration error:&error];
        XCTAssertNotNil(realm, @"%@", error);
        [realm transactionWithBlock:^{
            OCTSettingsStorageObject *storage = [OCTSettingsStorageObject new];
            storage.uniqueIdentifier = kKeepTestsSettingsKey;
            storage.genericSettingsData = [settings dataUsingEncoding:NSUTF8StringEncoding];
            [realm addObject:storage];
            if (rows) {
                rows(realm);
            }
        }];
        [realm invalidate];
    }
}

/// A database with one text, x1 in chat-1, and a copy kept aside with another, m1 in the same chat.
- (NSString *)writeLiveAndCandidate
{
    const uint64_t today = [OCTRealmManager currentSchemaVersion];
    [self writeDatabaseAtPath:self.livePath schema:today settings:@"live-settings" rows:^(RLMRealm *realm) {
        OCTKeepTestsText(realm, @"x1", OCTKeepTestsChat(realm, @"chat-1", nil), nil, @"Here", 200, nil);
    }];
    NSString *candidate = [self pathOf:@"database.kept-20270101T102030Z"];
    [self writeDatabaseAtPath:candidate schema:today settings:@"copy-settings" rows:^(RLMRealm *realm) {
        OCTKeepTestsText(realm, @"m1", OCTKeepTestsChat(realm, @"chat-1", nil), nil, @"There", 100, nil);
    }];
    return candidate;
}

/// What `block` reads from the database at `path`, opened as the realm manager opens it, then closed.
- (id)readDatabaseAtPath:(NSString *)path block:(id (^)(RLMRealm *realm))block
{
    id result = nil;
    @autoreleasepool {
        NSError *error = nil;
        RLMRealmConfiguration *configuration = [OCTRealmManager configurationWithFileURL:[NSURL fileURLWithPath:path]
                                                                           encryptionKey:nil];
        RLMRealm *realm = [RLMRealm realmWithConfiguration:configuration error:&error];
        XCTAssertNotNil(realm, @"%@ did not open: %@", path.lastPathComponent, error);
        if (realm) {
            result = block(realm);
            [realm invalidate];
        }
    }
    return result;
}

/// The keys of the messages of the database at `path` by their chat, each list sorted.
- (NSDictionary<NSString *, NSArray<NSString *> *> *)messagesAtPath:(NSString *)path
{
    return [self readDatabaseAtPath:path block:^id (RLMRealm *realm) {
        NSMutableDictionary<NSString *, NSMutableArray<NSString *> *> *byChat = [NSMutableDictionary new];
        for (OCTMessageAbstract *message in [OCTMessageAbstract allObjectsInRealm:realm]) {
            NSString *chat = [message.chatUniqueIdentifier copy] ?: @"";
            if (! byChat[chat]) {
                byChat[chat] = [NSMutableArray new];
            }
            [byChat[chat] addObject:[message.uniqueIdentifier copy]];
        }
        NSMutableDictionary<NSString *, NSArray<NSString *> *> *sorted = [NSMutableDictionary new];
        for (NSString *chat in byChat) {
            sorted[chat] = [byChat[chat] sortedArrayUsingSelector:@selector(compare:)];
        }
        return sorted;
    }];
}

- (NSArray<NSString *> *)keysOfClass:(Class)class atPath:(NSString *)path
{
    return [self readDatabaseAtPath:path block:^id (RLMRealm *realm) {
        NSMutableArray<NSString *> *keys = [NSMutableArray new];
        for (OCTObject *object in [class allObjectsInRealm:realm]) {
            [keys addObject:[object.uniqueIdentifier copy]];
        }
        return [keys sortedArrayUsingSelector:@selector(compare:)];
    }];
}

- (NSArray<NSString *> *)friendsAtPath:(NSString *)path
{
    return [self keysOfClass:[OCTFriend class] atPath:path];
}

- (NSArray<NSString *> *)chatsAtPath:(NSString *)path
{
    return [self keysOfClass:[OCTChat class] atPath:path];
}

- (NSString *)valueForKey:(NSString *)key atPath:(NSString *)path
{
    return [self readDatabaseAtPath:path block:^id (RLMRealm *realm) {
        return [[OCTNgcKeyValue objectInRealm:realm forPrimaryKey:key].value copy];
    }];
}

- (NSString *)settingsAtPath:(NSString *)path
{
    return [self readDatabaseAtPath:path block:^id (RLMRealm *realm) {
        NSData *data = [OCTSettingsStorageObject objectInRealm:realm forPrimaryKey:kKeepTestsSettingsKey].genericSettingsData;
        return data ? [[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding] : nil;
    }];
}

- (NSNumber *)groupNumberOfChat:(NSString *)uid atPath:(NSString *)path
{
    return [self readDatabaseAtPath:path block:^id (RLMRealm *realm) {
        OCTChat *chat = [OCTChat objectInRealm:realm forPrimaryKey:uid];
        return chat ? @(chat.groupNumber) : nil;
    }];
}

- (NSString *)lastMessageOfChat:(NSString *)uid atPath:(NSString *)path
{
    return [self readDatabaseAtPath:path block:^id (RLMRealm *realm) {
        return [[OCTChat objectInRealm:realm forPrimaryKey:uid].lastMessage.uniqueIdentifier copy];
    }];
}

- (NSString *)textOfMessage:(NSString *)uid atPath:(NSString *)path
{
    return [self readDatabaseAtPath:path block:^id (RLMRealm *realm) {
        return [[OCTMessageAbstract objectInRealm:realm forPrimaryKey:uid].messageText.text copy];
    }];
}

- (NSString *)senderOfMessage:(NSString *)uid atPath:(NSString *)path
{
    return [self readDatabaseAtPath:path block:^id (RLMRealm *realm) {
        return [[OCTMessageAbstract objectInRealm:realm forPrimaryKey:uid].senderUniqueIdentifier copy];
    }];
}

/// Every field of the message `uid` of the database at `path` and of its text (under "text."), by name, no link; nil
/// when the database holds no such message.
- (NSDictionary<NSString *, id> *)fieldsOfMessage:(NSString *)uid atPath:(NSString *)path
{
    return [self readDatabaseAtPath:path block:^id (RLMRealm *realm) {
        OCTMessageAbstract *message = [OCTMessageAbstract objectInRealm:realm forPrimaryKey:uid];
        if (! message) {
            return nil;
        }
        NSMutableDictionary<NSString *, id> *fields = [NSMutableDictionary new];
        [self addFieldsOf:message prefix:@"" to:fields];
        if (message.messageText) {
            [self addFieldsOf:message.messageText prefix:@"text." to:fields];
        }
        return fields;
    }];
}

- (void)addFieldsOf:(RLMObject *)object prefix:(NSString *)prefix to:(NSMutableDictionary<NSString *, id> *)fields
{
    for (RLMProperty *property in object.objectSchema.properties) {
        if (property.type == RLMPropertyTypeObject || property.type == RLMPropertyTypeLinkingObjects || property.collection) {
            continue;
        }
        id value = [object valueForKey:property.name];
        fields[[prefix stringByAppendingString:property.name]] = value ? [value copy] : [NSNull null];
    }
}

/// The keys of the rows from a push of the database at `path` (task 57), sorted.
- (NSArray<NSString *> *)rowsFromPushAtPath:(NSString *)path
{
    return [self readDatabaseAtPath:path block:^id (RLMRealm *realm) {
        NSMutableArray<NSString *> *keys = [NSMutableArray new];
        for (OCTMessageAbstract *message in [OCTMessageAbstract allObjectsInRealm:realm]) {
            if (message.messageText && message.messageText.pushRow != OCTPushRowStateNone) {
                [keys addObject:[message.uniqueIdentifier copy]];
            }
        }
        return [keys sortedArrayUsingSelector:@selector(compare:)];
    }];
}

@end
