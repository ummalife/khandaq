// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <XCTest/XCTest.h>
#import <OCMock/OCMock.h>
#import <Realm/Realm.h>

#import "OCTRealmManager.h"
#import "OCTChat.h"
#import "OCTFriend.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageFile.h"
#import "OCTMessageText.h"
#import "OCTNgcGroupFileTransfer.h"
#import "OCTNgcGroupHistSync.h"
#import "OCTSubmanagerGroupsImpl.h"
#import "OCTSubmanagerDataSource.h"
#import "OCTFileStorageProtocol.h"
#import "OCTTox.h"
#import "OCTTox+Private.h"

@interface OCTRealmManager (GroupRealmTests)

@property (strong, nonatomic) RLMRealm *realm;

@end

@interface OCTSubmanagerGroupsImpl (GroupRealmTests)

- (void)setupFileTransferIfNeeded;
- (void)setupHistSyncIfNeeded;
- (void)setupHskAnnounceIfNeeded;
- (void)schedulePendingGroupMessagesFlushForChatUniqueIdentifier:(NSString *)chatUniqueIdentifier;
- (BOOL)prepareChatForGroupActivity:(OCTChat *)chat peerName:(NSString *)peerName error:(NSError **)error;
- (nullable NSString *)sentGroupFilePathForGroupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex;

@end

@interface OCTNgcGroupFileTransfer (GroupRealmTests)

- (NSMutableDictionary<NSString *, id> *)assemblies;
- (NSMutableDictionary<NSString *, NSNumber *> *)completedAssemblyKeys;
- (void)nackTickForAssembly:(id)assembly assemblyKey:(NSString *)assemblyKey;

@end

static const uint32_t kGroupRealmTestsGroupNumber = 4;
static const uint32_t kGroupRealmTestsPeerId = 2;
static NSString *const kGroupRealmTestsChatIdHex = @"3C5E9A0B7D214F6A8B0C1D2E3F405162738495A6B7C8D9E0F1021324354657A8";
static NSString *const kGroupRealmTestsPeerKeyHex = @"9F8E7D6C5B4A39281706F5E4D3C2B1A0918273645546372819A0B1C2D3E4F506";
static NSString *const kGroupRealmTestsSelfKeyHex = @"1A2B3C4D5E6F708192A3B4C5D6E7F8091A2B3C4D5E6F708192A3B4C5D6E7F809";

/**
 * KHANDAQ (0.2.56): group behaviour against a real Realm, opened on the main thread as the app opens it, so
 * the Realm belongs to that thread exactly as it does in the app.
 *
 * Every incoming group file crashed the app from 0.2.52 on: the file transfer parses incoming packets on its
 * own queue, and it called the directory block there, which looks the group's chat up in the Realm ("Realm
 * accessed from incorrect thread"); the complete block, which stores the file's row, ran there too.
 */
@interface OCTGroupRealmTests : XCTestCase

@property (copy, nonatomic) NSString *root;
@property (strong, nonatomic) OCTRealmManager *realmManager;

@end

@implementation OCTGroupRealmTests

- (void)setUp
{
    [super setUp];

    self.root = [NSTemporaryDirectory() stringByAppendingPathComponent:[[NSUUID UUID] UUIDString]];
    [[NSFileManager defaultManager] createDirectoryAtPath:self.root withIntermediateDirectories:YES attributes:nil error:nil];

    NSURL *databaseURL = [NSURL fileURLWithPath:[self.root stringByAppendingPathComponent:@"database.realm"]];
    self.realmManager = [[OCTRealmManager alloc] initWithDatabaseFileURL:databaseURL encryptionKey:nil];
}

- (void)tearDown
{
    self.realmManager = nil;
    [[NSFileManager defaultManager] removeItemAtPath:self.root error:nil];

    [super tearDown];
}

#pragma mark - An incoming group file

- (void)testAGroupFileInOnePacketTouchesTheRealmOnlyOnTheMainThread
{
    OCTChat *chat = [self groupChat];
    NSDictionary *rig = [self realmBackedTransfer];
    NSData *payload = [self generatedBytesOfLength:5000];
    NSData *msgId = [self generatedBytesOfLength:32];

    [rig[@"transfer"] handleIncomingPacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                                   peerId:kGroupRealmTestsPeerId
                                         peerPublicKeyHex:kGroupRealmTestsPeerKeyHex
                                                     data:[self singlePacketWithMsgId:msgId fileName:@"note.bin" payload:payload]];

    [self assertTransferRig:rig completesOneFileWithPayload:payload msgId:msgId inChat:chat];
}

- (void)testAGroupFileInChunksTouchesTheRealmOnlyOnTheMainThread
{
    OCTChat *chat = [self groupChat];
    NSDictionary *rig = [self realmBackedTransfer];
    NSData *payload = [self generatedBytesOfLength:2500];
    NSData *msgId = [self generatedBytesOfLength:32];
    OCTNgcGroupFileTransfer *transfer = rig[@"transfer"];
    const uint32_t chunkPayload = 1000;

    NSMutableArray<NSData *> *packets = [NSMutableArray new];
    [packets addObject:[self beginPacketWithMsgId:msgId fileName:@"clip.bin" size:payload.length chunkPayload:chunkPayload]];

    for (uint32_t index = 0; index * chunkPayload < payload.length; index++) {
        NSUInteger length = MIN((NSUInteger)chunkPayload, payload.length - index * chunkPayload);
        [packets addObject:[self chunkPacketWithMsgId:msgId
                                                index:index
                                              payload:[payload subdataWithRange:NSMakeRange(index * chunkPayload, length)]]];
    }

    for (NSData *packet in packets) {
        [transfer handleIncomingPacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                               peerId:kGroupRealmTestsPeerId
                                     peerPublicKeyHex:kGroupRealmTestsPeerKeyHex
                                                 data:packet];
    }

    [self assertTransferRig:rig completesOneFileWithPayload:payload msgId:msgId inChat:chat];
    XCTAssertEqualObjects(rig[@"begins"], @[@"clip.bin"], @"the BEGIN did not reach the chat");
}

// The blocks the app really gives the transfer, on a real Realm: a file from a peer becomes a ready row of its
// chat. Before the fix this test crashes the test process, as the app crashed.
- (void)testAGroupFileFromAPeerBecomesAReadyRowOfItsChat
{
    OCTChat *chat = [self groupChat];
    NSString *downloads = [self.root stringByAppendingPathComponent:@"Downloads"];

    id dataSource = OCMProtocolMock(@protocol(OCTSubmanagerDataSource));
    id tox = OCMClassMock([OCTTox class]);
    id fileStorage = OCMProtocolMock(@protocol(OCTFileStorageProtocol));
    OCMStub([dataSource managerGetTox]).andReturn(tox);
    OCMStub([dataSource managerGetRealmManager]).andReturn(self.realmManager);
    OCMStub([dataSource managerGetFileStorage]).andReturn(fileStorage);
    OCMStub([fileStorage pathForDownloadedFilesDirectory]).andReturn(downloads);

    OCTSubmanagerGroupsImpl *submanager = [OCTSubmanagerGroupsImpl new];
    submanager.dataSource = dataSource;
    [submanager setupFileTransferIfNeeded];
    OCTNgcGroupFileTransfer *transfer = [submanager valueForKey:@"fileTransfer"];
    XCTAssertNotNil(transfer);

    NSData *payload = [self generatedBytesOfLength:3000];
    NSData *msgId = [self generatedBytesOfLength:32];

    [transfer handleIncomingPacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                           peerId:kGroupRealmTestsPeerId
                                 peerPublicKeyHex:kGroupRealmTestsPeerKeyHex
                                             data:[self singlePacketWithMsgId:msgId fileName:@"photo.jpg" payload:payload]];

    __block OCTMessageAbstract *row = nil;
    [self waitUntil:^BOOL {
        row = [self fileRowWithMsgId:msgId inChat:chat];
        return row.messageFile.fileType == OCTMessageFileTypeReady;
    }];

    XCTAssertEqual(row.messageFile.fileType, OCTMessageFileTypeReady, @"the file did not become a ready row");
    XCTAssertEqual(row.messageFile.fileSize, (OCTToxFileSize)payload.length);
    XCTAssertEqualObjects([NSData dataWithContentsOfFile:row.messageFile.filePath], payload);
    XCTAssertTrue([row.messageFile.filePath hasPrefix:downloads], @"%@", row.messageFile.filePath);
    XCTAssertEqualObjects(row.messageFile.groupSenderPubkey, kGroupRealmTestsPeerKeyHex.lowercaseString);

    // Every mock lives until here: the submanager holds its data source weakly.
    NSArray *mocks = @[dataSource, tox, fileStorage];
    XCTAssertEqual(mocks.count, 3u);
}

// KHANDAQ (0.2.57, SPEC-community item 6): Khandaq Community deletes the bytes of a file that waited, to make room,
// and keeps its message, which then says the file went. A second file of the same name took the free path: the old
// message showed the new file as its own, with Accept again, and the cleanup took the two for one file.
- (void)testAGroupFileNeverTakesThePathOfAMessageWhoseFileWent
{
    OCTChat *chat = [self groupChat];
    NSString *downloads = [self.root stringByAppendingPathComponent:@"Downloads"];

    id dataSource = OCMProtocolMock(@protocol(OCTSubmanagerDataSource));
    id tox = OCMClassMock([OCTTox class]);
    id fileStorage = OCMProtocolMock(@protocol(OCTFileStorageProtocol));
    OCMStub([dataSource managerGetTox]).andReturn(tox);
    OCMStub([dataSource managerGetRealmManager]).andReturn(self.realmManager);
    OCMStub([dataSource managerGetFileStorage]).andReturn(fileStorage);
    OCMStub([fileStorage pathForDownloadedFilesDirectory]).andReturn(downloads);

    OCTSubmanagerGroupsImpl *submanager = [OCTSubmanagerGroupsImpl new];
    submanager.dataSource = dataSource;
    [submanager setupFileTransferIfNeeded];
    OCTNgcGroupFileTransfer *transfer = [submanager valueForKey:@"fileTransfer"];
    NSString *folder = [downloads stringByAppendingPathComponent:[@"group/" stringByAppendingString:kGroupRealmTestsChatIdHex.lowercaseString]];
    XCTAssertEqualObjects([submanager groupFilesDirectoryForChatIdHex:kGroupRealmTestsChatIdHex], folder,
                          @"the folder is known from the chat id alone");

    NSData *firstId = [self generatedBytesOfLength:32];
    [transfer handleIncomingPacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                           peerId:kGroupRealmTestsPeerId
                                 peerPublicKeyHex:kGroupRealmTestsPeerKeyHex
                                             data:[self singlePacketWithMsgId:firstId fileName:@"photo.jpg" payload:[self generatedBytesOfLength:3000]]];
    __block OCTMessageAbstract *first = nil;
    [self waitUntil:^BOOL {
        first = [self fileRowWithMsgId:firstId inChat:chat];
        return first.messageFile.fileType == OCTMessageFileTypeReady;
    }];
    NSString *firstPath = first.messageFile.filePath;
    XCTAssertEqualObjects(firstPath.lastPathComponent, @"photo.jpg");

    // Its bytes go to make room; its message stays.
    XCTAssertTrue([[NSFileManager defaultManager] removeItemAtPath:firstPath error:nil]);

    NSData *secondId = [self generatedBytesOfLength:32];
    NSData *second = [self generatedBytesOfLength:2000];
    [transfer handleIncomingPacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                           peerId:kGroupRealmTestsPeerId
                                 peerPublicKeyHex:kGroupRealmTestsPeerKeyHex
                                             data:[self singlePacketWithMsgId:secondId fileName:@"photo.jpg" payload:second]];
    NSData *hiddenId = [self generatedBytesOfLength:32];
    [transfer handleIncomingPacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                           peerId:kGroupRealmTestsPeerId
                                 peerPublicKeyHex:kGroupRealmTestsPeerKeyHex
                                             data:[self singlePacketWithMsgId:hiddenId fileName:@".profile" payload:[self generatedBytesOfLength:100]]];
    __block OCTMessageAbstract *next = nil;
    __block OCTMessageAbstract *hidden = nil;
    [self waitUntil:^BOOL {
        next = [self fileRowWithMsgId:secondId inChat:chat];
        hidden = [self fileRowWithMsgId:hiddenId inChat:chat];
        return next.messageFile.fileType == OCTMessageFileTypeReady && hidden.messageFile.fileType == OCTMessageFileTypeReady;
    }];

    XCTAssertEqualObjects(next.messageFile.filePath.lastPathComponent, @"photo 2.jpg");
    XCTAssertEqualObjects([NSData dataWithContentsOfFile:next.messageFile.filePath], second);
    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:first.messageFile.filePath], @"the first message got bytes again");
    XCTAssertEqualObjects(hidden.messageFile.filePath.lastPathComponent, @"_profile", @"a file of a group is never hidden");

    NSArray *mocks = @[dataSource, tox, fileStorage];
    XCTAssertEqual(mocks.count, 3u);
}

// KHANDAQ (0.2.57): seen live, a member's app away for 45 s in the middle of a 40 MB file. The group took two
// minutes to come back; a minute after the return the transfer dropped the file and its partial bytes, and the
// card said "41.9 MB left" until the next start of the app. It ends now as that start ends it.
// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): its sender is in the group. A member's file whose sender is not in
// the group waits for them with its part, and is not dropped after a minute of silence.
- (void)testAGroupFileDroppedBeforeItIsCompleteEndsItsRowStopped
{
    OCTChat *chat = [self groupChat];
    NSString *downloads = [self.root stringByAppendingPathComponent:@"Downloads"];

    id dataSource = OCMProtocolMock(@protocol(OCTSubmanagerDataSource));
    id tox = OCMClassMock([OCTTox class]);
    id fileStorage = OCMProtocolMock(@protocol(OCTFileStorageProtocol));
    OCMStub([dataSource managerGetTox]).andReturn(tox);
    OCMStub([dataSource managerGetRealmManager]).andReturn(self.realmManager);
    OCMStub([dataSource managerGetFileStorage]).andReturn(fileStorage);
    OCMStub([fileStorage pathForDownloadedFilesDirectory]).andReturn(downloads);
    // Its sender is a member: the tox queue runs what it is given, toxcore knows the sender's key in the group and has
    // confirmed them, one of the list of its members with this device (peer 1), and of their numbers alone.
    OCMStub([tox performSyncBlockOnToxQueue:[OCMArg invokeBlock]]);
    [OCMStub([tox groupPeerIdForPublicKeyHex:kGroupRealmTestsPeerKeyHex
                                 groupNumber:kGroupRealmTestsGroupNumber
                                       error:[OCMArg anyObjectRef]]).andReturn((uint32_t)kGroupRealmTestsPeerId)
        ignoringNonObjectArgs];
    OCMStub([tox groupPeersForGroupNumber:kGroupRealmTestsGroupNumber error:[OCMArg anyObjectRef]])
        .andReturn((@[@{@"peerId": @1}, @{@"peerId": @(kGroupRealmTestsPeerId)}]));
    OCMStub([tox groupPeerIdsForGroupNumber:kGroupRealmTestsGroupNumber error:[OCMArg anyObjectRef]])
        .andReturn((@[@1, @(kGroupRealmTestsPeerId)]));

    OCTSubmanagerGroupsImpl *submanager = [OCTSubmanagerGroupsImpl new];
    submanager.dataSource = dataSource;
    [submanager setupFileTransferIfNeeded];
    OCTNgcGroupFileTransfer *transfer = [submanager valueForKey:@"fileTransfer"];
    XCTAssertNotNil(transfer);

    NSData *payload = [self generatedBytesOfLength:3000];
    NSData *msgId = [self generatedBytesOfLength:32];
    const uint32_t chunkPayload = 1000;

    // The BEGIN and the first chunk come; the rest never does.
    [transfer handleIncomingPacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                           peerId:kGroupRealmTestsPeerId
                                 peerPublicKeyHex:kGroupRealmTestsPeerKeyHex
                                             data:[self beginPacketWithMsgId:msgId fileName:@"clip.mp4" size:payload.length chunkPayload:chunkPayload]];
    [transfer handleIncomingPacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                           peerId:kGroupRealmTestsPeerId
                                 peerPublicKeyHex:kGroupRealmTestsPeerKeyHex
                                             data:[self chunkPacketWithMsgId:msgId
                                                                       index:0
                                                                     payload:[payload subdataWithRange:NSMakeRange(0, chunkPayload)]]];

    __block NSString *assemblyKey = nil;
    __block id assembly = nil;
    [self waitUntil:^BOOL {
        NSMutableDictionary *assemblies = transfer.assemblies;
        @synchronized (assemblies) {
            assemblyKey = assemblies.allKeys.firstObject;
            assembly = assemblyKey ? assemblies[assemblyKey] : nil;
        }
        return [[assembly valueForKey:@"receivedCount"] intValue] == 1 && [self fileRowWithMsgId:msgId inChat:chat] != nil;
    }];

    OCTMessageAbstract *row = [self fileRowWithMsgId:msgId inChat:chat];
    XCTAssertEqual(row.messageFile.fileType, OCTMessageFileTypeLoading, @"the BEGIN made no loading row");
    NSString *partialPath = [assembly valueForKey:@"partialPath"];
    NSString *outPath = [assembly valueForKey:@"outPath"];
    XCTAssertTrue([[NSFileManager defaultManager] fileExistsAtPath:partialPath]);
    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:outPath], @"bytes sit under the name before the last one");

    // A round that sees the chunk, then the silent rounds in a row that drop the file.
    for (int round = 0; round < 26; round++) {
        [transfer nackTickForAssembly:assembly assemblyKey:assemblyKey];
    }

    @synchronized (transfer.assemblies) {
        XCTAssertNil(transfer.assemblies[assemblyKey], @"the file was not dropped");
    }

    [self waitUntil:^BOOL {
        return [self fileRowWithMsgId:msgId inChat:chat].messageFile.fileType == OCTMessageFileTypeCanceled;
    }];

    row = [self fileRowWithMsgId:msgId inChat:chat];
    XCTAssertEqual(row.messageFile.fileType, OCTMessageFileTypeCanceled, @"the card of a dropped file still says it is coming");
    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:partialPath]);
    XCTAssertFalse([[NSFileManager defaultManager] fileExistsAtPath:outPath]);

    // Every mock lives until here: the submanager holds its data source weakly.
    NSArray *mocks = @[dataSource, tox, fileStorage];
    XCTAssertEqual(mocks.count, 3u);
}

// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): toxcore lists a member it timed out again at once, unconfirmed,
// while it tries to reach them (the saved members of a group this device is left alone in, the announces of a public
// one). Such a sender is not in the group: their file waits for them past the silent rounds that end one whose sender
// is there, and asks nothing; once toxcore confirms them it asks at once. It took them for there and was given up
// 63 s after the last packet of its sender came, toxcore having dropped them after 58.
- (void)testAGroupFileWhoseSenderToxcoreListsUnconfirmedWaitsForThem
{
    OCTChat *chat = [self groupChat];
    NSMutableDictionary *view = [@{@"listed": @YES, @"confirmed": @NO} mutableCopy];
    NSArray *rig = [self submanagerWithSenderView:view];
    OCTSubmanagerGroupsImpl *submanager = rig.firstObject;
    OCTNgcGroupFileTransfer *transfer = [submanager valueForKey:@"fileTransfer"];
    NSData *msgId = [self generatedBytesOfLength:32];
    NSString *assemblyKey = nil;
    id assembly = [self assemblyOfFirstChunkOfFileWithMsgId:msgId submanager:submanager chat:chat key:&assemblyKey];
    XCTAssertNotNil(assembly);
    const NSInteger sentBefore = [self packetsSentInView:view];

    // A round that sees the chunk, then more silent rounds in a row than drop a file whose sender is there.
    for (int round = 0; round < 26; round++) {
        [transfer nackTickForAssembly:assembly assemblyKey:assemblyKey];
    }

    @synchronized (transfer.assemblies) {
        XCTAssertEqual(transfer.assemblies[assemblyKey], assembly,
                       @"a file whose sender toxcore has not confirmed was dropped");
    }
    [self waitUntil:^BOOL {
        return [self rowWaitsForItsSender:[self fileRowWithMsgId:msgId inChat:chat]];
    }];
    OCTMessageAbstract *row = [self fileRowWithMsgId:msgId inChat:chat];
    XCTAssertTrue([self rowWaitsForItsSender:row], @"its row does not wait for the connection");
    XCTAssertEqual(row.messageFile.fileType, OCTMessageFileTypeLoading);
    XCTAssertEqual([self packetsSentInView:view], sentBefore, @"a file that waits for its sender asked for chunks");

    // toxcore confirms them: the next round asks at once, and the mark goes.
    @synchronized (view) {
        view[@"confirmed"] = @YES;
    }
    [transfer nackTickForAssembly:assembly assemblyKey:assemblyKey];

    XCTAssertGreaterThan([self packetsSentInView:view], sentBefore,
                         @"the file asked nothing once its sender was confirmed");
    [self waitUntil:^BOOL {
        return ! [self rowWaitsForItsSender:[self fileRowWithMsgId:msgId inChat:chat]];
    }];
    row = [self fileRowWithMsgId:msgId inChat:chat];
    XCTAssertFalse([self rowWaitsForItsSender:row], @"the row of a file whose sender is back still waits");
    XCTAssertEqual(row.messageFile.fileType, OCTMessageFileTypeLoading);

    XCTAssertEqual(rig.count, 4u);
}

// KHANDAQ (MED-16): a file that waits for its sender, who left the group, takes no listing of them toxcore has not
// confirmed for their return: it asks nothing and its row keeps waiting, until toxcore confirms them. Each such listing
// ended the wait, its rounds counting silence again.
- (void)testAGroupFileThatWaitsTakesAnUnconfirmedSenderForAway
{
    OCTChat *chat = [self groupChat];
    NSMutableDictionary *view = [@{@"listed": @NO, @"confirmed": @NO} mutableCopy];
    NSArray *rig = [self submanagerWithSenderView:view];
    OCTSubmanagerGroupsImpl *submanager = rig.firstObject;
    OCTNgcGroupFileTransfer *transfer = [submanager valueForKey:@"fileTransfer"];
    NSData *msgId = [self generatedBytesOfLength:32];
    NSString *assemblyKey = nil;
    id assembly = [self assemblyOfFirstChunkOfFileWithMsgId:msgId submanager:submanager chat:chat key:&assemblyKey];
    XCTAssertNotNil(assembly);

    // A round that sees the chunk, then one that finds its sender gone: the wait starts.
    [transfer nackTickForAssembly:assembly assemblyKey:assemblyKey];
    [transfer nackTickForAssembly:assembly assemblyKey:assemblyKey];
    [self waitUntil:^BOOL {
        return [self rowWaitsForItsSender:[self fileRowWithMsgId:msgId inChat:chat]];
    }];
    XCTAssertTrue([self rowWaitsForItsSender:[self fileRowWithMsgId:msgId inChat:chat]], @"the row does not wait");
    const NSInteger sentBefore = [self packetsSentInView:view];

    // toxcore lists them again, unconfirmed, while it tries to reach them.
    @synchronized (view) {
        view[@"listed"] = @YES;
    }
    for (int round = 0; round < 26; round++) {
        [transfer nackTickForAssembly:assembly assemblyKey:assemblyKey];
    }
    [self drainMainQueue];

    @synchronized (transfer.assemblies) {
        XCTAssertEqual(transfer.assemblies[assemblyKey], assembly, @"the file was dropped");
    }
    XCTAssertTrue([self rowWaitsForItsSender:[self fileRowWithMsgId:msgId inChat:chat]],
                  @"an unconfirmed listing of its sender ended the wait");
    XCTAssertEqual([self packetsSentInView:view], sentBefore, @"the file asked an unconfirmed sender for chunks");

    @synchronized (view) {
        view[@"confirmed"] = @YES;
    }
    [transfer nackTickForAssembly:assembly assemblyKey:assemblyKey];

    XCTAssertGreaterThan([self packetsSentInView:view], sentBefore,
                         @"the file asked nothing once its sender was confirmed");
    [self waitUntil:^BOOL {
        return ! [self rowWaitsForItsSender:[self fileRowWithMsgId:msgId inChat:chat]];
    }];
    XCTAssertFalse([self rowWaitsForItsSender:[self fileRowWithMsgId:msgId inChat:chat]], @"the row still waits");

    XCTAssertEqual(rig.count, 4u);
}

// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5): a member's file
// of one packet can come as a file in chunks comes, as its BEGIN and its one chunk, as a file of ours that rule 7
// decides for goes. That BEGIN makes the file's row; while its chunk does not come, a silent round asks its sender for
// it, and once it comes the row is ready.
- (void)testAGroupFileOfOneChunkWhoseChunkDoesNotComeAsksForIt
{
    OCTChat *chat = [self groupChat];
    NSMutableDictionary *view = [@{@"listed": @YES, @"confirmed": @YES} mutableCopy];
    NSArray *rig = [self submanagerWithSenderView:view];
    OCTSubmanagerGroupsImpl *submanager = rig.firstObject;
    OCTNgcGroupFileTransfer *transfer = [submanager valueForKey:@"fileTransfer"];
    NSData *msgId = [self generatedBytesOfLength:32];
    NSArray<NSData *> *packets = [self packetsOfFile:[self generatedBytesOfLength:20000]
                                               named:@"note.m4a"
                                               msgId:msgId
                                        chunkPayload:37000 - 48];
    XCTAssertEqual(packets.count, 2u, @"a file of one packet is not its BEGIN and one chunk");

    [self deliverPackets:@[packets.firstObject] toSubmanager:submanager];
    __block NSString *assemblyKey = nil;
    __block id assembly = nil;
    [self waitUntil:^BOOL {
        NSMutableDictionary *assemblies = transfer.assemblies;
        @synchronized (assemblies) {
            assemblyKey = assemblies.allKeys.firstObject;
            assembly = assemblyKey ? assemblies[assemblyKey] : nil;
        }
        return assembly != nil && [self fileRowWithMsgId:msgId inChat:chat] != nil;
    }];
    XCTAssertNotNil(assembly, @"the BEGIN of one chunk was not taken");
    XCTAssertEqual([[assembly valueForKey:@"totalChunks"] intValue], 1);
    XCTAssertEqual([self fileRowWithMsgId:msgId inChat:chat].messageFile.fileType, OCTMessageFileTypeLoading,
                   @"the BEGIN made no loading row");
    const NSInteger sentBefore = [self packetsSentInView:view];

    // The first round sees nothing come: it may hear the BEGIN as a packet of its sender; the next is silent.
    for (int round = 0; round < 2 && [self packetsSentInView:view] == sentBefore; round++) {
        [transfer nackTickForAssembly:assembly assemblyKey:assemblyKey];
    }
    XCTAssertGreaterThan([self packetsSentInView:view], sentBefore, @"the file did not ask for its chunk");

    [self deliverPackets:@[packets.lastObject] toSubmanager:submanager];
    [self waitUntil:^BOOL {
        return [self fileRowWithMsgId:msgId inChat:chat].messageFile.fileType == OCTMessageFileTypeReady;
    }];
    XCTAssertEqual([self fileRowWithMsgId:msgId inChat:chat].messageFile.fileType, OCTMessageFileTypeReady,
                   @"the file did not come whole");

    XCTAssertEqual(rig.count, 4u);
}

// KHANDAQ (0.2.57): the msg-id hash is public in the group. A dropped file ends only the loading row of the peer
// that opened it: never our own file under the same hash, never another member's row, never a file that came.
- (void)testADroppedGroupFileEndsOnlyTheLoadingRowOfThePeerThatOpenedIt
{
    OCTChat *chat = [self groupChat];
    OCTRealmManager *realmManager = self.realmManager;
    NSString *otherKeyHex = [kGroupRealmTestsPeerKeyHex stringByReplacingOccurrencesOfString:@"9F8E" withString:@"0000"];

    OCTMessageAbstract *theirs = [self fileRowNamed:@"theirs.mp4" type:OCTMessageFileTypeLoading peerId:kGroupRealmTestsPeerId
                                               hash:@"a1" inChat:chat];
    [realmManager updateObject:theirs.messageFile withBlock:^(OCTMessageFile *file) {
        file.groupSenderPubkey = kGroupRealmTestsPeerKeyHex.lowercaseString;
    }];
    OCTMessageAbstract *ours = [self fileRowNamed:@"ours.mp4" type:OCTMessageFileTypeLoading peerId:0 hash:@"b2" inChat:chat];
    OCTMessageAbstract *came = [self fileRowNamed:@"came.mp4" type:OCTMessageFileTypeReady peerId:kGroupRealmTestsPeerId
                                             hash:@"c3" inChat:chat];

    XCTAssertFalse([realmManager markGroupIncomingFileInterruptedInChat:chat msgIdHash:[self hashFrom:@"b2"] senderPubkey:nil]);
    XCTAssertFalse([realmManager markGroupIncomingFileInterruptedInChat:chat msgIdHash:[self hashFrom:@"c3"] senderPubkey:nil]);
    XCTAssertFalse([realmManager markGroupIncomingFileInterruptedInChat:chat msgIdHash:[self hashFrom:@"a1"] senderPubkey:otherKeyHex]);
    XCTAssertEqual(theirs.messageFile.fileType, OCTMessageFileTypeLoading, @"another member's drop ended this file");

    XCTAssertTrue([realmManager markGroupIncomingFileInterruptedInChat:chat
                                                             msgIdHash:[self hashFrom:@"a1"].uppercaseString
                                                          senderPubkey:kGroupRealmTestsPeerKeyHex]);
    XCTAssertFalse([realmManager markGroupIncomingFileInterruptedInChat:chat msgIdHash:[self hashFrom:@"a1"] senderPubkey:nil],
                   @"a file ended twice");

    XCTAssertEqual(theirs.messageFile.fileType, OCTMessageFileTypeCanceled);
    XCTAssertEqual(ours.messageFile.fileType, OCTMessageFileTypeLoading, @"our own file was ended by a drop");
    XCTAssertEqual(came.messageFile.fileType, OCTMessageFileTypeReady, @"a file that came was ended by a drop");
}

// KHANDAQ (0.2.57): the transfer remembers the files it put together only while the app runs. A member that sends a
// file again after a restart has it put together once more, under a name of its own; its message was Ready already,
// so that copy stayed on disk with no message. It goes now, and the message keeps its file.
- (void)testAGroupFileThatComesAgainAfterARestartLeavesNoSecondCopy
{
    OCTChat *chat = [self groupChat];
    NSArray *mocks = [self groupFileMocksWithDownloads:[self.root stringByAppendingPathComponent:@"Downloads"]];
    NSData *payload = [self generatedBytesOfLength:2500];
    NSData *msgId = [self generatedBytesOfLength:32];
    NSArray<NSData *> *packets = [self packetsOfFile:payload named:@"clip.mp4" msgId:msgId chunkPayload:1000];

    OCTSubmanagerGroupsImpl *before = [self startedSubmanagerWithDataSource:mocks.firstObject];
    [self deliverPackets:packets toSubmanager:before];
    OCTMessageAbstract *row = [self fileRowWithMsgId:msgId inChat:chat];
    XCTAssertEqual(row.messageFile.fileType, OCTMessageFileTypeReady, @"the file did not come");
    NSString *keptPath = row.messageFile.filePath;
    NSString *folder = [keptPath stringByDeletingLastPathComponent];
    XCTAssertEqualObjects([self filesInDirectory:folder], @[@"clip.mp4"]);

    // The app starts again: the Realm and the files stay, and the new transfer knows of no file that came.
    OCTSubmanagerGroupsImpl *after = [self startedSubmanagerWithDataSource:mocks.firstObject];
    [self deliverPackets:packets toSubmanager:after];

    // KHANDAQ (inbox #106, task 14): the BEGIN of a file whose message is here whole opens no assembly, so the file is
    // not put together again (-[OCTSubmanagerGroupsImpl takesIncomingGroupFileWithGroupNumber:...]).
    OCTNgcGroupFileTransfer *transfer = [after valueForKey:@"fileTransfer"];
    @synchronized (transfer.assemblies) {
        XCTAssertEqual(transfer.completedAssemblyKeys.count, 0u, @"a file here whole was put together again");
    }
    XCTAssertEqualObjects([self filesInDirectory:folder], @[@"clip.mp4"], @"a second copy of the file stayed");
    XCTAssertEqual([self rowsOfChat:chat].count, 1u, @"a second message of the file appeared");
    XCTAssertEqual(row.messageFile.fileType, OCTMessageFileTypeReady);
    XCTAssertEqualObjects(row.messageFile.filePath, keptPath, @"the message took the second copy");
    XCTAssertEqualObjects([NSData dataWithContentsOfFile:keptPath], payload);

    // Every mock and both submanagers live until here: a submanager holds its data source weakly, and the blocks of
    // its transfer hold the submanager weakly.
    XCTAssertNotNil(before);
    XCTAssertEqual(mocks.count, 3u);
}

// KHANDAQ (0.2.57; inbox #106, task 14): the file of the message went (to make room), and the message stays here whole:
// the BEGIN of a file whose message is here whole opens no assembly, so the copy that comes again is not taken, and
// the message stays as it was. Whether such a message should take the copy is open (docs/PARITY.md, Not tested).
- (void)testAGroupFileThatComesAgainIsNotTakenWhileItsMessageStaysHereWhole
{
    OCTChat *chat = [self groupChat];
    NSArray *mocks = [self groupFileMocksWithDownloads:[self.root stringByAppendingPathComponent:@"Downloads"]];
    NSData *payload = [self generatedBytesOfLength:2500];
    NSData *msgId = [self generatedBytesOfLength:32];
    NSArray<NSData *> *packets = [self packetsOfFile:payload named:@"clip.mp4" msgId:msgId chunkPayload:1000];

    OCTSubmanagerGroupsImpl *before = [self startedSubmanagerWithDataSource:mocks.firstObject];
    [self deliverPackets:packets toSubmanager:before];
    OCTMessageAbstract *row = [self fileRowWithMsgId:msgId inChat:chat];
    XCTAssertEqual(row.messageFile.fileType, OCTMessageFileTypeReady, @"the file did not come");
    NSString *keptPath = row.messageFile.filePath;
    NSString *folder = [keptPath stringByDeletingLastPathComponent];
    XCTAssertTrue([[NSFileManager defaultManager] removeItemAtPath:keptPath error:nil]);

    OCTSubmanagerGroupsImpl *after = [self startedSubmanagerWithDataSource:mocks.firstObject];
    [self deliverPackets:packets toSubmanager:after];

    OCTNgcGroupFileTransfer *transfer = [after valueForKey:@"fileTransfer"];
    @synchronized (transfer.assemblies) {
        XCTAssertEqual(transfer.completedAssemblyKeys.count, 0u, @"the file of a message here whole was put together again");
    }
    NSArray<NSString *> *files = [self filesInDirectory:folder];
    XCTAssertEqual(files.count, 0u, @"%@", files);
    XCTAssertEqual([self rowsOfChat:chat].count, 1u, @"a second message of the file appeared");
    XCTAssertEqual(row.messageFile.fileType, OCTMessageFileTypeReady);
    XCTAssertEqualObjects(row.messageFile.filePath, keptPath);

    XCTAssertNotNil(before);
    XCTAssertNotNil(after);
    XCTAssertEqual(mocks.count, 3u);
}

// KHANDAQ (0.2.57, #170): a member serves a copy of a file this device sent. Our message of it is Ready from the
// upload on: the copy adds no message, and no second file stays.
- (void)testACopyOfOurOwnGroupFileThatComesBackAddsNothing
{
    OCTChat *chat = [self groupChat];
    NSArray *mocks = [self groupFileMocksWithDownloads:[self.root stringByAppendingPathComponent:@"Downloads"]];
    NSData *payload = [self generatedBytesOfLength:2500];
    NSData *msgId = [self generatedBytesOfLength:32];
    NSString *ourPath = [self.root stringByAppendingPathComponent:@"clip.mp4"];
    XCTAssertTrue([payload writeToFile:ourPath atomically:YES]);
    [self.realmManager addGroupMessageWithFileName:@"clip.mp4"
                                          fileSize:payload.length
                                          filePath:ourPath
                                          fileType:OCTMessageFileTypeReady
                                              chat:chat
                                            peerId:0
                                           fileUTI:nil
                                 groupMsgIdHashHex:[OCTTox binToHexString:(uint8_t *)msgId.bytes length:msgId.length]
                             groupTransferProgress:1.0f];

    OCTSubmanagerGroupsImpl *submanager = [self startedSubmanagerWithDataSource:mocks.firstObject];
    [self deliverPackets:[self packetsOfFile:payload named:@"clip.mp4" msgId:msgId chunkPayload:1000] toSubmanager:submanager];

    OCTNgcGroupFileTransfer *transfer = [submanager valueForKey:@"fileTransfer"];
    @synchronized (transfer.assemblies) {
        XCTAssertEqual(transfer.completedAssemblyKeys.count, 1u, @"the copy was not put together");
    }
    XCTAssertEqual([self rowsOfChat:chat].count, 1u, @"the copy added a message");
    XCTAssertEqualObjects([self filesInDirectory:[submanager groupFilesDirectoryForChatIdHex:kGroupRealmTestsChatIdHex]], @[],
                          @"a copy of our file stayed");
    XCTAssertEqualObjects([NSData dataWithContentsOfFile:ourPath], payload);

    XCTAssertEqual(mocks.count, 3u);
}

/** The data source of a submanager as the app's, on the Realm of the test, and the mocks it returns; first itself. */
- (NSArray *)groupFileMocksWithDownloads:(NSString *)downloads
{
    id dataSource = OCMProtocolMock(@protocol(OCTSubmanagerDataSource));
    id tox = OCMClassMock([OCTTox class]);
    id fileStorage = OCMProtocolMock(@protocol(OCTFileStorageProtocol));
    OCMStub([dataSource managerGetTox]).andReturn(tox);
    OCMStub([dataSource managerGetRealmManager]).andReturn(self.realmManager);
    OCMStub([dataSource managerGetFileStorage]).andReturn(fileStorage);
    OCMStub([fileStorage pathForDownloadedFilesDirectory]).andReturn(downloads);
    return @[dataSource, tox, fileStorage];
}

/** A submanager of groups set up as the app sets one up when it starts. */
- (OCTSubmanagerGroupsImpl *)startedSubmanagerWithDataSource:(id)dataSource
{
    OCTSubmanagerGroupsImpl *submanager = [OCTSubmanagerGroupsImpl new];
    submanager.dataSource = dataSource;
    [submanager setupFileTransferIfNeeded];
    XCTAssertNotNil([submanager valueForKey:@"fileTransfer"]);
    return submanager;
}

/**
 * KHANDAQ (MED-16): a submanager of groups as the app's, its toxcore seeing the sender of a member's file as `view`
 * says: their key listed in the group (view[@"listed"], groupPeerIdForPublicKeyHex), their peer confirmed
 * (view[@"confirmed"], the list of the members, groupPeersForGroupNumber, which has this device, peer 1, in it, and
 * their numbers alone, groupPeerIdsForGroupNumber);
 * view[@"sent"] counts the packets this device sends the group. Read and changed under its lock. The submanager
 * first, then the mocks.
 */
- (NSArray *)submanagerWithSenderView:(NSMutableDictionary *)view
{
    NSArray *mocks = [self groupFileMocksWithDownloads:[self.root stringByAppendingPathComponent:@"Downloads"]];
    id tox = mocks[1];
    OCMStub([tox performSyncBlockOnToxQueue:[OCMArg invokeBlock]]);
    [[[[tox stub] ignoringNonObjectArgs] andDo:^(NSInvocation *invocation) {
        __unsafe_unretained NSString *key = nil;
        [invocation getArgument:&key atIndex:2];
        BOOL listed = NO;
        @synchronized (view) {
            listed = [view[@"listed"] boolValue];
        }
        uint32_t peerId = (listed && [key caseInsensitiveCompare:kGroupRealmTestsPeerKeyHex] == NSOrderedSame)
            ? kGroupRealmTestsPeerId : 0;
        [invocation setReturnValue:&peerId];
    }] groupPeerIdForPublicKeyHex:[OCMArg any] groupNumber:0 error:[OCMArg anyObjectRef]];
    NSArray *alone = @[@{@"peerId": @1}];
    NSArray *withSender = @[@{@"peerId": @1}, @{@"peerId": @(kGroupRealmTestsPeerId)}];
    NSArray *aloneIds = @[@1];
    NSArray *withSenderIds = @[@1, @(kGroupRealmTestsPeerId)];
    [[[[tox stub] ignoringNonObjectArgs] andDo:^(NSInvocation *invocation) {
        BOOL confirmed = NO;
        @synchronized (view) {
            confirmed = [view[@"confirmed"] boolValue];
        }
        // Both lists live as long as the stub: the invocation does not hold what it returns.
        __unsafe_unretained NSArray *peers = confirmed ? withSender : alone;
        [invocation setReturnValue:&peers];
    }] groupPeersForGroupNumber:0 error:[OCMArg anyObjectRef]];
    [[[[tox stub] ignoringNonObjectArgs] andDo:^(NSInvocation *invocation) {
        BOOL confirmed = NO;
        @synchronized (view) {
            confirmed = [view[@"confirmed"] boolValue];
        }
        __unsafe_unretained NSArray *peerIds = confirmed ? withSenderIds : aloneIds;
        [invocation setReturnValue:&peerIds];
    }] groupPeerIdsForGroupNumber:0 error:[OCMArg anyObjectRef]];
    [[[[tox stub] ignoringNonObjectArgs] andDo:^(NSInvocation *invocation) {
        @synchronized (view) {
            view[@"sent"] = @([view[@"sent"] integerValue] + 1);
        }
        BOOL sent = YES;
        [invocation setReturnValue:&sent];
    }] groupSendCustomPacket:[OCMArg any] groupNumber:0 lossless:NO error:[OCMArg anyObjectRef]];

    OCTSubmanagerGroupsImpl *submanager = [self startedSubmanagerWithDataSource:mocks.firstObject];
    return [@[submanager] arrayByAddingObjectsFromArray:mocks];
}

/** The packets this device sent the group in `view` (submanagerWithSenderView:). */
- (NSInteger)packetsSentInView:(NSMutableDictionary *)view
{
    @synchronized (view) {
        return [view[@"sent"] integerValue];
    }
}

/**
 * The BEGIN and the first of the three chunks of a member's file come to `submanager`; returns the file's assembly once
 * it holds that chunk and its row is in the Realm, its key in `assemblyKey`.
 */
- (id)assemblyOfFirstChunkOfFileWithMsgId:(NSData *)msgId
                               submanager:(OCTSubmanagerGroupsImpl *)submanager
                                     chat:(OCTChat *)chat
                                      key:(NSString **)assemblyKey
{
    OCTNgcGroupFileTransfer *transfer = [submanager valueForKey:@"fileTransfer"];
    NSArray<NSData *> *packets = [self packetsOfFile:[self generatedBytesOfLength:3000]
                                               named:@"clip.mp4"
                                               msgId:msgId
                                        chunkPayload:1000];
    [self deliverPackets:[packets subarrayWithRange:NSMakeRange(0, 2)] toSubmanager:submanager];

    __block NSString *key = nil;
    __block id assembly = nil;
    [self waitUntil:^BOOL {
        NSMutableDictionary *assemblies = transfer.assemblies;
        @synchronized (assemblies) {
            key = assemblies.allKeys.firstObject;
            assembly = key ? assemblies[key] : nil;
        }
        return [[assembly valueForKey:@"receivedCount"] intValue] == 1
            && [self fileRowWithMsgId:msgId inChat:chat] != nil;
    }];
    XCTAssertEqual([[assembly valueForKey:@"receivedCount"] intValue], 1);
    XCTAssertNotNil([self fileRowWithMsgId:msgId inChat:chat], @"the BEGIN made no row");
    *assemblyKey = key;
    return assembly;
}

/** Whether the row of a member's file says it waits for its sender (the Connection mark). */
- (BOOL)rowWaitsForItsSender:(OCTMessageAbstract *)row
{
    return row != nil && (row.messageFile.pausedBy & OCTMessageFilePausedByConnection) != 0;
}

/** Returns once the blocks handed to the main queue before this call have run. */
- (void)drainMainQueue
{
    __block BOOL reached = NO;
    dispatch_async(dispatch_get_main_queue(), ^{
        reached = YES;
    });
    [self waitUntil:^BOOL {
        return reached;
    }];
    XCTAssertTrue(reached);
}

/** The BEGIN and the chunks of `payload`, in order, as a member sends a file. */
- (NSArray<NSData *> *)packetsOfFile:(NSData *)payload
                               named:(NSString *)fileName
                               msgId:(NSData *)msgId
                        chunkPayload:(uint32_t)chunkPayload
{
    NSMutableArray<NSData *> *packets = [NSMutableArray new];
    [packets addObject:[self beginPacketWithMsgId:msgId fileName:fileName size:payload.length chunkPayload:chunkPayload]];

    for (uint32_t index = 0; index * chunkPayload < payload.length; index++) {
        NSUInteger length = MIN((NSUInteger)chunkPayload, payload.length - index * chunkPayload);
        [packets addObject:[self chunkPacketWithMsgId:msgId
                                                index:index
                                              payload:[payload subdataWithRange:NSMakeRange(index * chunkPayload, length)]]];
    }

    return packets;
}

/**
 * Hands `packets` from the peer to the file transfer of `submanager`, and returns when the transfer has taken them all
 * and the blocks it handed to the main queue for them have run.
 */
- (void)deliverPackets:(NSArray<NSData *> *)packets toSubmanager:(OCTSubmanagerGroupsImpl *)submanager
{
    OCTNgcGroupFileTransfer *transfer = [submanager valueForKey:@"fileTransfer"];

    for (NSData *packet in packets) {
        [transfer handleIncomingPacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                               peerId:kGroupRealmTestsPeerId
                                     peerPublicKeyHex:kGroupRealmTestsPeerKeyHex
                                                 data:packet];
    }

    // The transfer takes the packets on its send queue in the order they came, and hands its blocks to the main queue
    // from there; the main queue runs blocks in the order they came.
    dispatch_sync([transfer valueForKey:@"sendQueue"], ^{});
    __block BOOL reached = NO;
    dispatch_async(dispatch_get_main_queue(), ^{
        reached = YES;
    });
    [self waitUntil:^BOOL {
        return reached;
    }];
    XCTAssertTrue(reached);
}

- (OCTMessageAbstract *)fileRowNamed:(NSString *)fileName
                                type:(OCTMessageFileType)fileType
                              peerId:(uint32_t)peerId
                                hash:(NSString *)hashSeed
                              inChat:(OCTChat *)chat
{
    return [self.realmManager addGroupMessageWithFileName:fileName
                                                 fileSize:3000
                                                 filePath:[self.root stringByAppendingPathComponent:fileName]
                                                 fileType:fileType
                                                     chat:chat
                                                   peerId:peerId
                                                  fileUTI:nil
                                        groupMsgIdHashHex:[self hashFrom:hashSeed]
                                    groupTransferProgress:0.0f];
}

- (NSString *)hashFrom:(NSString *)seed
{
    return [@"" stringByPaddingToLength:64 withString:seed startingAtIndex:0];
}

#pragma mark - The pace of the relays

// KHANDAQ (0.2.57): the submanager tells the file transfer which members are over a relay as toxcore says: TCP. toxcore
// lists this device among the peers too, as TCP while it has no UDP of its own; that never makes a group relayed.
- (void)testAMemberIsOverARelayWhenToxcoreSaysTCPAndThisDeviceIsLeftOut
{
    NSArray *mocks = [self groupFileMocksWithDownloads:[self.root stringByAppendingPathComponent:@"Downloads"]];
    id tox = mocks[1];
    OCMStub([tox performSyncBlockOnToxQueue:[OCMArg invokeBlock]]);
    // Group 4: this device (peer 1) over TCP and a member with a direct path. Group 6: the same and a member over a relay.
    for (NSNumber *group in @[@4, @6]) {
        OCMStub([tox groupSelfPeerIdForGroupNumber:group.unsignedIntValue error:[OCMArg anyObjectRef]]).andReturn((uint32_t)1);
        OCMStub([tox groupPeerConnectionStatusForGroupNumber:group.unsignedIntValue peerId:1 error:[OCMArg anyObjectRef]])
            .andReturn(OCTToxConnectionStatusTCP);
        OCMStub([tox groupPeerConnectionStatusForGroupNumber:group.unsignedIntValue peerId:2 error:[OCMArg anyObjectRef]])
            .andReturn(OCTToxConnectionStatusUDP);
    }
    OCMStub([tox groupPeersForGroupNumber:4 error:[OCMArg anyObjectRef]]).andReturn((@[@{@"peerId": @1}, @{@"peerId": @2}]));
    OCMStub([tox groupPeersForGroupNumber:6 error:[OCMArg anyObjectRef]])
        .andReturn((@[@{@"peerId": @1}, @{@"peerId": @2}, @{@"peerId": @3}]));
    OCMStub([tox groupPeerConnectionStatusForGroupNumber:6 peerId:3 error:[OCMArg anyObjectRef]]).andReturn(OCTToxConnectionStatusTCP);

    OCTSubmanagerGroupsImpl *submanager = [self startedSubmanagerWithDataSource:mocks.firstObject];
    OCTNgcGroupFileTransfer *transfer = [submanager valueForKey:@"fileTransfer"];

    XCTAssertFalse(transfer.anyMemberRelayedBlock(4), @"this device made its group relayed");
    XCTAssertTrue(transfer.anyMemberRelayedBlock(6));
    XCTAssertFalse(transfer.memberRelayedBlock(6, 2));
    XCTAssertTrue(transfer.memberRelayedBlock(6, 3));

    XCTAssertEqual(mocks.count, 3u);
}

#pragma mark - The history sync

// KHANDAQ (0.2.56): a text written while nobody else was in the group waits in the outbox, with no id yet, and
// the history sync served it as well. The first member to join got it twice: the synced copy, at the time it
// was written and with id 0, and the live copy when the outbox sent it, so the two were out of order too, and
// no receiver could tell them for one message.
- (void)testATextWaitingInTheOutboxIsLeftOutOfTheHistorySyncUntilItWent
{
    OCTChat *chat = [self groupChat];
    OCTRealmManager *realmManager = self.realmManager;
    [realmManager addGroupMessageWithText:@"sent while a member was there"
                                     type:OCTToxMessageTypeNormal
                                     chat:chat
                                   peerId:0
                                 peerName:nil
                                messageId:71];
    OCTMessageAbstract *waiting = [realmManager addGroupPendingMessageWithText:@"written alone"
                                                                          type:OCTToxMessageTypeNormal
                                                                          chat:chat];
    OCTNgcGroupHistSync *histSync = [self historySyncForChat:chat];

    XCTAssertEqualObjects([self textsTheHistorySyncServesInChat:chat], @[@"sent while a member was there"],
                          @"the history sync served a text that has not gone yet");
    XCTAssertNil([histSync buildSyncPacketForMessage:waiting groupNumber:kGroupRealmTestsGroupNumber],
                 @"a text that has not gone yet was made a history packet");

    // It goes live, with the id toxcore gave it, and from then on the history sync serves it with that id.
    [realmManager markGroupPendingMessageSent:waiting messageId:72];

    XCTAssertEqualObjects([self textsTheHistorySyncServesInChat:chat], (@[@"sent while a member was there", @"written alone"]));
    NSData *packet = [histSync buildSyncPacketForMessage:waiting groupNumber:kGroupRealmTestsGroupNumber];
    XCTAssertGreaterThan(packet.length, 12u);
    if (packet.length > 12) {
        const uint8_t *bytes = packet.bytes;
        uint32_t messageId = ((uint32_t)bytes[8] << 24) | ((uint32_t)bytes[9] << 16) | ((uint32_t)bytes[10] << 8) | bytes[11];
        XCTAssertEqual(messageId, 72u, @"the text was served without the id it went with");
    }
}

#pragma mark - The id of a group text

// KHANDAQ (0.2.63): toxcore draws the id of a group text at random from all 32 bits, and a row keeps it as an
// OCTToxMessageId, an int, so every id from 0x80000000 on is kept negative. The lookups by id passed it unsigned
// and found none of those texts. QA-Live of 0.2.63 had a text from Windows twice on the iPhone: live, and again as
// Android relayed it from the group's history under the short key Android names an author it does not know by.
- (void)testAGroupTextIsFoundByItsIdFromEitherHalf
{
    OCTChat *chat = [self groupChat];
    OCTRealmManager *realmManager = self.realmManager;
    const uint32_t upper = 0x9A3C5E71u;
    const uint32_t lower = 0x0B0C0D0Eu;
    [realmManager addGroupMessageWithText:@"Windows by invitation"
                                     type:OCTToxMessageTypeNormal
                                     chat:chat
                                   peerId:kGroupRealmTestsPeerId
                                 peerName:@"QA A"
                                messageId:(OCTToxMessageId)upper];
    [realmManager addGroupMessageWithText:@"from the lower half"
                                     type:OCTToxMessageTypeNormal
                                     chat:chat
                                   peerId:kGroupRealmTestsPeerId
                                 peerName:@"QA A"
                                messageId:(OCTToxMessageId)lower];

    XCTAssertTrue([realmManager groupTextMessageExistsInChat:chat messageId:upper text:@"Windows by invitation"],
                  @"a text with an id from the upper half was not found by it");
    XCTAssertTrue([realmManager groupTextMessageExistsInChat:chat
                                                   messageId:upper
                                                      peerId:kGroupRealmTestsPeerId
                                                        text:@"Windows by invitation"]);
    XCTAssertTrue([realmManager groupTextMessageExistsInChat:chat messageId:lower text:@"from the lower half"]);
    XCTAssertFalse([realmManager groupTextMessageExistsInChat:chat messageId:(upper ^ 0x80000000u) text:@"Windows by invitation"],
                   @"an id that differs in its top bit only is another text");
    XCTAssertFalse([realmManager groupTextMessageExistsInChat:chat messageId:upper + 1 text:@"Windows by invitation"]);
    XCTAssertFalse([realmManager groupTextMessageExistsInChat:chat messageId:upper text:@"from the lower half"]);
}

// The same through the history sync of the submanager of groups, as it went on the iPhone. The live copy keeps the
// author's name and the time it came; the copy a member relays carries the author's key, the id and the text, with
// the name that member gave the author and its own time for it. The id alone tells them for one text.
- (void)testARelayedCopyOfALiveGroupTextWithAnIdFromTheUpperHalfAddsNothing
{
    NSArray *mocks = [self groupFileMocksWithDownloads:[self.root stringByAppendingPathComponent:@"Downloads"]];
    OCTSubmanagerGroupsImpl *submanager = [self startedSubmanagerWithDataSource:mocks[0]];
    [submanager setupHistSyncIfNeeded];
    OCTNgcGroupHistSync *histSync = [submanager valueForKey:@"histSync"];
    XCTAssertNotNil(histSync);
    // KHANDAQ (12.12.2026, docs/DESIGN-history-new-members.md rule 38): the history is taken only in a public group
    // whose shared state this device has, which toxcore shows by the group's name.
    id tox = mocks[1];
    OCMStub([tox groupNameForGroupNumber:kGroupRealmTestsGroupNumber error:[OCMArg anyObjectRef]]).andReturn(@"QA61");
    OCMStub([tox groupPrivacyStateForGroupNumber:kGroupRealmTestsGroupNumber error:[OCMArg anyObjectRef]])
        .andReturn(OCTToxGroupPrivacyStatePublic);

    OCTChat *chat = [self groupChat];
    NSString *text = @"QA61 group Android: Windows by invitation";
    const uint32_t upper = 0x9A3C5E71u;
    OCTMessageAbstract *live = [self.realmManager addGroupMessageWithText:text
                                                                     type:OCTToxMessageTypeNormal
                                                                     chat:chat
                                                                   peerId:kGroupRealmTestsPeerId
                                                                 peerName:@"QA A"
                                                                messageId:(OCTToxMessageId)upper];
    const uint32_t relayedTime = (uint32_t)live.dateInterval - 40;

    [histSync handleIncomingPrivatePacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                                  peerId:kGroupRealmTestsPeerId + 1
                                                    data:[self historyTextRecordWithMessageId:upper
                                                                                 authorKeyHex:kGroupRealmTestsPeerKeyHex
                                                                                         time:relayedTime
                                                                                         text:text]];

    XCTAssertEqual([self rowsOfChat:chat].count, 1u, @"the relayed copy of a text that came live was added");

    // A text of its own with the next id goes in: the id keeps the two apart.
    [histSync handleIncomingPrivatePacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                                  peerId:kGroupRealmTestsPeerId + 1
                                                    data:[self historyTextRecordWithMessageId:upper + 1
                                                                                 authorKeyHex:kGroupRealmTestsPeerKeyHex
                                                                                         time:relayedTime + 20
                                                                                         text:@"a text the iPhone missed"]];

    XCTAssertEqual([self rowsOfChat:chat].count, 2u, @"a text the iPhone did not have was not taken from the history");
    XCTAssertEqual(mocks.count, 3u);
}

#pragma mark - The author of an entry the history serves

// KHANDAQ (0.2.63): a member's entry is served under the key and the name it kept when it came live, not under
// those of whoever holds its peer number now: NGC gives a freed number to the next member who comes, and in
// QA-Live of 0.2.63 the founder came back with the old number of a member. historySyncForChat: answers every
// number with kGroupRealmTestsPeerKeyHex and "member", the member who holds it now, and finds nobody by a key.
static NSString *const kGroupRealmTestsGoneKeyHex = @"5D4C3B2A190807F6E5D4C3B2A1908070F1E2D3C4B5A69788796A5B4C3D2E1F00";

- (void)testATextIsServedUnderTheKeyItKeptNotUnderThatOfItsNumberNow
{
    OCTChat *chat = [self groupChat];
    OCTRealmManager *realmManager = self.realmManager;
    OCTMessageAbstract *gone = [self liveTextFromPeerId:kGroupRealmTestsPeerId name:@"QA A" keyHex:kGroupRealmTestsGoneKeyHex
                                                   text:@"written before leaving" messageId:81 inChat:chat];
    OCTMessageAbstract *nameless = [self liveTextFromPeerId:kGroupRealmTestsPeerId name:nil keyHex:kGroupRealmTestsGoneKeyHex
                                                       text:@"came with no name" messageId:82 inChat:chat];
    OCTMessageAbstract *keyless = [self liveTextFromPeerId:kGroupRealmTestsPeerId name:@"QA A" keyHex:nil
                                                      text:@"kept no key" messageId:83 inChat:chat];
    OCTMessageAbstract *broken = [self liveTextFromPeerId:kGroupRealmTestsPeerId name:@"QA A" keyHex:@"5d4c"
                                                     text:@"kept half a key" messageId:84 inChat:chat];
    OCTMessageAbstract *ours = [realmManager addGroupMessageWithText:@"ours"
                                                                type:OCTToxMessageTypeNormal
                                                                chat:chat
                                                              peerId:0
                                                            peerName:nil
                                                           messageId:85];
    OCTNgcGroupHistSync *histSync = [self historySyncForChat:chat];

    NSData *packet = [histSync buildSyncPacketForMessage:gone groupNumber:kGroupRealmTestsGroupNumber];
    XCTAssertEqualObjects([self keyInHistoryPacket:packet atOffset:12], kGroupRealmTestsGoneKeyHex,
                          @"the text was served under the key of whoever holds its number now");
    XCTAssertEqualObjects([self nameInHistoryPacket:packet atOffset:48], @"QA A");

    packet = [histSync buildSyncPacketForMessage:nameless groupNumber:kGroupRealmTestsGroupNumber];
    XCTAssertEqualObjects([self keyInHistoryPacket:packet atOffset:12], kGroupRealmTestsGoneKeyHex);
    XCTAssertEqualObjects([self nameInHistoryPacket:packet atOffset:48], @"peer",
                          @"a text whose author is not in the group went under the name of whoever holds its number now");

    packet = [histSync buildSyncPacketForMessage:keyless groupNumber:kGroupRealmTestsGroupNumber];
    XCTAssertEqualObjects([self keyInHistoryPacket:packet atOffset:12], kGroupRealmTestsPeerKeyHex,
                          @"a row from before the freeze goes by its number, as before");
    XCTAssertEqualObjects([self nameInHistoryPacket:packet atOffset:48], @"QA A");

    XCTAssertNil([histSync buildSyncPacketForMessage:broken groupNumber:kGroupRealmTestsGroupNumber],
                 @"a text was served under a key that is not whole");

    packet = [histSync buildSyncPacketForMessage:ours groupNumber:kGroupRealmTestsGroupNumber];
    XCTAssertEqualObjects([self keyInHistoryPacket:packet atOffset:12], kGroupRealmTestsSelfKeyHex);
    XCTAssertEqualObjects([self nameInHistoryPacket:packet atOffset:48], @"me");
}

// The same for a file (#170 kept its key already): it went under the name of whoever holds its number now.
- (void)testAFileIsServedUnderTheNameItKeptNotUnderThatOfItsNumberNow
{
    OCTChat *chat = [self groupChat];
    OCTMessageAbstract *gone = [self liveFileFromPeerId:kGroupRealmTestsPeerId name:@"QA A" keyHex:kGroupRealmTestsGoneKeyHex
                                               hashSeed:@"a1" inChat:chat];
    OCTMessageAbstract *nameless = [self liveFileFromPeerId:kGroupRealmTestsPeerId name:nil keyHex:kGroupRealmTestsGoneKeyHex
                                                   hashSeed:@"b2" inChat:chat];
    OCTMessageAbstract *ours = [self liveFileFromPeerId:0 name:nil keyHex:nil hashSeed:@"c3" inChat:chat];
    OCTNgcGroupHistSync *histSync = [self historySyncForChat:chat];

    NSData *packet = [histSync buildSyncPacketForMessage:gone groupNumber:kGroupRealmTestsGroupNumber];
    XCTAssertEqualObjects([self keyInHistoryPacket:packet atOffset:40], kGroupRealmTestsGoneKeyHex);
    XCTAssertEqualObjects([self nameInHistoryPacket:packet atOffset:76], @"QA A",
                          @"the file went under the name of whoever holds its number now");

    packet = [histSync buildSyncPacketForMessage:nameless groupNumber:kGroupRealmTestsGroupNumber];
    XCTAssertEqualObjects([self keyInHistoryPacket:packet atOffset:40], kGroupRealmTestsGoneKeyHex);
    XCTAssertEqualObjects([self nameInHistoryPacket:packet atOffset:76], @"peer");

    packet = [histSync buildSyncPacketForMessage:ours groupNumber:kGroupRealmTestsGroupNumber];
    XCTAssertEqualObjects([self keyInHistoryPacket:packet atOffset:40], kGroupRealmTestsSelfKeyHex);
    XCTAssertEqualObjects([self nameInHistoryPacket:packet atOffset:76], @"me");
}

/** A text that came live from peerId, with the name and the key (kept in lower case, as the live path keeps it). */
- (OCTMessageAbstract *)liveTextFromPeerId:(uint32_t)peerId
                                      name:(NSString *)name
                                    keyHex:(NSString *)keyHex
                                      text:(NSString *)text
                                 messageId:(OCTToxMessageId)messageId
                                    inChat:(OCTChat *)chat
{
    OCTMessageAbstract *message = [self.realmManager addGroupMessageWithText:text
                                                                        type:OCTToxMessageTypeNormal
                                                                        chat:chat
                                                                      peerId:peerId
                                                                    peerName:name
                                                                   messageId:messageId];
    if (keyHex.length > 0) {
        [self.realmManager updateObject:message withBlock:^(OCTMessageAbstract *theMessage) {
            theMessage.groupPrivatePeerPubkey = keyHex.lowercaseString;
        }];
    }
    return message;
}

/** A whole file from peerId on disk, with the name and the key it kept (freezeGroupFileSenderOnMessage). */
- (OCTMessageAbstract *)liveFileFromPeerId:(uint32_t)peerId
                                      name:(NSString *)name
                                    keyHex:(NSString *)keyHex
                                  hashSeed:(NSString *)hashSeed
                                    inChat:(OCTChat *)chat
{
    NSString *directory = [self.root stringByAppendingPathComponent:@"ServedFiles"];
    [[NSFileManager defaultManager] createDirectoryAtPath:directory withIntermediateDirectories:YES attributes:nil error:nil];
    NSString *path = [directory stringByAppendingPathComponent:[hashSeed stringByAppendingString:@".jpg"]];
    NSData *payload = [self generatedBytesOfLength:1024];
    XCTAssertTrue([payload writeToFile:path atomically:YES]);

    OCTMessageAbstract *message = [self.realmManager addGroupMessageWithFileName:path.lastPathComponent
                                                                        fileSize:payload.length
                                                                        filePath:path
                                                                        fileType:OCTMessageFileTypeReady
                                                                            chat:chat
                                                                          peerId:peerId
                                                                         fileUTI:nil
                                                               groupMsgIdHashHex:[self hashFrom:hashSeed]
                                                           groupTransferProgress:1.0f];
    [self.realmManager updateObject:message.messageFile withBlock:^(OCTMessageFile *file) {
        file.groupPeerName = name;
        file.groupSenderPubkey = keyHex.lowercaseString;
    }];
    return message;
}

/** The 32-byte key at offset of a history packet, in upper case; nil when the packet is shorter. */
- (NSString *)keyInHistoryPacket:(NSData *)packet atOffset:(NSUInteger)offset
{
    if (packet.length < offset + 32) {
        return nil;
    }
    return [[OCTTox binToHexString:(uint8_t *)packet.bytes + offset length:32] uppercaseString];
}

/** The name at offset of a history packet: UTF-8 up to the first zero byte, 25 bytes at most. */
- (NSString *)nameInHistoryPacket:(NSData *)packet atOffset:(NSUInteger)offset
{
    if (packet.length < offset + 25) {
        return nil;
    }
    const char *bytes = (const char *)packet.bytes + offset;
    return [[NSString alloc] initWithBytes:bytes length:strnlen(bytes, 25) encoding:NSUTF8StringEncoding];
}

#pragma mark - The order of a chat

// KHANDAQ (0.2.56): Android sends a long text as parts, one right after another, and msgV3 stamps each with
// its send time in whole seconds. The parts tied on sortTimestamp, which alone ordered the conversation, so
// they showed in no given order. They keep the order they came in.
- (void)testThePartsOfALongTextFromAFriendKeepTheOrderTheyCameIn
{
    OCTFriend *friend = [OCTFriend new];
    friend.nickname = @"friend";
    friend.publicKey = kGroupRealmTestsPeerKeyHex;
    [self.realmManager addObject:friend];
    OCTChat *chat = [self.realmManager getOrCreateChatWithFriend:friend];

    // A second before now, so that sortTimestamp is the send time and not the arrival.
    const UInt32 sentSecond = (UInt32)[[NSDate date] timeIntervalSince1970] - 1;
    NSArray<NSString *> *parts = [self partsOfALongText];

    for (NSUInteger index = 0; index < parts.count; index++) {
        [self.realmManager addMessageWithText:parts[index]
                                         type:OCTToxMessageTypeNormal
                                         chat:chat
                                       sender:friend
                                    messageId:(OCTToxMessageId)(index + 1)
                                 msgv3HashHex:nil
                                     sentPush:NO
                                       tssent:sentSecond
                                       tsrcvd:sentSecond];
    }

    XCTAssertEqualObjects([self textsInTheOrderOfChat:chat ascending:NO], parts.reverseObjectEnumerator.allObjects,
                          @"the parts of a long text are out of order, newest first");
    XCTAssertEqualObjects([self textsInTheOrderOfChat:chat ascending:YES], parts, @"the parts are out of order");
    XCTAssertEqualObjects(chat.lastMessage.messageText.text, parts.lastObject);
}

// KHANDAQ (0.2.56): the history sync carries the time of a message in whole seconds too. The parts of a long text
// a member wrote in the group, synced to somebody who joined later, tied on sortTimestamp and dateInterval alike.
// KHANDAQ (GRP-16): each stands where it came, as on Android and the desktop (sortTimestamp, and tsrcvd, which says
// it came then), so they keep the order they came in.
- (void)testThePartsOfALongTextSyncedIntoAGroupKeepTheOrderTheyCameIn
{
    OCTChat *chat = [self groupChat];
    const NSTimeInterval sentSecond = floor([[NSDate date] timeIntervalSince1970]) - 60.0;
    NSArray<NSString *> *parts = [self partsOfALongText];
    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray new];
    NSMutableArray<NSNumber *> *cameFrom = [NSMutableArray new];
    NSMutableArray<NSNumber *> *cameBy = [NSMutableArray new];

    for (NSUInteger index = 0; index < parts.count; index++) {
        [cameFrom addObject:@([[NSDate date] timeIntervalSince1970])];
        [rows addObject:[self.realmManager addGroupSyncedMessageWithText:parts[index]
                                                                    type:OCTToxMessageTypeNormal
                                                                    chat:chat
                                                                  peerId:kGroupRealmTestsPeerId
                                                                peerName:@"member"
                                                         senderPubkeyHex:kGroupRealmTestsPeerKeyHex
                                                               messageId:(OCTToxMessageId)(index + 1)
                                                            dateInterval:sentSecond]];
        [cameBy addObject:@([[NSDate date] timeIntervalSince1970])];
    }

    XCTAssertEqualObjects([self textsInTheOrderOfChat:chat ascending:NO], parts.reverseObjectEnumerator.allObjects,
                          @"the synced parts of a long text are out of order, newest first");
    XCTAssertEqualObjects([self textsInTheOrderOfChat:chat ascending:YES], parts, @"the synced parts are out of order");

    // The time shown and the dedup keep the time the member sent them at; each stands at the moment it came here.
    for (NSUInteger index = 0; index < rows.count; index++) {
        OCTMessageAbstract *row = rows[index];
        XCTAssertEqual(row.dateInterval, sentSecond);
        XCTAssertEqual(row.groupSyncDedupTimestamp, sentSecond);
        XCTAssertGreaterThanOrEqual(row.sortTimestamp, cameFrom[index].doubleValue);
        XCTAssertLessThanOrEqual(row.sortTimestamp, cameBy[index].doubleValue);
        XCTAssertEqual(row.tsrcvd, row.sortTimestamp);
    }

    // With a part removed, the chat's last message is still the last part.
    [self.realmManager removeMessages:@[rows.firstObject]];
    XCTAssertEqualObjects(chat.lastMessage.messageText.text, parts.lastObject);
}

// KHANDAQ (0.2.57, review of the desktop twin): a record of the group's history whose author is our own key in
// that group (tox_group_self_get_public_key, not our Tox key). We hold our own messages already, so it is one of
// ours coming back from a member who re-serves it, or somebody claiming to be us. Kept as ours, its row would be
// outgoing and skip the Community hold; kept as somebody else's, our words would show under another name, and a
// file would be written and shown at once. It is dropped before anything: no row, no file on disk, no receipt.
// The same records under a member's key go in, so the key alone decides, whatever the case of the hex the core
// hands back for our key.
- (void)testAHistoryRecordUnderOurOwnGroupKeyIsDroppedBeforeAnything
{
    OCTChat *chat = [self groupChat];
    NSString *directory = [self.root stringByAppendingPathComponent:@"HistoryFiles"];
    [[NSFileManager defaultManager] createDirectoryAtPath:directory withIntermediateDirectories:YES attributes:nil error:nil];
    NSMutableArray<NSNumber *> *receipts = [NSMutableArray new];
    const uint32_t now = (uint32_t)[[NSDate date] timeIntervalSince1970];
    NSData *payload = [self generatedBytesOfLength:2048];
    uint32_t messageId = 7100;

    for (NSString *selfKeyHex in @[kGroupRealmTestsSelfKeyHex, kGroupRealmTestsSelfKeyHex.lowercaseString]) {
        OCTNgcGroupHistSync *histSync = [self realmBackedHistorySyncForChat:chat
                                                                  directory:directory
                                                                 selfKeyHex:selfKeyHex
                                                                   receipts:receipts];
        NSUInteger rowsBefore = [self rowsOfChat:chat].count;
        NSUInteger filesBefore = [self filesInDirectory:directory].count;

        uint32_t ownTextId = ++messageId;
        NSData *ownFileHash = [self generatedBytesOfLength:32];
        [histSync handleIncomingPrivatePacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                                      peerId:kGroupRealmTestsPeerId
                                                        data:[self historyTextRecordWithMessageId:ownTextId
                                                                                     authorKeyHex:kGroupRealmTestsSelfKeyHex
                                                                                             time:now - 60
                                                                                             text:@"our own words"]];
        [histSync handleIncomingPrivatePacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                                      peerId:kGroupRealmTestsPeerId
                                                        data:[self historyFileRecordWithMsgIdHash:ownFileHash
                                                                                     authorKeyHex:kGroupRealmTestsSelfKeyHex
                                                                                             time:now - 60
                                                                                         fileName:@"ours.jpg"
                                                                                          payload:payload]];

        XCTAssertEqual([self rowsOfChat:chat].count, rowsBefore, @"a record under our own key made a row (%@)", selfKeyHex);
        XCTAssertEqual([self rowsOfChat:chat authoredBy:kGroupRealmTestsSelfKeyHex].count, 0u);
        XCTAssertEqual([self filesInDirectory:directory].count, filesBefore, @"a file under our own key reached the disk");

        // The same records under a member's key: they go in, and the text is receipted to its author.
        uint32_t memberTextId = ++messageId;
        [histSync handleIncomingPrivatePacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                                      peerId:kGroupRealmTestsPeerId
                                                        data:[self historyTextRecordWithMessageId:memberTextId
                                                                                     authorKeyHex:kGroupRealmTestsPeerKeyHex
                                                                                             time:now - 60
                                                                                             text:@"our own words"]];
        [histSync handleIncomingPrivatePacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                                      peerId:kGroupRealmTestsPeerId
                                                        data:[self historyFileRecordWithMsgIdHash:[self generatedBytesOfLength:32]
                                                                                     authorKeyHex:kGroupRealmTestsPeerKeyHex
                                                                                             time:now - 60
                                                                                         fileName:@"ours.jpg"
                                                                                          payload:payload]];

        RLMResults *memberRows = [self rowsOfChat:chat authoredBy:kGroupRealmTestsPeerKeyHex];
        XCTAssertEqual([self rowsOfChat:chat].count, rowsBefore + 2, @"the member's records did not go in");
        XCTAssertEqual([self filesInDirectory:directory].count, filesBefore + 1);
        for (OCTMessageAbstract *row in memberRows) {
            XCTAssertTrue(row.groupHistorySync);
            XCTAssertFalse([row isOutgoing], @"a row from the history counts as ours");
        }

        // Receipts leave one after another from one queue: once the member's has gone, any for ours would have.
        [self waitUntil:^BOOL {
            @synchronized (receipts) {
                return [receipts containsObject:@(memberTextId)];
            }
        }];
        @synchronized (receipts) {
            XCTAssertTrue([receipts containsObject:@(memberTextId)], @"the member's text was not receipted");
            XCTAssertFalse([receipts containsObject:@(ownTextId)], @"a record under our own key was receipted");
        }
    }
}

#pragma mark - The save of a group joined here

// KHANDAQ (0.2.57): nothing saved the profile after a group was taken from an invite, so after a restart the profile
// was out of the group, and the founder of a private group refuses a join by its id. toxcore writes a group into the
// save only once a member has sent it the group's state: the save comes when the first member joins, and only then.
- (void)testAGroupTakenFromAnInviteIsSavedWhenItsFirstMemberJoins
{
    NSArray *mocks = [self groupFileMocksWithDownloads:[self.root stringByAppendingPathComponent:@"Downloads"]];
    id tox = mocks[1];
    NSMutableArray *saves = [self savesAskedOfDataSource:mocks.firstObject tox:tox];
    OCMStub([tox groupInviteAcceptWithFriendNumber:0
                                        inviteData:[OCMArg any]
                                          peerName:[OCMArg any]
                                          password:[OCMArg any]
                                             error:[OCMArg anyObjectRef]]).andReturn((OCTToxGroupNumber)kGroupRealmTestsGroupNumber);
    OCMStub([tox groupChatIdHexForGroupNumber:kGroupRealmTestsGroupNumber error:[OCMArg anyObjectRef]])
        .andReturn(kGroupRealmTestsChatIdHex);
    OCMStub([tox groupPrivacyStateForGroupNumber:kGroupRealmTestsGroupNumber error:[OCMArg anyObjectRef]])
        .andReturn(OCTToxGroupPrivacyStatePrivate);
    OCTSubmanagerGroupsImpl *submanager = [self joiningSubmanagerWithDataSource:mocks.firstObject];

    OCTChat *chat = [submanager acceptGroupInviteFromFriendNumber:0
                                                       inviteData:[self inviteDataForChatIdHex:kGroupRealmTestsChatIdHex]
                                                        groupName:@"family"
                                                         password:nil
                                                            error:nil];

    XCTAssertEqual(chat.groupNumber, (int32_t)kGroupRealmTestsGroupNumber);
    XCTAssertEqual(saves.count, 0u, @"saved before a member sent the group's state, which leaves the group out");

    [submanager tox:tox groupPeerJoinWithGroupNumber:kGroupRealmTestsGroupNumber peerId:kGroupRealmTestsPeerId];
    XCTAssertEqual(saves.count, 1u, @"the group was not saved when its first member joined");

    [submanager tox:tox groupPeerJoinWithGroupNumber:kGroupRealmTestsGroupNumber peerId:kGroupRealmTestsPeerId + 1];
    XCTAssertEqual(saves.count, 1u, @"saved again for a member after the first");

    XCTAssertEqual(mocks.count, 3u);
}

// KHANDAQ (0.2.57): the same for a group joined by its id (a link, Khandaq Community) and for a chat whose group
// toxcore does not have, which joins it again.
- (void)testAGroupJoinedByItsIdOrJoinedAgainIsSavedWhenItsFirstMemberJoins
{
    NSString *const lostChatIdHex = @"7A6B5C4D3E2F10F1E2D3C4B5A69788796A5B4C3D2E1F0011223344556677889A";
    const OCTToxGroupNumber rejoinedGroupNumber = 6;
    NSArray *mocks = [self groupFileMocksWithDownloads:[self.root stringByAppendingPathComponent:@"Downloads"]];
    id tox = mocks[1];
    NSMutableArray *saves = [self savesAskedOfDataSource:mocks.firstObject tox:tox];
    OCMStub([tox groupJoinWithChatIdHex:kGroupRealmTestsChatIdHex
                               peerName:[OCMArg any]
                               password:[OCMArg any]
                                  error:[OCMArg anyObjectRef]]).andReturn((OCTToxGroupNumber)kGroupRealmTestsGroupNumber);
    OCMStub([tox groupJoinWithChatIdHex:lostChatIdHex
                               peerName:[OCMArg any]
                               password:[OCMArg any]
                                  error:[OCMArg anyObjectRef]]).andReturn(rejoinedGroupNumber);
    OCTSubmanagerGroupsImpl *submanager = [self joiningSubmanagerWithDataSource:mocks.firstObject];

    XCTAssertEqual([submanager joinGroupWithChatIdHex:kGroupRealmTestsChatIdHex peerName:@"me" password:nil error:nil],
                   (OCTToxGroupNumber)kGroupRealmTestsGroupNumber);
    XCTAssertEqual(saves.count, 0u);

    [submanager tox:tox groupPeerJoinWithGroupNumber:kGroupRealmTestsGroupNumber peerId:kGroupRealmTestsPeerId];
    XCTAssertEqual(saves.count, 1u, @"a group joined by its id was not saved when its first member joined");

    // Group 9 is none of toxcore's: the chat joins its group again.
    OCTChat *lost = [self.realmManager getOrCreateGroupChatWithGroupNumber:9
                                                                 chatIdHex:lostChatIdHex
                                                                 groupName:@"lost"
                                                              privacyState:OCTToxGroupPrivacyStatePrivate];
    XCTAssertTrue([submanager prepareChatForGroupActivity:lost peerName:@"me" error:nil]);
    XCTAssertEqual(lost.groupNumber, (int32_t)rejoinedGroupNumber);
    XCTAssertEqual(saves.count, 1u);

    [submanager tox:tox groupPeerJoinWithGroupNumber:rejoinedGroupNumber peerId:kGroupRealmTestsPeerId];
    XCTAssertEqual(saves.count, 2u, @"a group joined again was not saved when its first member joined");

    [submanager tox:tox groupPeerJoinWithGroupNumber:kGroupRealmTestsGroupNumber peerId:kGroupRealmTestsPeerId + 1];
    XCTAssertEqual(saves.count, 2u, @"saved again for a member after the first");

    XCTAssertEqual(mocks.count, 3u);
}

#pragma mark - A file of ours after a restart

// KHANDAQ (0.2.60): a member that missed a chunk of a file this device sent asks for it after a restart of the app,
// when the transfer holds nothing of the file. It went unanswered, and the member gave the file up a minute later; the
// file of our own row of the group's chat goes again now, read on the main thread, where the Realm lives. KHANDAQ
// (MED-16, docs/LARGE-FILES.md section 5): to that member alone.
- (void)testAFileOfOursFromTheRealmAnswersAMemberAfterARestart
{
    OCTChat *chat = [self groupChat];
    NSData *payload = [self generatedBytesOfLength:100000];
    NSData *msgId = [self generatedBytesOfLength:32];
    [self sentRowOfFile:payload named:@"talk.mp4" msgId:msgId inChat:chat];
    NSDictionary *rig = [self restartedSenderRig];

    // The member misses the second chunk and asks for it as iOS asks: a list of one.
    [rig[@"transfer"] handleIncomingPacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                                   peerId:kGroupRealmTestsPeerId
                                         peerPublicKeyHex:kGroupRealmTestsPeerKeyHex
                                                     data:[self requestWithMsgId:msgId chunk:1]];

    __block NSArray<NSData *> *chunks = nil;
    [self waitUntil:^BOOL {
        chunks = [self chunksSentByRig:rig toPeer:kGroupRealmTestsPeerId];
        return chunks.count > 0;
    }];

    XCTAssertEqualObjects(rig[@"offMain"], @[], @"the Realm was read off the main thread");
    XCTAssertEqualObjects(rig[@"lookups"], @[[OCTTox binToHexString:(uint8_t *)msgId.bytes length:msgId.length].lowercaseString]);
    XCTAssertEqual(chunks.count, 1u, @"the chunk the member asked for did not go again to it");
    XCTAssertEqualObjects([self chunksSentByRig:rig], @[], @"a chunk went to the whole group");

    NSData *chunk = chunks.firstObject;
    const NSUInteger chunkPayload = 37000 - 48;

    if (chunk.length <= 48) {
        return;  // the failure is told above; there are no bytes of a chunk to read
    }

    XCTAssertEqual(CFSwapInt32BigToHost(*(const uint32_t *)((const uint8_t *)chunk.bytes + 40)), 1u);
    XCTAssertEqualObjects([chunk subdataWithRange:NSMakeRange(48, chunk.length - 48)],
                          [payload subdataWithRange:NSMakeRange(chunkPayload, chunkPayload)]);
}

// KHANDAQ (0.2.60): this client asks the whole group, so most requests name another member's file: it is looked up
// once, not for each request. A file of ours changed since it went never goes again: a member would get chunks of two
// contents in one file.
- (void)testAFileNotOursIsLookedUpOnceAndOneChangedSinceItWentNeverGoes
{
    OCTChat *chat = [self groupChat];
    NSData *changedId = [self generatedBytesOfLength:32];
    NSString *changedPath = [self sentRowOfFile:[self generatedBytesOfLength:100000] named:@"edited.mov" msgId:changedId inChat:chat];
    NSDate *later = [NSDate dateWithTimeIntervalSinceNow:60];
    XCTAssertTrue([[NSFileManager defaultManager] setAttributes:@{NSFileModificationDate: later}
                                                   ofItemAtPath:changedPath
                                                          error:nil]);
    NSDictionary *rig = [self restartedSenderRig];
    OCTNgcGroupFileTransfer *transfer = rig[@"transfer"];
    NSData *othersId = [self generatedBytesOfLength:32];

    for (int i = 0; i < 3; i++) {
        for (NSData *msgId in @[othersId, changedId]) {
            [transfer handleIncomingPacketWithGroupNumber:kGroupRealmTestsGroupNumber
                                                   peerId:kGroupRealmTestsPeerId
                                         peerPublicKeyHex:kGroupRealmTestsPeerKeyHex
                                                     data:[self requestWithMsgId:msgId chunk:0]];
        }
        // Let the lookups come back between the rounds of requests.
        [self waitUntil:^BOOL {
            return [rig[@"lookups"] count] >= 2;
        }];
    }

    [[NSRunLoop currentRunLoop] runUntilDate:[NSDate dateWithTimeIntervalSinceNow:0.3]];
    XCTAssertEqual([rig[@"lookups"] count], 2u, @"%@", rig[@"lookups"]);
    XCTAssertEqualObjects([self chunksSentByRig:rig], @[], @"a file not ours, or changed since it went, went again");
    XCTAssertEqualObjects([self chunksSentByRig:rig toPeer:kGroupRealmTestsPeerId], @[],
                          @"a file not ours, or changed since it went, went again to the member");
}

#pragma mark - A file of ours with nobody to send to

// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a packet of a file of ours reaches a member only while our node is
// online and toxcore has a peer confirmed besides this device (its members stay confirmed for a while after the network
// goes); the count is read on the tox queue.
- (void)testAMemberToSendToIsAConfirmedPeerWithOurNodeOnline
{
    NSString *downloads = [self.root stringByAppendingPathComponent:@"Downloads"];
    id dataSource = OCMProtocolMock(@protocol(OCTSubmanagerDataSource));
    id tox = OCMClassMock([OCTTox class]);
    id fileStorage = OCMProtocolMock(@protocol(OCTFileStorageProtocol));
    __block BOOL online = YES;
    __block uint32_t peers = 2;
    __block BOOL onToxQueue = NO;
    __block BOOL countedOutside = NO;
    OCMStub([dataSource managerGetTox]).andReturn(tox);
    OCMStub([dataSource managerGetRealmManager]).andReturn(self.realmManager);
    OCMStub([dataSource managerGetFileStorage]).andReturn(fileStorage);
    OCMStub([fileStorage pathForDownloadedFilesDirectory]).andReturn(downloads);
    OCMStub([dataSource managerIsToxConnected]).andDo(^(NSInvocation *invocation) {
        BOOL value = online;
        [invocation setReturnValue:&value];
    });
    OCMStub([tox performSyncBlockOnToxQueue:[OCMArg any]]).andDo(^(NSInvocation *invocation) {
        void (^__unsafe_unretained block)(void) = nil;
        [invocation getArgument:&block atIndex:2];
        onToxQueue = YES;
        block();
        onToxQueue = NO;
    });
    [[[[tox stub] ignoringNonObjectArgs] andDo:^(NSInvocation *invocation) {
        if (! onToxQueue) {
            countedOutside = YES;
        }
        uint32_t value = peers;
        [invocation setReturnValue:&value];
    }] groupPeerCountForGroupNumber:0 error:[OCMArg anyObjectRef]];

    OCTSubmanagerGroupsImpl *submanager = [OCTSubmanagerGroupsImpl new];
    submanager.dataSource = dataSource;
    [submanager setupFileTransferIfNeeded];
    OCTNgcGroupFileTransfer *transfer = [submanager valueForKey:@"fileTransfer"];
    BOOL (^member)(uint32_t) = transfer.memberToSendToBlock;
    XCTAssertNotNil(member, @"the transfer is not told whether a group has a member");
    if (! member) {
        return;
    }

    XCTAssertTrue(member(kGroupRealmTestsGroupNumber), @"a peer confirmed besides this device, our node online");
    peers = 1;
    XCTAssertFalse(member(kGroupRealmTestsGroupNumber), @"this device alone in the group");
    peers = 2;
    online = NO;
    XCTAssertFalse(member(kGroupRealmTestsGroupNumber), @"our node offline, its members still confirmed");
    XCTAssertFalse(countedOutside, @"the peers were counted outside the tox queue");

    // Every mock lives until here: the submanager holds its data source weakly.
    NSArray *mocks = @[dataSource, tox, fileStorage];
    XCTAssertEqual(mocks.count, 3u);
}

#pragma mark - Rig

/** The saves of the profile `dataSource` is asked for, as they come; the tox queue of `tox` runs its blocks in place. */
- (NSMutableArray *)savesAskedOfDataSource:(id)dataSource tox:(id)tox
{
    NSMutableArray *saves = [NSMutableArray new];
    OCMStub([dataSource managerSaveTox]).andDo(^(NSInvocation *invocation) {
        [saves addObject:[NSDate date]];
    });
    OCMStub([tox performSyncBlockOnToxQueue:[OCMArg invokeBlock]]);
    return saves;
}

/**
 * A submanager of groups that joins them. A member's join does no more than the save needs here: no history sync, no
 * key announce and no flush later, so nothing of the test runs after it.
 */
- (OCTSubmanagerGroupsImpl *)joiningSubmanagerWithDataSource:(id)dataSource
{
    OCTSubmanagerGroupsImpl *submanager = [OCTSubmanagerGroupsImpl new];
    submanager.dataSource = dataSource;

    id partial = OCMPartialMock(submanager);
    OCMStub([partial setupHistSyncIfNeeded]);
    OCMStub([partial setupHskAnnounceIfNeeded]);
    OCMStub([partial schedulePendingGroupMessagesFlushForChatUniqueIdentifier:[OCMArg any]]);
    return partial;
}

/** An invite to the group of `chatIdHex` as toxcore hands one over: the chat id first. */
- (NSData *)inviteDataForChatIdHex:(NSString *)chatIdHex
{
    uint8_t *chatId = [OCTTox hexStringToBin:chatIdHex];
    NSMutableData *invite = [NSMutableData dataWithBytes:chatId length:kOCTToxGroupChatIdLength];
    free(chatId);
    [invite increaseLengthBy:64];
    return invite;
}

- (NSArray<NSString *> *)partsOfALongText
{
    NSMutableArray<NSString *> *parts = [NSMutableArray new];

    for (NSUInteger index = 1; index <= 12; index++) {
        [parts addObject:[NSString stringWithFormat:@"part %lu of a long generated text", (unsigned long)index]];
    }

    return parts;
}

- (NSArray<NSString *> *)textsInTheOrderOfChat:(OCTChat *)chat ascending:(BOOL)ascending
{
    RLMResults *timeline = [[OCTMessageAbstract objectsInRealm:self.realmManager.realm
                                                         where:@"chatUniqueIdentifier == %@", chat.uniqueIdentifier]
                            sortedResultsUsingDescriptors:[OCTMessageAbstract chatOrderSortDescriptorsAscending:ascending]];
    NSMutableArray<NSString *> *texts = [NSMutableArray new];

    for (OCTMessageAbstract *message in timeline) {
        [texts addObject:message.messageText.text ?: @"(no text)"];
    }

    return texts;
}

/**
 * A history sync for this client alone in the group of the chat, whose blocks store what it takes as the app's do,
 * through the realm manager, with files in `directory`. Every author resolves to the member kGroupRealmTestsPeerId,
 * so a record taken in would be receipted; the message ids of the receipts sent go to `receipts`.
 */
- (OCTNgcGroupHistSync *)realmBackedHistorySyncForChat:(OCTChat *)chat
                                             directory:(NSString *)directory
                                            selfKeyHex:(NSString *)selfKeyHex
                                              receipts:(NSMutableArray<NSNumber *> *)receipts
{
    OCTRealmManager *realmManager = self.realmManager;

    return [[OCTNgcGroupHistSync alloc] initWithSendPrivatePacketBlock:^BOOL (uint32_t groupNumber, uint32_t peerId, NSData *packet, NSError **error) {
        const uint8_t *bytes = packet.bytes;

        if (packet.length == 12 && bytes[7] == 0x04) {
            uint32_t receipted = ((uint32_t)bytes[8] << 24) | ((uint32_t)bytes[9] << 16) | ((uint32_t)bytes[10] << 8) | (uint32_t)bytes[11];
            @synchronized (receipts) {
                [receipts addObject:@(receipted)];
            }
        }
        return YES;
    } peerPublicKeyBlock:^NSString *(uint32_t groupNumber, uint32_t peerId) {
        return kGroupRealmTestsPeerKeyHex;
    } peerNameForPeerIdBlock:^NSString *(uint32_t groupNumber, uint32_t peerId) {
        return @"member";
    } defaultPeerNameBlock:^NSString *{
        return @"me";
    } selfPublicKeyBlock:^NSString *(uint32_t groupNumber) {
        return selfKeyHex;
    } peerIdForPublicKeyBlock:^uint32_t (uint32_t groupNumber, NSString *publicKeyHex) {
        return kGroupRealmTestsPeerId;
    } isPublicGroupBlock:^BOOL (uint32_t groupNumber) {
        return YES;
    } selfPeerIdBlock:^uint32_t (uint32_t groupNumber) {
        return 1;
    } peerIdsBlock:^NSArray<NSNumber *> *(uint32_t groupNumber) {
        return @[];
    } chatForGroupBlock:^OCTChat *(uint32_t groupNumber, BOOL createIfNeeded) {
        return chat;
    } messagesToSyncBlock:^NSArray<OCTMessageAbstract *> *(OCTChat *theChat) {
        return @[];
    } messageExistsBlock:^BOOL (OCTChat *theChat, uint32_t messageId, uint32_t peerId, NSString *senderPubkeyHex,
                                NSString *peerName, NSString *text, NSTimeInterval dateInterval) {
        return NO;
    } fileExistsBlock:^BOOL (OCTChat *theChat, NSString *msgIdHashHex) {
        return NO;
    } insertSyncedMessageBlock:^OCTMessageAbstract *(OCTChat *theChat, NSString *text, OCTToxMessageType type, uint32_t peerId,
                                                     NSString *peerName, NSString *senderPubkeyHex, uint32_t messageId,
                                                     NSTimeInterval dateInterval, NSString *relayerPubkeyHex) {
        return [realmManager addGroupSyncedMessageWithText:text
                                                      type:type
                                                      chat:theChat
                                                    peerId:peerId
                                                  peerName:peerName
                                           senderPubkeyHex:senderPubkeyHex
                                                 messageId:(OCTToxMessageId)messageId
                                              dateInterval:dateInterval
                                          relayerPubkeyHex:relayerPubkeyHex];
    } insertSyncedFileBlock:^OCTMessageAbstract *(OCTChat *theChat, NSString *fileName, NSString *filePath, uint64_t fileSize,
                                                  NSString *fileUTI, uint32_t peerId, NSString *peerName,
                                                  NSString *senderPubkeyHex, NSString *msgIdHashHex, NSTimeInterval dateInterval,
                                                  NSString *relayerPubkeyHex) {
        return [realmManager addGroupSyncedMessageWithFileName:fileName
                                                      fileSize:fileSize
                                                      filePath:filePath
                                                      fileType:OCTMessageFileTypeReady
                                                          chat:theChat
                                                        peerId:peerId
                                                      peerName:peerName
                                               senderPubkeyHex:senderPubkeyHex
                                                       fileUTI:fileUTI
                                             groupMsgIdHashHex:msgIdHashHex
                                                  dateInterval:dateInterval
                                              relayerPubkeyHex:relayerPubkeyHex];
    } incomingFilesDirectoryBlock:^NSString *(uint32_t groupNumber) {
        return directory;
    } fileUTIBlock:^NSString *(NSString *fileName) {
        return nil;
    } isBlockedPeerBlock:^BOOL (uint32_t groupNumber, uint32_t peerId) {
        return NO;
    } deliveryReceiptBlock:^(OCTChat *theChat, uint32_t messageId, uint32_t peerId) {
    } fileSyncConfirmationBlock:^(OCTChat *theChat, NSString *msgIdHashHex, uint32_t syncerPeerId) {
    }];
}

- (RLMResults *)rowsOfChat:(OCTChat *)chat
{
    return [OCTMessageAbstract objectsInRealm:self.realmManager.realm where:@"chatUniqueIdentifier == %@", chat.uniqueIdentifier];
}

/** The rows of the chat whose text or file names `keyHex` as its author, in any case. */
- (RLMResults *)rowsOfChat:(OCTChat *)chat authoredBy:(NSString *)keyHex
{
    return [OCTMessageAbstract objectsInRealm:self.realmManager.realm
                                        where:@"chatUniqueIdentifier == %@ AND (messageText.groupSenderPubkey ==[c] %@ OR messageFile.groupSenderPubkey ==[c] %@)",
            chat.uniqueIdentifier, keyHex, keyHex];
}

- (NSArray<NSString *> *)filesInDirectory:(NSString *)directory
{
    return [[NSFileManager defaultManager] contentsOfDirectoryAtPath:directory error:nil] ?: @[];
}

/** The texts of both history sync queries, which must agree, in the order they are served. */
- (NSArray<NSString *> *)textsTheHistorySyncServesInChat:(OCTChat *)chat
{
    NSMutableArray<NSString *> *texts = [NSMutableArray new];

    for (OCTMessageAbstract *message in [self.realmManager groupMessagesForHistorySyncInChat:chat]) {
        [texts addObject:message.messageText.text ?: @"(file)"];
    }

    NSMutableArray<NSString *> *packetTexts = [NSMutableArray new];
    [self.realmManager groupHistorySyncPacketsForGroupNumber:kGroupRealmTestsGroupNumber
                                           packetFromMessage:^NSData *(OCTMessageAbstract *message) {
        [packetTexts addObject:message.messageText.text ?: @"(file)"];
        return [NSData dataWithBytes:"p" length:1];
    }];
    XCTAssertEqualObjects(packetTexts, texts, @"the two history sync queries disagree");

    return texts;
}

/** A history sync whose blocks answer for this client alone in the group of the chat. */
- (OCTNgcGroupHistSync *)historySyncForChat:(OCTChat *)chat
{
    return [[OCTNgcGroupHistSync alloc] initWithSendPrivatePacketBlock:^BOOL (uint32_t groupNumber, uint32_t peerId, NSData *packet, NSError **error) {
        return YES;
    } peerPublicKeyBlock:^NSString *(uint32_t groupNumber, uint32_t peerId) {
        return kGroupRealmTestsPeerKeyHex;
    } peerNameForPeerIdBlock:^NSString *(uint32_t groupNumber, uint32_t peerId) {
        return @"member";
    } defaultPeerNameBlock:^NSString *{
        return @"me";
    } selfPublicKeyBlock:^NSString *(uint32_t groupNumber) {
        return kGroupRealmTestsSelfKeyHex;
    } peerIdForPublicKeyBlock:^uint32_t (uint32_t groupNumber, NSString *publicKeyHex) {
        return 0;
    } isPublicGroupBlock:^BOOL (uint32_t groupNumber) {
        return YES;
    } selfPeerIdBlock:^uint32_t (uint32_t groupNumber) {
        return 1;
    } peerIdsBlock:^NSArray<NSNumber *> *(uint32_t groupNumber) {
        return @[];
    } chatForGroupBlock:^OCTChat *(uint32_t groupNumber, BOOL createIfNeeded) {
        return chat;
    } messagesToSyncBlock:^NSArray<OCTMessageAbstract *> *(OCTChat *theChat) {
        return @[];
    } messageExistsBlock:^BOOL (OCTChat *theChat, uint32_t messageId, uint32_t peerId, NSString *senderPubkeyHex,
                                NSString *peerName, NSString *text, NSTimeInterval dateInterval) {
        return NO;
    } fileExistsBlock:^BOOL (OCTChat *theChat, NSString *msgIdHashHex) {
        return NO;
    } insertSyncedMessageBlock:^OCTMessageAbstract *(OCTChat *theChat, NSString *text, OCTToxMessageType type, uint32_t peerId,
                                                     NSString *peerName, NSString *senderPubkeyHex, uint32_t messageId,
                                                     NSTimeInterval dateInterval, NSString *relayerPubkeyHex) {
        return nil;
    } insertSyncedFileBlock:^OCTMessageAbstract *(OCTChat *theChat, NSString *fileName, NSString *filePath, uint64_t fileSize,
                                                  NSString *fileUTI, uint32_t peerId, NSString *peerName,
                                                  NSString *senderPubkeyHex, NSString *msgIdHashHex, NSTimeInterval dateInterval,
                                                  NSString *relayerPubkeyHex) {
        return nil;
    } incomingFilesDirectoryBlock:^NSString *(uint32_t groupNumber) {
        return @"";
    } fileUTIBlock:^NSString *(NSString *fileName) {
        return nil;
    } isBlockedPeerBlock:^BOOL (uint32_t groupNumber, uint32_t peerId) {
        return NO;
    } deliveryReceiptBlock:^(OCTChat *theChat, uint32_t messageId, uint32_t peerId) {
    } fileSyncConfirmationBlock:^(OCTChat *theChat, NSString *msgIdHashHex, uint32_t syncerPeerId) {
    }];
}

/** Our own row of a file we sent `chat`, kept at a path of its own; the path. */
- (NSString *)sentRowOfFile:(NSData *)payload named:(NSString *)fileName msgId:(NSData *)msgId inChat:(OCTChat *)chat
{
    NSString *uploads = [self.root stringByAppendingPathComponent:@"Uploads"];
    [[NSFileManager defaultManager] createDirectoryAtPath:uploads withIntermediateDirectories:YES attributes:nil error:nil];
    NSString *filePath = [uploads stringByAppendingPathComponent:fileName];
    XCTAssertTrue([payload writeToFile:filePath atomically:YES]);

    // A moment later than the file: our row is made when it goes.
    [[NSRunLoop currentRunLoop] runUntilDate:[NSDate dateWithTimeIntervalSinceNow:0.05]];
    [self.realmManager addGroupMessageWithFileName:fileName
                                          fileSize:payload.length
                                          filePath:filePath
                                          fileType:OCTMessageFileTypeReady
                                              chat:chat
                                            peerId:0
                                           fileUTI:nil
                                 groupMsgIdHashHex:[OCTTox binToHexString:(uint8_t *)msgId.bytes length:msgId.length]
                             groupTransferProgress:1.0f];
    return filePath;
}

/**
 * A file transfer as the app makes it after a restart: it holds no file of ours, and asks the submanager for them as
 * the app does (sentGroupFilePathForGroupNumber:msgIdHex:). "sent" keeps what goes to the group, "sentAlone" what goes
 * to one member alone as @[peer id, packet], "lookups" the files asked for, "offMain" a lookup off the main thread,
 * "submanager" and "dataSource" what must live as long as it.
 */
- (NSDictionary *)restartedSenderRig
{
    id dataSource = OCMProtocolMock(@protocol(OCTSubmanagerDataSource));
    OCMStub([dataSource managerGetRealmManager]).andReturn(self.realmManager);
    OCTSubmanagerGroupsImpl *submanager = [OCTSubmanagerGroupsImpl new];
    submanager.dataSource = dataSource;

    NSMutableArray<NSData *> *sent = [NSMutableArray new];
    NSMutableArray<NSArray *> *sentAlone = [NSMutableArray new];
    NSMutableArray<NSString *> *lookups = [NSMutableArray new];
    NSMutableArray<NSString *> *offMain = [NSMutableArray new];

    OCTNgcGroupFileTransfer *transfer = [[OCTNgcGroupFileTransfer alloc] initWithSendPacketBlock:^BOOL (uint32_t groupNumber, NSData *packet, NSError **error) {
        @synchronized (sent) {
            [sent addObject:packet];
        }
        return YES;
    } incomingFilesDirectory:^NSString *(uint32_t groupNumber) {
        return @"";
    } incomingBeginBlock:nil
      incomingCompleteBlock:^(uint32_t groupNumber, uint32_t peerId, NSString *senderPublicKeyHex,
                              NSString *fileName, NSString *filePath, uint64_t fileSize, NSString *msgIdHex,
                              NSTimeInterval offeredAt, NSTimeInterval sentAt) {
    } transferProgressBlock:nil];
    transfer.sendPrivatePacketBlock = ^BOOL (uint32_t groupNumber, uint32_t peerId, NSData *packet, NSError **error) {
        @synchronized (sentAlone) {
            [sentAlone addObject:@[@(peerId), packet]];
        }
        return YES;
    };

    transfer.sentFileLookupBlock = ^(uint32_t groupNumber, NSString *msgIdHex, void (^reply)(NSString *)) {
        @synchronized (lookups) {
            [lookups addObject:msgIdHex];
            if (! [NSThread isMainThread]) {
                [offMain addObject:msgIdHex];
            }
        }
        reply([submanager sentGroupFilePathForGroupNumber:groupNumber msgIdHex:msgIdHex]);
    };

    return @{
        @"transfer": transfer,
        @"sent": sent,
        @"sentAlone": sentAlone,
        @"lookups": lookups,
        @"offMain": offMain,
        @"submanager": submanager,
        @"dataSource": dataSource,
    };
}

/** A request for chunk `chunk` of the file `msgId`, as iOS sends it: a list of one. */
- (NSData *)requestWithMsgId:(NSData *)msgId chunk:(uint32_t)chunk
{
    NSMutableData *request = [self packetOfType:0x14 msgId:msgId];
    [self appendU32:1 toPacket:request];
    [self appendU32:chunk toPacket:request];
    return request;
}

/** The chunks (0x13) the rig sent the group so far. */
- (NSArray<NSData *> *)chunksSentByRig:(NSDictionary *)rig
{
    NSMutableArray<NSData *> *sent = rig[@"sent"];
    NSMutableArray<NSData *> *chunks = [NSMutableArray new];
    @synchronized (sent) {
        for (NSData *packet in sent) {
            if (packet.length > 48 && ((const uint8_t *)packet.bytes)[7] == 0x13) {
                [chunks addObject:packet];
            }
        }
    }
    return chunks;
}

/** The chunks (0x13) the rig sent the member `peerId` alone so far. */
- (NSArray<NSData *> *)chunksSentByRig:(NSDictionary *)rig toPeer:(uint32_t)peerId
{
    NSMutableArray<NSArray *> *sentAlone = rig[@"sentAlone"];
    NSMutableArray<NSData *> *chunks = [NSMutableArray new];
    @synchronized (sentAlone) {
        for (NSArray *sent in sentAlone) {
            NSData *packet = sent[1];
            const BOOL toPeer = [sent[0] unsignedIntValue] == peerId;
            if (toPeer && packet.length > 48 && ((const uint8_t *)packet.bytes)[7] == 0x13) {
                [chunks addObject:packet];
            }
        }
    }
    return chunks;
}

- (OCTChat *)groupChat
{
    return [self.realmManager getOrCreateGroupChatWithGroupNumber:kGroupRealmTestsGroupNumber
                                                        chatIdHex:kGroupRealmTestsChatIdHex
                                                        groupName:@"fix-ios-1"
                                                     privacyState:OCTToxGroupPrivacyStatePublic];
}

/**
 * A file transfer whose blocks use the Realm as the app's do: each one looks the group's chat up, and the
 * begin and complete blocks store the file's row. The lookup goes straight to the Realm, not through the realm
 * manager: an exception unwinding through the manager's dispatch_sync would leave its queue locked. From any
 * thread but the Realm's it throws "Realm accessed from incorrect thread", the exception that crashed the app;
 * here it is kept in "exceptions". "offMain" names every block called off the main thread, "begins" the files
 * whose BEGIN came, "completed" the paths the complete block got.
 */
- (NSDictionary *)realmBackedTransfer
{
    OCTRealmManager *realmManager = self.realmManager;
    RLMRealm *realm = realmManager.realm;
    NSString *directory = [self.root stringByAppendingPathComponent:@"Incoming"];
    [[NSFileManager defaultManager] createDirectoryAtPath:directory withIntermediateDirectories:YES attributes:nil error:nil];

    NSMutableArray<NSString *> *offMain = [NSMutableArray new];
    NSMutableArray<NSString *> *exceptions = [NSMutableArray new];
    NSMutableArray<NSString *> *begins = [NSMutableArray new];
    NSMutableArray<NSString *> *completed = [NSMutableArray new];

    void (^note)(NSMutableArray<NSString *> *, NSString *) = ^(NSMutableArray<NSString *> *list, NSString *entry) {
        @synchronized (list) {
            [list addObject:entry];
        }
    };

    OCTChat *(^chatFor)(NSString *, uint32_t) = ^OCTChat *(NSString *blockName, uint32_t groupNumber) {
        if (! [NSThread isMainThread]) {
            note(offMain, blockName);
        }

        @try {
            return [[OCTChat objectsInRealm:realm where:@"isGroup == YES AND groupNumber == %d", (int)groupNumber] firstObject];
        }
        @catch (NSException *exception) {
            note(exceptions, [NSString stringWithFormat:@"%@: %@", blockName, exception.reason]);
            return nil;
        }
    };

    OCTNgcGroupFileTransfer *transfer = [[OCTNgcGroupFileTransfer alloc] initWithSendPacketBlock:^BOOL (uint32_t groupNumber, NSData *packet, NSError **error) {
        return YES;
    } incomingFilesDirectory:^NSString *(uint32_t groupNumber) {
        return chatFor(@"directory", groupNumber) ? directory : @"";
    } incomingBeginBlock:^(uint32_t groupNumber, uint32_t peerId, NSString *senderPublicKeyHex,
                           NSString *fileName, NSString *filePath, uint64_t fileSize, NSString *msgIdHex,
                           NSTimeInterval offeredAt, NSTimeInterval sentAt) {
        OCTChat *chat = chatFor(@"begin", groupNumber);

        if (chat) {
            [realmManager addGroupMessageWithFileName:fileName
                                             fileSize:fileSize
                                             filePath:filePath
                                             fileType:OCTMessageFileTypeLoading
                                                 chat:chat
                                               peerId:peerId
                                              fileUTI:nil
                                    groupMsgIdHashHex:msgIdHex
                                groupTransferProgress:0.0f];
            note(begins, fileName);
        }
    } incomingCompleteBlock:^(uint32_t groupNumber, uint32_t peerId, NSString *senderPublicKeyHex,
                              NSString *fileName, NSString *filePath, uint64_t fileSize, NSString *msgIdHex,
                              NSTimeInterval offeredAt, NSTimeInterval sentAt) {
        OCTChat *chat = chatFor(@"complete", groupNumber);

        if (chat && ! [realmManager markGroupIncomingFileReadyInChat:chat
                                                            msgIdHash:msgIdHex
                                                               peerId:peerId
                                                         senderPubkey:senderPublicKeyHex
                                                             fileName:fileName
                                                             filePath:filePath
                                                             fileSize:fileSize]) {
            [realmManager addGroupMessageWithFileName:fileName
                                             fileSize:fileSize
                                             filePath:filePath
                                             fileType:OCTMessageFileTypeReady
                                                 chat:chat
                                               peerId:peerId
                                              fileUTI:nil
                                    groupMsgIdHashHex:msgIdHex
                                groupTransferProgress:1.0f];
        }

        note(completed, filePath);
    } transferProgressBlock:^(uint32_t groupNumber, NSString *msgIdHex, float progress) {
        if (! [NSThread isMainThread]) {
            note(offMain, @"progress");
        }
    }];

    return @{
        @"transfer": transfer,
        @"offMain": offMain,
        @"exceptions": exceptions,
        @"begins": begins,
        @"completed": completed,
    };
}

- (void)assertTransferRig:(NSDictionary *)rig
    completesOneFileWithPayload:(NSData *)payload
                          msgId:(NSData *)msgId
                         inChat:(OCTChat *)chat
{
    NSMutableArray<NSString *> *completed = rig[@"completed"];
    NSMutableArray<NSString *> *exceptions = rig[@"exceptions"];

    [self waitUntil:^BOOL {
        @synchronized (completed) {
            @synchronized (exceptions) {
                return completed.count > 0 || exceptions.count > 0;
            }
        }
    }];

    @synchronized (exceptions) {
        XCTAssertEqualObjects(exceptions, @[], @"the Realm was used off its thread");
    }
    @synchronized (rig[@"offMain"]) {
        XCTAssertEqualObjects(rig[@"offMain"], @[], @"a block was called off the main thread");
    }
    @synchronized (completed) {
        XCTAssertEqual(completed.count, 1u, @"the file was not completed once");
        XCTAssertEqualObjects([NSData dataWithContentsOfFile:completed.firstObject], payload);
    }

    OCTMessageAbstract *row = [self fileRowWithMsgId:msgId inChat:chat];
    XCTAssertEqual(row.messageFile.fileType, OCTMessageFileTypeReady, @"the file has no ready row");
    XCTAssertEqual(row.messageFile.fileSize, (OCTToxFileSize)payload.length);
}

- (OCTMessageAbstract *)fileRowWithMsgId:(NSData *)msgId inChat:(OCTChat *)chat
{
    NSString *msgIdHex = [OCTTox binToHexString:(uint8_t *)msgId.bytes length:msgId.length];

    // Straight from the Realm: the realm manager's lookup by this hash asks the default Realm.
    return [[OCTMessageAbstract objectsInRealm:self.realmManager.realm
                                         where:@"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@",
             chat.uniqueIdentifier, msgIdHex] firstObject];
}

- (void)waitUntil:(BOOL (^)(void))condition
{
    // The blocks the transfer hands to the main queue run while the main run loop turns.
    NSDate *deadline = [NSDate dateWithTimeIntervalSinceNow:5.0];

    while (! condition() && [deadline timeIntervalSinceNow] > 0) {
        [[NSRunLoop currentRunLoop] runMode:NSDefaultRunLoopMode beforeDate:[NSDate dateWithTimeIntervalSinceNow:0.02]];
    }
}

#pragma mark - Packets

- (NSData *)generatedBytesOfLength:(NSUInteger)length
{
    NSMutableData *data = [NSMutableData dataWithLength:length];
    arc4random_buf(data.mutableBytes, length);
    return data;
}

- (NSMutableData *)packetOfType:(uint8_t)type msgId:(NSData *)msgId
{
    const uint8_t head[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, type};
    NSMutableData *packet = [NSMutableData dataWithBytes:head length:sizeof(head)];
    [packet appendData:msgId];
    return packet;
}

- (void)appendFileName:(NSString *)fileName toPacket:(NSMutableData *)packet
{
    const uint8_t createTimestamp[4] = {0, 0, 0, 0};
    [packet appendBytes:createTimestamp length:sizeof(createTimestamp)];

    NSMutableData *name = [[fileName dataUsingEncoding:NSUTF8StringEncoding] mutableCopy];
    name.length = 255;
    [packet appendData:name];
}

- (void)appendU32:(uint32_t)value toPacket:(NSMutableData *)packet
{
    uint32_t bigEndian = CFSwapInt32HostToBig(value);
    [packet appendBytes:&bigEndian length:sizeof(bigEndian)];
}

/** A text of the group's history as a member serves it (OCTNgcGroupHistSync, layer 0x01, type 0x02). */
- (NSData *)historyTextRecordWithMessageId:(uint32_t)messageId
                              authorKeyHex:(NSString *)authorKeyHex
                                      time:(uint32_t)time
                                      text:(NSString *)text
{
    NSMutableData *messageIdBytes = [NSMutableData new];
    [self appendU32:messageId toPacket:messageIdBytes];
    NSMutableData *packet = [self packetOfType:0x02 msgId:messageIdBytes];
    [self appendKeyHex:authorKeyHex toPacket:packet];
    [self appendU32:time toPacket:packet];
    [self appendString:@"member" length:25 toPacket:packet];
    [packet appendData:[text dataUsingEncoding:NSUTF8StringEncoding]];
    return packet;
}

/** A file of the group's history as a member serves it (OCTNgcGroupHistSync, layer 0x01, type 0x03). */
- (NSData *)historyFileRecordWithMsgIdHash:(NSData *)msgIdHash
                              authorKeyHex:(NSString *)authorKeyHex
                                      time:(uint32_t)time
                                  fileName:(NSString *)fileName
                                   payload:(NSData *)payload
{
    NSMutableData *packet = [self packetOfType:0x03 msgId:msgIdHash];
    [self appendKeyHex:authorKeyHex toPacket:packet];
    [self appendU32:time toPacket:packet];
    [self appendString:@"member" length:25 toPacket:packet];
    [self appendString:fileName length:255 toPacket:packet];
    [packet appendData:payload];
    return packet;
}

- (void)appendKeyHex:(NSString *)keyHex toPacket:(NSMutableData *)packet
{
    for (NSUInteger index = 0; index + 1 < keyHex.length; index += 2) {
        uint8_t byte = (uint8_t)strtoul([keyHex substringWithRange:NSMakeRange(index, 2)].UTF8String, NULL, 16);
        [packet appendBytes:&byte length:1];
    }
}

- (void)appendString:(NSString *)string length:(NSUInteger)length toPacket:(NSMutableData *)packet
{
    NSMutableData *bytes = [[string dataUsingEncoding:NSUTF8StringEncoding] mutableCopy];
    bytes.length = length;
    [packet appendData:bytes];
}

- (NSData *)singlePacketWithMsgId:(NSData *)msgId fileName:(NSString *)fileName payload:(NSData *)payload
{
    NSMutableData *packet = [self packetOfType:0x11 msgId:msgId];
    [self appendFileName:fileName toPacket:packet];
    [packet appendData:payload];
    return packet;
}

- (NSData *)beginPacketWithMsgId:(NSData *)msgId fileName:(NSString *)fileName size:(uint64_t)size chunkPayload:(uint32_t)chunkPayload
{
    NSMutableData *packet = [self packetOfType:0x12 msgId:msgId];
    [self appendFileName:fileName toPacket:packet];

    uint64_t bigEndianSize = CFSwapInt64HostToBig(size);
    [packet appendBytes:&bigEndianSize length:sizeof(bigEndianSize)];
    [self appendU32:chunkPayload toPacket:packet];
    [self appendU32:(uint32_t)((size + chunkPayload - 1) / chunkPayload) toPacket:packet];
    return packet;
}

- (NSData *)chunkPacketWithMsgId:(NSData *)msgId index:(uint32_t)index payload:(NSData *)payload
{
    NSMutableData *packet = [self packetOfType:0x13 msgId:msgId];
    [self appendU32:index toPacket:packet];
    [self appendU32:(uint32_t)payload.length toPacket:packet];
    [packet appendData:payload];
    return packet;
}

@end
